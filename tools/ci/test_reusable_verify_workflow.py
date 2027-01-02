#!/usr/bin/env python3
"""Structural tests for .github/workflows/reusable-verify.yml caching and lint gating."""

from __future__ import annotations

import copy
import json
import os
from pathlib import Path
import re
import subprocess
import sys
import tempfile
import unittest

sys.path.insert(0, str(Path(__file__).resolve().parent))
import prune_actions_caches

REPO_ROOT = Path(__file__).resolve().parents[2]
CI_YML = REPO_ROOT / ".github" / "workflows" / "ci.yml"
PRUNE_ACTIONS_CACHES_YML = REPO_ROOT / ".github" / "workflows" / "prune-actions-caches.yml"
OPENSIM_LIVE_YML = REPO_ROOT / ".github" / "workflows" / "opensim-live.yml"
REUSABLE_OPENSIM_LIVE_YML = REPO_ROOT / ".github" / "workflows" / "reusable-opensim-live.yml"
REUSABLE_VERIFY_YML = REPO_ROOT / ".github" / "workflows" / "reusable-verify.yml"
BENCHMARK_BASELINE_REFRESH_YML = (
    REPO_ROOT / ".github" / "workflows" / "benchmark-baseline-refresh.yml"
)
OPENSIM_WORKLOAD_BASELINE_REFRESH_YML = (
    REPO_ROOT / ".github" / "workflows" / "opensim-workload-baseline-refresh.yml"
)
OPENSIM_LIVE_LATENCY_BASELINE_REFRESH_YML = (
    REPO_ROOT / ".github" / "workflows" / "opensim-live-latency-baseline-refresh.yml"
)
PSS_SOAK_BASELINE_REFRESH_YML = (
    REPO_ROOT / ".github" / "workflows" / "pss-soak-baseline-refresh.yml"
)
THERMAL_STABILITY_BASELINE_REFRESH_YML = (
    REPO_ROOT / ".github" / "workflows" / "thermal-stability-baseline-refresh.yml"
)
PUBLISH_YML = REPO_ROOT / ".github" / "workflows" / "publish.yml"
EXPECTED_CACHE_SHA = "55cc8345863c7cc4c66a329aec7e433d2d1c52a9"

CANONICAL_SETUP_GRADLE_WRITERS = {"app-checks"}

CANONICAL_BUILD_CACHE_WRITERS = {
    "core-and-mockgrid": (
        "core",
        ["core-"],
    ),
    "android-spotless": (
        "android-spotless",
        ["android-spotless-", "core-"],
    ),
    "lib-compile-debug": (
        "lib-debug",
        ["lib-debug-", "app-debug-", "app-build-", "core-"],
    ),
    "app-compile-debug": (
        "app-debug",
        ["app-debug-", "lib-debug-", "app-build-", "core-"],
    ),
    "app-compile-release": (
        "app-release",
        ["app-release-", "app-build-", "app-debug-", "lib-debug-", "core-"],
    ),
    "app-benchmark-dex-check": (
        "app-build",
        ["app-build-", "app-debug-", "lib-debug-", "core-"],
    ),
    "app-build": (
        "app-build",
        ["app-build-", "app-release-", "app-debug-", "lib-debug-", "core-"],
    ),
    "wear-test-and-lint": (
        "wear-test",
        ["wear-test-", "core-"],
    ),
}

EXPECTED_BUILD_CACHE_SAVE_PREFIX_OVERRIDES = {
    "app-benchmark-dex-check": "app-build-bench",
}

DEDICATED_LINT_BUILD_CACHE_WRITERS = {
    "app-lint-debug": "app-lint-debug",
    "lib-lint-debug": "lib-lint-debug",
    "app-lint-release": "app-lint-release",
    "lib-lint-release": "lib-lint-release",
}

EXPECTED_BUILD_CACHE_SPECS = {
    **CANONICAL_BUILD_CACHE_WRITERS,
    "app-checks": (
        "app-debug",
        ["app-debug-", "lib-debug-", "app-build-", "core-"],
    ),
    "lib-unit-tests": (
        "lib-debug",
        ["lib-debug-", "app-debug-", "app-build-", "core-"],
    ),
    "app-unit-tests": (
        "app-debug",
        ["app-debug-", "lib-debug-", "app-build-", "core-"],
    ),
    "app-roborazzi": (
        "app-debug",
        ["app-debug-", "lib-debug-", "app-build-", "core-"],
    ),
    "app-lint-debug": (
        "app-debug",
        ["app-debug-", "lib-debug-", "app-build-", "core-"],
    ),
    "lib-lint-debug": (
        "lib-debug",
        ["lib-debug-", "app-debug-", "app-build-", "core-"],
    ),
    "app-lint-release": (
        "app-release",
        ["app-release-", "app-build-", "app-debug-", "lib-debug-", "core-"],
    ),
    "lib-lint-release": (
        "app-release",
        ["app-release-", "app-build-", "app-debug-", "lib-debug-", "core-"],
    ),
    "app-instrumentation": (
        "app-debug",
        ["app-debug-", "lib-debug-", "app-build-", "core-"],
    ),
    "app-macrobenchmark": (
        "app-build",
        ["app-build-", "app-debug-", "lib-debug-", "core-"],
    ),
    "import-build-compile": (
        "app-debug",
        ["app-debug-", "lib-debug-", "app-build-", "core-"],
    ),
    "benchmarks": (
        "app-debug",
        ["app-debug-", "lib-debug-", "app-build-", "core-"],
    ),
}

EXPECTED_CONFIG_CACHE_HASH = (
    "hashFiles('gradle.properties', 'settings.gradle.kts', '**/build.gradle.kts', "
    "'build-logic/settings.gradle.kts', 'build-logic/src/main/**', "
    "'gradle/libs.versions.toml', 'gradle/wrapper/gradle-wrapper.properties', "
    "'tools/ci/gradle-cache-retention.init.gradle.kts', "
    "'gradle/verification-metadata.xml', 'gradle/verification-keyring.keys')"
)
EXPECTED_COMPOSE_STABILITY_HASH = (
    "inputs.compose-stability-scope == 'none' && '' || "
    "(inputs.compose-stability-scope == 'core' && hashFiles('config/compose-stability/core.conf') || "
    "hashFiles('config/compose-stability/*.conf'))"
)
EXPECTED_IMPORT_BUILD_SCRIPTS_HASH = (
    "hashFiles('tools/ci/export_sync_branches.py', 'tools/ci/import_build_manifest.py')"
)
EXPECTED_SHARD_TIMINGS_HASH = "hashFiles('tools/ci/app_test_shard_timings.json')"
EXPECTED_CONFIG_CACHE_SAVE_KEY = "${{ steps.restore-config-cache.outputs.cache-key }}"

EXPECTED_DEPENDENCIES_ACCESSORS_PATH = "~/.gradle/caches/*/dependencies-accessors"
EXPECTED_BUILD_LOGIC_GRADLE_PATH = "build-logic/.gradle"
EXPECTED_BUILD_LOGIC_BUILD_PATH = "build-logic/build"

EXPECTED_MODE_SCOPED_CONFIG_CACHE_SCOPES = {
    "core-and-mockgrid": (
        "core-and-mockgrid-"
        "spotless-${{ needs.detect-changes.outputs.spotless }}-"
        "core-${{ needs.detect-changes.outputs.core }}-"
        "mockgrid-${{ needs.detect-changes.outputs.mockgrid }}-"
        "oar-${{ inputs.verify_mockgrid_oar }}"
    ),
    "lib-unit-tests": "lib-unit-tests-shard-${{ matrix.shard_index }}-of-3",
    "app-unit-tests": "app-unit-tests-shard-${{ matrix.shard_index }}-of-4",
    "wear-test-and-lint": "wear-test-and-lint-${{ inputs.assemble_apks && 'debug-release' || 'debug' }}",
}

EXPECTED_CONFIG_CACHE_RESTORE_GATES = {
    "core-and-mockgrid": (
        "github.event_name != 'pull_request' || "
        "needs.detect-changes.outputs.spotless != 'true' || "
        "needs.detect-changes.outputs.spotless_full == 'true'"
    ),
    "android-spotless": (
        "github.event_name != 'pull_request' || "
        "needs.detect-changes.outputs.spotless_full == 'true'"
    ),
}

CONFIG_CACHE_DISABLED_JOBS = {
    "app-instrumentation",
    "app-macrobenchmark",
}

EXPECTED_CONFIG_CACHE_SAVE_GATES = {
    "core-and-mockgrid": "steps.core-mockgrid-tests.outputs.save_config_cache == 'true'",
    "android-spotless": "steps.android-spotless.outputs.save_config_cache == 'true'",
    "lib-compile-debug": "steps.lib-compile-debug.outputs.save_config_cache == 'true'",
    "app-compile-debug": "steps.app-compile-debug.outputs.save_config_cache == 'true'",
    "app-compile-release": "steps.app-compile-release.outputs.save_config_cache == 'true'",
    "app-checks": "steps.app-checks.outputs.save_config_cache == 'true'",
    "lib-unit-tests": "steps.lib-unit-tests.outputs.save_config_cache == 'true'",
    "app-benchmark-dex-check": "steps.app-benchmark-dex-check.outputs.save_config_cache == 'true'",
    "app-unit-tests": "steps.app-unit-tests.outputs.save_config_cache == 'true'",
    "app-roborazzi": "steps.app-roborazzi.outputs.save_config_cache == 'true'",
    "app-lint-debug": "steps.app-lint-debug-gradle.outputs.save_config_cache == 'true'",
    "lib-lint-debug": "steps.lib-lint-debug-gradle.outputs.save_config_cache == 'true'",
    "app-lint-release": "steps.app-lint-release-gradle.outputs.save_config_cache == 'true'",
    "lib-lint-release": "steps.lib-lint-release-gradle.outputs.save_config_cache == 'true'",
    "app-build": "steps.app-build-gradle.outputs.save_config_cache == 'true'",
    "wear-test-and-lint": "steps.wear-tests.outputs.save_config_cache == 'true'",
    "import-build-compile": "steps.import-build-gradle.outputs.save_config_cache == 'true'",
    "benchmarks": "steps.run-benchmarks.outputs.save_config_cache == 'true'",
}


def _load_workflow(path: Path) -> dict:
    ruby_script = (
        'require "yaml"; require "json"; '
        'wf = YAML.safe_load(File.read(ARGV[0], encoding: "UTF-8"), permitted_classes: [Symbol], aliases: true); '
        'puts JSON.generate(wf)'
    )
    proc = subprocess.run(
        ["ruby", "-e", ruby_script, str(path)],
        capture_output=True,
        text=True,
        check=True,
    )
    return json.loads(proc.stdout)


def _load_reusable_verify_jobs() -> dict:
    return _load_workflow(REUSABLE_VERIFY_YML)["jobs"]


_GRADLEW_STOP_ONLY_RE = re.compile(r"\./gradlew\s+--stop(?:\s|$|'|\")")


def _extract_gradlew_build_lines(run_script: str) -> list[str]:
    """Return logical lines invoking ./gradlew for builds (excluding --stop)."""
    joined = re.sub(r"\\\r?\n\s*", " ", run_script)
    lines: list[str] = []
    for raw_line in joined.splitlines():
        stripped = raw_line.strip()
        if not stripped or stripped.startswith("#"):
            continue
        if "./gradlew" not in stripped:
            continue
        if _GRADLEW_STOP_ONLY_RE.search(stripped) and stripped.count("./gradlew") == 1:
            continue
        lines.append(stripped)
    return lines


_BASH_ARRAY_EXPANSION_RE = re.compile(r"\$\{([A-Za-z_][A-Za-z0-9_]*)\[[@*]\]\}")
_BASH_ARRAY_ASSIGN_RE = re.compile(
    r"(?:^|\n)\s*([A-Za-z_][A-Za-z0-9_]*)(\+?=)\(([^)]*)\)"
)


def _arrays_with_flag(run_script: str, flag: str) -> set[str]:
    """Return bash array variable names in run_script that include the given flag."""
    arrays_with_flag: set[str] = set()
    for var_name, op, body in _BASH_ARRAY_ASSIGN_RE.findall(run_script):
        if op == "=":
            arrays_with_flag.discard(var_name)
        if flag in body:
            arrays_with_flag.add(var_name)
    return arrays_with_flag


def _arrays_with_skip_native_build(run_script: str) -> set[str]:
    """Return bash array variable names in run_script that include -Plinkpoint.skipNativeBuild=true."""
    return _arrays_with_flag(run_script, "-Plinkpoint.skipNativeBuild=true")


def _find_slim_sdk_skip_native_build_violations(workflows: dict[str, dict]) -> list[str]:
    """Return violations for any include-ndk: false job omitting -Plinkpoint.skipNativeBuild=true."""
    violations: list[str] = []
    for workflow_name, workflow in sorted(workflows.items()):
        jobs = workflow.get("jobs") or {}
        if not isinstance(jobs, dict):
            continue
        for job_id, job in sorted(jobs.items()):
            if not isinstance(job, dict):
                continue
            steps = job.get("steps") or []
            if not isinstance(steps, list):
                continue
            sdk_steps = [
                s
                for s in steps
                if isinstance(s, dict) and s.get("uses") == "./.github/actions/setup-android-sdk"
            ]
            if not any((s.get("with") or {}).get("include-ndk") is False for s in sdk_steps):
                continue
            gradlew_lines_found = 0
            for step_idx, step in enumerate(steps):
                if not isinstance(step, dict):
                    continue
                run_script = str(step.get("run") or "")
                if "./gradlew" not in run_script:
                    continue
                build_lines = _extract_gradlew_build_lines(run_script)
                gradlew_lines_found += len(build_lines)
                arrays_with_flag = _arrays_with_skip_native_build(run_script)
                arrays_with_jvm_only = _arrays_with_flag(run_script, "-Plinkpoint.jvmOnly=true")
                step_label = str(step.get("name") or step.get("id") or f"step[{step_idx}]")
                for line in build_lines:
                    expanded_arrays = _BASH_ARRAY_EXPANSION_RE.findall(line)
                    is_jvm_only = "-Plinkpoint.jvmOnly=true" in line or any(
                        var_name in arrays_with_jvm_only for var_name in expanded_arrays
                    )
                    if is_jvm_only:
                        continue
                    has_flag = "-Plinkpoint.skipNativeBuild=true" in line or any(
                        var_name in arrays_with_flag for var_name in expanded_arrays
                    )
                    if not has_flag:
                        violations.append(
                            f"{workflow_name} (job {job_id}, step {step_label!r}): "
                            "include-ndk: false job must pass -Plinkpoint.skipNativeBuild=true to ./gradlew"
                        )
            for step in steps:
                if not isinstance(step, dict):
                    continue
                uses = str(step.get("uses") or "")
                if uses.startswith("gradle/actions/dependency-submission@"):
                    additional = str((step.get("with") or {}).get("additional-arguments") or "")
                    gradlew_lines_found += 1
                    if "-Plinkpoint.skipNativeBuild=true" not in additional:
                        violations.append(
                            f"{workflow_name} (job {job_id}): include-ndk: false job must pass "
                            "-Plinkpoint.skipNativeBuild=true via dependency-submission additional-arguments"
                        )
            if gradlew_lines_found == 0:
                violations.append(
                    f"{workflow_name} (job {job_id}): include-ndk: false job has no ./gradlew build invocation"
                )
    return violations


_GRADLE_UNIT_TEST_TASK_RE = re.compile(
    r"(?:^|[\s(\"'=]):([A-Za-z0-9_-]+):(test|settingsTest|test[A-Za-z0-9_]*UnitTest)\b"
)
_GRADLE_LINT_TASK_RE = re.compile(
    r"(?:^|[\s(\"'=]):([A-Za-z0-9_-]+):(lint[A-Z][A-Za-z0-9_]*)\b"
)
_EXCLUDED_GRADLE_TASK_RE = re.compile(r"(?:^|\s)-x\s+:?([A-Za-z0-9_:-]+)\b")
_RESULTS_DIR_FLAG_RE = re.compile(
    r"--results(?:-dir)?(?:\s+|=)(?:'([^']+)'|\"([^\"]+)\"|([^\s\\]+))"
)


def _extract_job_gradle_tasks(job: dict) -> tuple[set[tuple[str, str]], set[tuple[str, str]]]:
    """Return (unit_test_tasks, lint_tasks) as sets of (module, task_name) for a job."""
    unit_test_tasks: set[tuple[str, str]] = set()
    lint_tasks: set[tuple[str, str]] = set()
    for step in job.get("steps", []):
        if not isinstance(step, dict):
            continue
        run_script = str(step.get("run") or "")
        if "./gradlew" not in run_script:
            continue
        unfolded = re.sub(r"\\\r?\n", " ", run_script)
        if re.search(r"(?:^|\s)--dry-run(?:\s|$)", unfolded):
            continue
        excluded_tokens = set(_EXCLUDED_GRADLE_TASK_RE.findall(unfolded))
        for match in _GRADLE_UNIT_TEST_TASK_RE.finditer(unfolded):
            module, task = match.group(1), match.group(2)
            if f"{module}:{task}" not in excluded_tokens and task not in excluded_tokens:
                unit_test_tasks.add((module, task))
        for match in _GRADLE_LINT_TASK_RE.finditer(unfolded):
            module, task = match.group(1), match.group(2)
            if f"{module}:{task}" not in excluded_tokens and task not in excluded_tokens:
                lint_tasks.add((module, task))
    return unit_test_tasks, lint_tasks


def _extract_junit_results_dirs(job: dict) -> set[str]:
    """Return all --results-dir / --results paths passed to report_junit.py in a job."""
    dirs: set[str] = set()
    for step in job.get("steps", []):
        if not isinstance(step, dict):
            continue
        run_script = str(step.get("run") or "")
        if "report_junit.py" not in run_script:
            continue
        unfolded = re.sub(r"\\\r?\n", " ", run_script)
        for match in _RESULTS_DIR_FLAG_RE.finditer(unfolded):
            value = next(g for g in match.groups() if g is not None)
            dirs.add(value.rstrip("/"))
    return dirs


def _extract_failure_upload_paths(job: dict) -> set[str]:
    """Return all artifact upload path entries from failure/cancelled upload-artifact steps."""
    paths: set[str] = set()
    for step in job.get("steps", []):
        if not isinstance(step, dict):
            continue
        uses = str(step.get("uses") or "")
        if not uses.startswith("actions/upload-artifact@"):
            continue
        step_if = str(step.get("if") or "")
        if "failure()" not in step_if and "always()" not in step_if:
            continue
        raw_path = str(step.get("with", {}).get("path") or "")
        for line in raw_path.splitlines():
            stripped = line.strip()
            if stripped:
                paths.add(stripped)
    return paths


def _find_task_to_report_parity_gaps(job_id: str, job: dict) -> list[str]:
    """Return human-readable parity errors for unit test JUnit reporting and lint uploads."""
    errors: list[str] = []
    unit_test_tasks, lint_tasks = _extract_job_gradle_tasks(job)

    if unit_test_tasks:
        reported_dirs = _extract_junit_results_dirs(job)
        for module, task in sorted(unit_test_tasks):
            expected_dir = f"{module}/build/test-results/{task}"
            if expected_dir not in reported_dirs:
                errors.append(
                    f"{job_id}: runs :{module}:{task} but report_junit.py is missing "
                    f"--results-dir {expected_dir} (found {sorted(reported_dirs)})"
                )

    if lint_tasks:
        uploaded_paths = _extract_failure_upload_paths(job)
        lint_modules = sorted({module for module, _ in lint_tasks})
        for module in lint_modules:
            expected_lint_glob = f"{module}/build/reports/lint-results-*.*"
            if expected_lint_glob not in uploaded_paths:
                errors.append(
                    f"{job_id}: runs Android Lint for :{module} but failure/cancelled artifact "
                    f"upload is missing {expected_lint_glob} (found {sorted(uploaded_paths)})"
                )

    return errors


def _is_config_cache_path(path: object) -> bool:
    return any(
        line.strip() == ".gradle/configuration-cache"
        or line.strip().endswith("/.gradle/configuration-cache")
        for line in str(path or "").splitlines()
    )


def _is_pr_only_condition(cond: str) -> bool:
    return "github.event_name == 'pull_request'" in cond and "github.event_name != 'pull_request'" not in cond


def _excludes_pull_request(cond: str) -> bool:
    if "github.event_name != 'pull_request'" not in cond:
        return False
    # Only treat the condition as unconditionally excluding pull_request if it is not
    # disjoined with an alternative branch at top level (e.g. `!= 'pull_request' || ...`).
    return "||" not in cond


def _composite_config_cache_identity(step: dict) -> tuple[str, str, list[str]]:
    """Return (scope, canonical_key, prefix_fallbacks) for a setup-gradle-config-cache step."""
    with_cfg = step.get("with", {}) if isinstance(step.get("with"), dict) else {}
    scope = str(with_cfg.get("scope") or "").strip()
    key_version = str(with_cfg.get("key-version") or "v5").strip() or "v5"
    include_import = str(with_cfg.get("include-import-build-scripts") or "false").strip()
    include_shard_timings = str(with_cfg.get("include-shard-timings") or "false").strip()
    task_signature = str(with_cfg.get("task-signature") or "").strip()
    extra_key_hash = str(with_cfg.get("extra-key-hash") or "").strip()
    key_suffix = str(with_cfg.get("key-suffix") or "").strip()
    base = (
        f"setup-gradle-config-cache:{key_version}:{scope}:"
        f"import={include_import}:shard_timings={include_shard_timings}:"
        f"tasks={task_signature}:extra={extra_key_hash}"
    )
    if key_suffix:
        return scope, f"{base}:{key_suffix}", [f"{base}:"]
    return scope, base, []


def _find_unwritable_config_cache_restores(jobs: dict) -> list[str]:
    """Return contract violations where a config-cache restore lacks a reachable writer."""
    non_pr_writer_keys: set[str] = set()
    pr_writer_keys: set[str] = set()
    for job_id, job in jobs.items():
        if not isinstance(job, dict):
            continue
        job_if = str(job.get("if") or "")
        job_is_pr_only = _is_pr_only_condition(job_if)
        job_excludes_pr = _excludes_pull_request(job_if)
        composite_keys_by_step_id: dict[str, str] = {}
        for step in job.get("steps", []):
            if not isinstance(step, dict):
                continue
            uses = str(step.get("uses") or "")
            if uses == "./.github/actions/setup-gradle-config-cache":
                step_id = str(step.get("id") or "").strip()
                _, canonical_key, _ = _composite_config_cache_identity(step)
                if step_id:
                    composite_keys_by_step_id[step_id] = canonical_key
                continue
            if not uses.startswith("actions/cache/save@"):
                continue
            key = str(step.get("with", {}).get("key") or "").strip()
            if not (
                _is_config_cache_path(step.get("with", {}).get("path"))
                or (key == EXPECTED_CONFIG_CACHE_SAVE_KEY and "restore-config-cache" in composite_keys_by_step_id)
            ):
                continue
            step_if = str(step.get("if") or "")
            if key == EXPECTED_CONFIG_CACHE_SAVE_KEY and "restore-config-cache" in composite_keys_by_step_id:
                resolved_key = composite_keys_by_step_id["restore-config-cache"]
            else:
                resolved_key = key
            if not resolved_key:
                continue
            if not job_is_pr_only and not _is_pr_only_condition(step_if):
                non_pr_writer_keys.add(resolved_key)
            if not job_excludes_pr and not _excludes_pull_request(step_if):
                pr_writer_keys.add(resolved_key)

    errors: list[str] = []
    for job_id, job in jobs.items():
        if not isinstance(job, dict):
            continue
        job_if = str(job.get("if") or "")
        job_is_pr_only = _is_pr_only_condition(job_if)
        job_excludes_pr = _excludes_pull_request(job_if)
        for step in job.get("steps", []):
            if not isinstance(step, dict):
                continue
            uses = str(step.get("uses") or "")
            if uses == "./.github/actions/setup-gradle-config-cache":
                scope, restore_key, restore_fallbacks = _composite_config_cache_identity(step)
                branch_target = scope
            elif uses.startswith("actions/cache/restore@") and _is_config_cache_path(
                step.get("with", {}).get("path")
            ):
                restore_key = str(step.get("with", {}).get("key") or "").strip()
                restore_fallbacks = [
                    line.strip()
                    for line in str(step.get("with", {}).get("restore-keys") or "").splitlines()
                    if line.strip()
                ]
                branch_target = restore_key
            else:
                continue

            step_name = str(step.get("name") or step.get("id") or "<unnamed>")
            step_if = str(step.get("if") or "")
            pr_reachable = not job_excludes_pr and not _excludes_pull_request(step_if)

            if pr_reachable and (
                "github.event_name == 'pull_request'" in branch_target
                or "github.event_name != 'pull_request'" in branch_target
            ):
                errors.append(
                    f"{job_id} ({step_name}): PR-reachable config-cache restore key branches on "
                    f"github.event_name, which non-PR writers never populate: {branch_target}"
                )
                continue

            candidate_writers = (
                (pr_writer_keys | non_pr_writer_keys) if job_is_pr_only else non_pr_writer_keys
            )
            has_exact_writer = restore_key in candidate_writers
            has_prefix_writer = any(
                any(writer_key.startswith(prefix) for writer_key in candidate_writers)
                for prefix in restore_fallbacks
            )
            if not has_exact_writer and not has_prefix_writer:
                scope_label = "PR-only job" if job_is_pr_only else "restore step"
                writer_label = "reachable actions/cache/save writer" if job_is_pr_only else "reachable non-PR actions/cache/save writer"
                errors.append(
                    f"{job_id} ({step_name}): {scope_label} restores config-cache key "
                    f"{restore_key!r} with no {writer_label}"
                )
    return errors


class ReusableVerifyWorkflowTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls) -> None:
        super().setUpClass()
        cls._jobs = _load_reusable_verify_jobs()

    def test_all_gradle_jobs_use_split_build_and_config_caches_with_fallbacks(self) -> None:
        for job_id, (prefix, expected_fallback_prefixes) in EXPECTED_BUILD_CACHE_SPECS.items():
            is_canonical_writer = job_id in CANONICAL_BUILD_CACHE_WRITERS
            with self.subTest(job=job_id):
                steps = self._jobs[job_id]["steps"]

                for step in steps:
                    if not isinstance(step, dict):
                        continue
                    uses = str(step.get("uses") or "")
                    self.assertFalse(
                        uses.startswith("actions/cache@"),
                        f"{job_id}: expected split actions/cache/restore+save, found {uses}",
                    )

                setup_gradle_steps = [
                    s for s in steps
                    if isinstance(s, dict)
                    and str(s.get("uses") or "").startswith("gradle/actions/setup-gradle@")
                ]
                self.assertEqual(len(setup_gradle_steps), 1, f"{job_id}: expected 1 setup-gradle step")
                setup_gradle_with = setup_gradle_steps[0].get("with", {})
                cache_ro = setup_gradle_with.get("cache-read-only")
                if job_id in CANONICAL_SETUP_GRADLE_WRITERS:
                    self.assertEqual(
                        cache_ro,
                        "${{ github.event_name == 'pull_request' || github.ref != 'refs/heads/main' }}",
                        f"{job_id}: canonical setup-gradle writer must only allow main non-PR cache writes",
                    )
                    self.assertEqual(
                        setup_gradle_with.get("cache-cleanup"),
                        "never",
                        f"{job_id}: canonical setup-gradle writer must set cache-cleanup: never to preserve plugin POMs",
                    )
                else:
                    self.assertIs(
                        cache_ro,
                        True,
                        f"{job_id}: non-canonical setup-gradle job must set cache-read-only: true",
                    )

                build_restores = [
                    s for s in steps
                    if isinstance(s, dict)
                    and s.get("uses") == f"actions/cache/restore@{EXPECTED_CACHE_SHA}"
                    and s.get("with", {}).get("path") == "~/.gradle/caches/build-cache-1"
                ]
                build_saves = [
                    (idx, s)
                    for idx, s in enumerate(steps)
                    if isinstance(s, dict)
                    and s.get("uses") == f"actions/cache/save@{EXPECTED_CACHE_SHA}"
                    and s.get("with", {}).get("path") == "~/.gradle/caches/build-cache-1"
                ]
                self.assertEqual(len(build_restores), 1, f"{job_id}: expected 1 build-cache restore step")

                expected_build_key = (
                    f"gradle-build-cache-v2-${{{{ runner.os }}}}-{prefix}"
                    "-${{ github.sha }}-${{ github.run_attempt }}"
                )
                self.assertEqual(build_restores[0].get("id"), "restore-build-cache")
                self.assertEqual(build_restores[0]["with"]["key"], expected_build_key)

                actual_fallbacks = [
                    line.strip()
                    for line in build_restores[0]["with"]["restore-keys"].splitlines()
                    if line.strip()
                ]
                expected_fallbacks = [
                    f"gradle-build-cache-v2-${{{{ runner.os }}}}-{fb}"
                    for fb in expected_fallback_prefixes
                ]
                self.assertEqual(actual_fallbacks, expected_fallbacks)

                if is_canonical_writer:
                    self.assertEqual(len(build_saves), 1, f"{job_id}: canonical writer expected 1 build-cache save step")
                    save_idx, build_save = build_saves[0]
                    save_prefix = EXPECTED_BUILD_CACHE_SAVE_PREFIX_OVERRIDES.get(job_id, prefix)
                    expected_save_key = (
                        f"gradle-build-cache-v2-${{{{ runner.os }}}}-{save_prefix}"
                        "-${{ github.sha }}-${{ github.run_attempt }}"
                    )
                    self.assertEqual(build_save["with"]["key"], expected_save_key)
                    self.assertIs(
                        build_save.get("continue-on-error"),
                        True,
                        f"{job_id}: build-cache save must set continue-on-error: true",
                    )
                    build_save_if = str(build_save.get("if") or "")
                    self.assertIn("always()", build_save_if)
                    self.assertIn("!cancelled()", build_save_if)
                    self.assertIn("github.event_name != 'pull_request'", build_save_if)
                    self.assertIn("github.ref == 'refs/heads/main'", build_save_if)
                    self.assertIn("steps.restore-build-cache.outputs.cache-hit != 'true'", build_save_if)
                    self.assertRegex(
                        build_save_if,
                        r"steps\.[a-z0-9-]+\.outputs\.save_build_cache == 'true'",
                        f"{job_id}: canonical writer must gate build-cache save on new build-cache-1 entries",
                    )
                    gradle_save_build_steps = [
                        s
                        for s in steps
                        if isinstance(s, dict)
                        and "save_build_cache=true" in str(s.get("run") or "")
                        and "comm -13" in str(s.get("run") or "")
                        and "[0-9a-f]{32}" in str(s.get("run") or "")
                    ]
                    self.assertEqual(
                        len(gradle_save_build_steps),
                        1,
                        f"{job_id}: canonical writer must compare 32-hex-char build-cache-1 entries before/after ./gradlew",
                    )

                    prune_steps = [
                        (idx, s)
                        for idx, s in enumerate(steps)
                        if isinstance(s, dict)
                        and "tools/ci/prune_gradle_build_cache.py" in str(s.get("run") or "")
                    ]
                    self.assertEqual(len(prune_steps), 1, f"{job_id}: canonical writer must prune build-cache-1 before save")
                    prune_idx, prune_step = prune_steps[0]
                    self.assertLess(prune_idx, save_idx, f"{job_id}: prune step must precede build-cache save")
                    self.assertEqual(prune_step.get("if"), build_save.get("if"))
                elif job_id in DEDICATED_LINT_BUILD_CACHE_WRITERS:
                    lint_prefix = DEDICATED_LINT_BUILD_CACHE_WRITERS[job_id]
                    expected_lint_key = (
                        f"gradle-build-cache-v2-${{{{ runner.os }}}}-{lint_prefix}"
                        "-${{ github.sha }}-${{ github.run_attempt }}"
                    )
                    lint_restores = [
                        (idx, s)
                        for idx, s in enumerate(steps)
                        if isinstance(s, dict)
                        and s.get("uses") == f"actions/cache/restore@{EXPECTED_CACHE_SHA}"
                        and s.get("with", {}).get("path") == "${{ runner.temp }}/lint-build-cache"
                    ]
                    self.assertEqual(
                        len(lint_restores),
                        1,
                        f"{job_id}: dedicated lint writer expected 1 dedicated lint build-cache restore step",
                    )
                    lint_restore_idx, lint_restore = lint_restores[0]
                    self.assertEqual(lint_restore.get("id"), "restore-lint-build-cache")
                    self.assertEqual(lint_restore["with"]["key"], expected_lint_key)
                    lint_fallbacks = [
                        line.strip()
                        for line in lint_restore["with"]["restore-keys"].splitlines()
                        if line.strip()
                    ]
                    self.assertEqual(
                        lint_fallbacks,
                        [f"gradle-build-cache-v2-${{{{ runner.os }}}}-{lint_prefix}-"],
                    )

                    merge_steps = [
                        (idx, s)
                        for idx, s in enumerate(steps)
                        if isinstance(s, dict)
                        and '"${RUNNER_TEMP}/lint-build-cache"' in str(s.get("run") or "")
                        and "${HOME}/.gradle/caches/build-cache-1" in str(s.get("run") or "")
                        and "mv -n" in str(s.get("run") or "")
                    ]
                    self.assertEqual(
                        len(merge_steps),
                        1,
                        f"{job_id}: dedicated lint writer must merge lint-build-cache into local build-cache-1",
                    )
                    merge_idx, merge_step = merge_steps[0]
                    self.assertLess(
                        lint_restore_idx,
                        merge_idx,
                        f"{job_id}: dedicated lint cache restore must precede merge step",
                    )
                    merge_run = str(merge_step.get("run") or "")
                    self.assertIn(
                        'BEFORE_FILE="${RUNNER_TEMP}/shared-build-cache-before.txt"',
                        merge_run,
                        f"{job_id}: dedicated lint writer must snapshot shared build-cache-1 entries before merging lint cache",
                    )
                    self.assertLess(
                        merge_run.index('BEFORE_FILE="${RUNNER_TEMP}/shared-build-cache-before.txt"'),
                        merge_run.index("${RUNNER_TEMP}/lint-build-cache"),
                        f"{job_id}: shared build-cache snapshot must run before merging lint-build-cache",
                    )

                    self.assertEqual(
                        len(build_saves),
                        0,
                        f"{job_id}: dedicated lint writer must not save full ~/.gradle/caches/build-cache-1",
                    )

                    package_delta_steps = [
                        (idx, s)
                        for idx, s in enumerate(steps)
                        if isinstance(s, dict)
                        and s.get("id") == "package-lint-build-cache-delta"
                    ]
                    self.assertEqual(
                        len(package_delta_steps),
                        1,
                        f"{job_id}: dedicated lint writer must package a comm -13 lint build-cache delta",
                    )
                    pkg_idx, pkg_step = package_delta_steps[0]
                    pkg_run = str(pkg_step.get("run") or "")
                    self.assertIn("comm -13", pkg_run)
                    self.assertIn("${RUNNER_TEMP}/shared-build-cache-before.txt", pkg_run)
                    self.assertIn('DELTA_DIR="${RUNNER_TEMP}/lint-build-cache"', pkg_run)
                    self.assertIn("has_entries=true", pkg_run)
                    pkg_if = str(pkg_step.get("if") or "")
                    self.assertIn("always()", pkg_if)
                    self.assertIn("!cancelled()", pkg_if)
                    self.assertIn("github.event_name != 'pull_request'", pkg_if)
                    self.assertIn("steps.restore-lint-build-cache.outcome == 'success'", pkg_if)
                    self.assertIn("steps.restore-lint-build-cache.outputs.cache-hit != 'true'", pkg_if)
                    self.assertRegex(
                        pkg_if,
                        r"steps\.[a-z0-9-]+\.outputs\.save_build_cache == 'true'",
                        f"{job_id}: dedicated lint writer must gate delta packaging on new build-cache-1 entries",
                    )
                    gradle_save_build_steps = [
                        s
                        for s in steps
                        if isinstance(s, dict)
                        and "save_build_cache=true" in str(s.get("run") or "")
                        and "comm -13" in str(s.get("run") or "")
                        and "[0-9a-f]{32}" in str(s.get("run") or "")
                    ]
                    self.assertEqual(
                        len(gradle_save_build_steps),
                        1,
                        f"{job_id}: dedicated lint writer must compare 32-hex-char build-cache-1 entries before/after ./gradlew",
                    )

                    lint_delta_saves = [
                        (idx, s)
                        for idx, s in enumerate(steps)
                        if isinstance(s, dict)
                        and s.get("uses") == f"actions/cache/save@{EXPECTED_CACHE_SHA}"
                        and s.get("with", {}).get("path") == "${{ runner.temp }}/lint-build-cache"
                    ]
                    self.assertEqual(
                        len(lint_delta_saves),
                        1,
                        f"{job_id}: dedicated lint writer expected 1 lint-build-cache save step",
                    )
                    save_idx, build_save = lint_delta_saves[0]
                    self.assertLess(pkg_idx, save_idx, f"{job_id}: delta packaging must precede cache save")
                    self.assertEqual(build_save["with"]["key"], expected_lint_key)
                    build_save_if = str(build_save.get("if") or "")
                    self.assertIn("always()", build_save_if)
                    self.assertIn("!cancelled()", build_save_if)
                    self.assertIn("github.event_name != 'pull_request'", build_save_if)
                    self.assertIn("github.ref == 'refs/heads/main'", build_save_if)
                    self.assertIn("steps.restore-lint-build-cache.outcome == 'success'", build_save_if)
                    self.assertIn("steps.restore-lint-build-cache.outputs.cache-hit != 'true'", build_save_if)
                    self.assertRegex(
                        build_save_if,
                        r"steps\.[a-z0-9-]+\.outputs\.save_build_cache == 'true'",
                        f"{job_id}: dedicated lint writer must gate build-cache save on new build-cache-1 entries",
                    )
                    self.assertIn("steps.package-lint-build-cache-delta.outputs.has_entries == 'true'", build_save_if)

                    prune_steps = [
                        (idx, s)
                        for idx, s in enumerate(steps)
                        if isinstance(s, dict)
                        and "tools/ci/prune_gradle_build_cache.py" in str(s.get("run") or "")
                    ]
                    self.assertEqual(
                        len(prune_steps),
                        1,
                        f"{job_id}: dedicated lint writer must prune lint-build-cache before save",
                    )
                    prune_idx, prune_step = prune_steps[0]
                    self.assertLess(pkg_idx, prune_idx, f"{job_id}: delta packaging must precede prune step")
                    self.assertLess(prune_idx, save_idx, f"{job_id}: prune step must precede build-cache save")
                    self.assertIn('--cache-dir "${RUNNER_TEMP}/lint-build-cache"', str(prune_step.get("run") or ""))
                    self.assertEqual(prune_step.get("if"), build_save.get("if"))
                else:
                    self.assertEqual(
                        len(build_saves),
                        0,
                        f"{job_id}: non-canonical job must not save gradle-build-cache-v2",
                    )

                gradle_invocations: list[str] = []
                for step in steps:
                    if not isinstance(step, dict):
                        continue
                    run_script = str(step.get("run") or "")
                    if "./gradlew" not in run_script:
                        continue
                    unfolded = re.sub(r"\\\r?\n", " ", run_script)
                    for line in unfolded.splitlines():
                        stripped = line.strip()
                        if not stripped or stripped.startswith("#"):
                            continue
                        if "./gradlew" in stripped and "./gradlew --stop" not in stripped:
                            gradle_invocations.append(stripped)
                self.assertTrue(
                    gradle_invocations,
                    f"{job_id}: expected at least one ./gradlew invocation",
                )
                expected_init_script = (
                    '--init-script "${GITHUB_WORKSPACE}/tools/ci/gradle-cache-retention.init.gradle.kts"'
                    if job_id == "import-build-compile"
                    else "--init-script tools/ci/gradle-cache-retention.init.gradle.kts"
                )
                for invocation in gradle_invocations:
                    self.assertIn(
                        expected_init_script,
                        invocation,
                        f"{job_id}: every ./gradlew invocation must pass {expected_init_script!r}; got {invocation!r}",
                    )

                expected_config_path = (
                    "${{ runner.temp }}/import-build-verify/import-build/.gradle/configuration-cache"
                    if job_id == "import-build-compile"
                    else ".gradle/configuration-cache"
                )
                expected_build_logic_gradle_path = (
                    "${{ runner.temp }}/import-build-verify/import-build/build-logic/.gradle"
                    if job_id == "import-build-compile"
                    else EXPECTED_BUILD_LOGIC_GRADLE_PATH
                )
                expected_build_logic_path = (
                    "${{ runner.temp }}/import-build-verify/import-build/build-logic/build"
                    if job_id == "import-build-compile"
                    else EXPECTED_BUILD_LOGIC_BUILD_PATH
                )
                expected_config_paths = [
                    expected_config_path,
                    expected_build_logic_gradle_path,
                    expected_build_logic_path,
                    EXPECTED_DEPENDENCIES_ACCESSORS_PATH,
                ]

                def _step_cache_paths(step: dict) -> list[str]:
                    return [
                        line.strip()
                        for line in str(step.get("with", {}).get("path") or "").splitlines()
                        if line.strip()
                    ]

                inline_config_restores = [
                    s for s in steps
                    if isinstance(s, dict)
                    and s.get("uses") == f"actions/cache/restore@{EXPECTED_CACHE_SHA}"
                    and expected_config_path in _step_cache_paths(s)
                ]
                self.assertEqual(
                    len(inline_config_restores),
                    0,
                    f"{job_id}: expected centralized ./.github/actions/setup-gradle-config-cache instead of inline actions/cache/restore",
                )
                config_restores = [
                    s for s in steps
                    if isinstance(s, dict)
                    and s.get("uses") == "./.github/actions/setup-gradle-config-cache"
                ]
                config_saves = [
                    s for s in steps
                    if isinstance(s, dict)
                    and s.get("uses") == f"actions/cache/save@{EXPECTED_CACHE_SHA}"
                    and expected_config_path in _step_cache_paths(s)
                ]
                if job_id in CONFIG_CACHE_DISABLED_JOBS:
                    expected_gmd_paths = (
                        [
                            expected_build_logic_gradle_path,
                            expected_build_logic_path,
                            EXPECTED_DEPENDENCIES_ACCESSORS_PATH,
                        ]
                        if job_id == "app-instrumentation"
                        else expected_config_paths
                    )
                    self.assertEqual(
                        len(config_restores),
                        1,
                        f"{job_id}: GMD job must restore build-logic/config cache via setup-gradle-config-cache",
                    )
                    self.assertEqual(
                        _step_cache_paths(config_restores[0]),
                        expected_gmd_paths,
                        f"{job_id}: GMD cache restore paths mismatch",
                    )
                    restore_with = config_restores[0].get("with", {})
                    self.assertEqual(config_restores[0].get("id"), "restore-config-cache")
                    self.assertEqual(restore_with.get("scope"), job_id)
                    self.assertEqual(restore_with.get("key-version"), "v5")
                    self.assertEqual(
                        str(restore_with.get("key-suffix") or "").strip(),
                        "",
                        f"{job_id}: v5 cache restore must omit key-suffix",
                    )
                    self.assertTrue(
                        str(restore_with.get("task-signature") or "").strip(),
                        f"{job_id}: v5 cache restore must pass a non-empty task-signature",
                    )
                    gmd_saves = [
                        s for s in steps
                        if isinstance(s, dict)
                        and s.get("uses") == f"actions/cache/save@{EXPECTED_CACHE_SHA}"
                        and s.get("with", {}).get("key") == EXPECTED_CONFIG_CACHE_SAVE_KEY
                    ]
                    self.assertEqual(
                        len(gmd_saves),
                        1,
                        f"{job_id}: GMD job must have 1 main-only cache save step",
                    )
                    self.assertEqual(
                        _step_cache_paths(gmd_saves[0]),
                        expected_gmd_paths,
                        f"{job_id}: GMD cache save paths must match restore paths",
                    )
                    if job_id == "app-instrumentation":
                        self.assertEqual(
                            len(config_saves),
                            0,
                            f"{job_id}: instrumentation GMD job must not save .gradle/configuration-cache",
                        )
                    else:
                        self.assertEqual(
                            len(config_saves),
                            1,
                            f"{job_id}: macrobenchmark GMD job must save all 4 default config/build-logic paths",
                        )
                    self.assertIs(gmd_saves[0].get("continue-on-error"), True)
                    gmd_save_if = str(gmd_saves[0].get("if") or "")
                    self.assertIn("always()", gmd_save_if)
                    self.assertIn("!cancelled()", gmd_save_if)
                    self.assertNotIn("success()", gmd_save_if)
                    self.assertIn("github.event_name != 'pull_request'", gmd_save_if)
                    self.assertIn("github.ref == 'refs/heads/main'", gmd_save_if)
                    self.assertIn("steps.restore-config-cache.outcome == 'success'", gmd_save_if)
                    self.assertIn("steps.restore-config-cache.outputs.cache-hit != 'true'", gmd_save_if)
                    self.assertIn("hashFiles('build-logic/build/**') != ''", gmd_save_if)
                    gradle_runs_all = [
                        str(s.get("run") or "")
                        for s in steps
                        if isinstance(s, dict) and "./gradlew" in str(s.get("run") or "")
                    ]
                    for run_script in gradle_runs_all:
                        self.assertNotIn(
                            "snapshot_config_cache()",
                            run_script,
                            f"{job_id}: GMD job must not snapshot configuration cache",
                        )
                        self.assertNotIn(
                            "save_config_cache=",
                            run_script,
                            f"{job_id}: GMD job must not emit save_config_cache output",
                        )
                        if "pixel6Api34Atd" in run_script:
                            self.assertIn(
                                "--no-configuration-cache",
                                run_script,
                                f"{job_id}: GMD Gradle invocation must pass --no-configuration-cache",
                            )
                            self.assertIn(
                                "-Dorg.gradle.unsafe.isolated-projects=false",
                                run_script,
                                f"{job_id}: GMD Gradle invocation must pass -Dorg.gradle.unsafe.isolated-projects=false alongside --no-configuration-cache",
                            )
                            self.assertIn("--dependency-verification=strict", run_script)
                            self.assertIn("--build-cache", run_script)
                    continue

                self.assertEqual(len(config_restores), 1, f"{job_id}: expected 1 config-cache restore step")
                self.assertEqual(
                    _step_cache_paths(config_restores[0]),
                    expected_config_paths,
                    f"{job_id}: config-cache restore must co-package build-logic/build and dependencies-accessors",
                )

                expected_scope = EXPECTED_MODE_SCOPED_CONFIG_CACHE_SCOPES.get(job_id, job_id)
                restore_with = config_restores[0].get("with", {})
                self.assertEqual(config_restores[0].get("id"), "restore-config-cache")
                self.assertEqual(restore_with.get("scope"), expected_scope)
                self.assertEqual(restore_with.get("key-version"), "v5")
                self.assertEqual(
                    str(restore_with.get("key-suffix") or "").strip(),
                    "",
                    f"{job_id}: v5 config-cache restore must omit key-suffix for content-addressed exact hits",
                )
                self.assertTrue(
                    str(restore_with.get("task-signature") or "").strip(),
                    f"{job_id}: v5 config-cache restore must pass a non-empty task-signature",
                )
                if job_id == "import-build-compile":
                    self.assertEqual(str(restore_with.get("include-import-build-scripts")), "true")
                else:
                    self.assertNotIn("include-import-build-scripts", restore_with)
                if job_id == "app-unit-tests":
                    self.assertEqual(str(restore_with.get("include-shard-timings")), "true")
                    self.assertEqual(
                        str(restore_with.get("extra-key-hash") or "").strip(),
                        "${{ steps.app-test-list-hash.outputs.hash }}",
                    )
                    hash_step_indices = [
                        i
                        for i, s in enumerate(steps)
                        if isinstance(s, dict) and s.get("id") == "app-test-list-hash"
                    ]
                    restore_step_idx = steps.index(config_restores[0])
                    self.assertEqual(
                        len(hash_step_indices),
                        1,
                        "app-unit-tests must define exactly one app-test-list-hash step",
                    )
                    self.assertLess(
                        hash_step_indices[0],
                        restore_step_idx,
                        "app-unit-tests must compute app-test-list-hash before restore-config-cache",
                    )
                else:
                    self.assertNotIn("include-shard-timings", restore_with)
                    self.assertNotIn("extra-key-hash", restore_with)

                actual_extra_fallbacks = [
                    line.strip()
                    for line in str(restore_with.get("extra-restore-keys") or "").splitlines()
                    if line.strip()
                ]
                if job_id == "core-and-mockgrid":
                    expected_extra_fallbacks = [
                        "gradle-config-cache-v5-${{ runner.os }}-core-and-mockgrid-"
                    ]
                elif job_id == "wear-test-and-lint":
                    expected_extra_fallbacks = [
                        "gradle-config-cache-v5-${{ runner.os }}-wear-test-and-lint-"
                    ]
                else:
                    expected_extra_fallbacks = []
                self.assertEqual(
                    actual_extra_fallbacks,
                    expected_extra_fallbacks,
                    f"{job_id}: config-cache extra-restore-keys mismatch",
                )

                check_steps = [
                    s
                    for s in steps
                    if isinstance(s, dict) and s.get("id") == "check-config-cache"
                ]
                self.assertEqual(
                    len(check_steps),
                    0,
                    f"{job_id}: v3 self-repairing config cache should not define legacy check-config-cache step",
                )

                if job_id in EXPECTED_CONFIG_CACHE_RESTORE_GATES:
                    self.assertEqual(
                        config_restores[0].get("if"),
                        EXPECTED_CONFIG_CACHE_RESTORE_GATES[job_id],
                        f"{job_id}: unexpected config-cache restore gate",
                    )
                else:
                    self.assertNotIn("if", config_restores[0], f"{job_id}: unexpected config-cache restore gate")

                if job_id == "wear-test-and-lint":
                    wear_step = next(
                        s for s in steps if isinstance(s, dict) and s.get("id") == "wear-tests"
                    )
                    wear_run = str(wear_step.get("run") or "")
                    wear_build_invocations = wear_run.count("./gradlew") - wear_run.count("./gradlew --stop")
                    self.assertEqual(
                        wear_build_invocations,
                        2,
                        "wear-tests must invoke ./gradlew separately for debug and release task graphs so main populates both config-cache entries",
                    )
                    self.assertIn('DAEMON_FLAG="--no-daemon"', wear_run)
                    self.assertIn('DAEMON_FLAG="--daemon"', wear_run)
                    self.assertIn("trap './gradlew --stop || true' EXIT", wear_run)
                    release_block_idx = wear_run.index('./gradlew "${RELEASE_ARGS[@]}"')
                    pre_snapshot_stop_idx = wear_run.index("./gradlew --stop", release_block_idx)
                    snapshot_after_idx = wear_run.index('CONFIG_CACHE_AFTER="$(snapshot_config_cache)"')
                    self.assertLess(
                        pre_snapshot_stop_idx,
                        snapshot_after_idx,
                        "wear-tests must stop the job-scoped Gradle daemon before snapshotting configuration cache",
                    )
                    self.assertIn("DEBUG_RC=0", wear_run)
                    self.assertIn("RELEASE_RC=0", wear_run)
                    self.assertIn('exit "${DEBUG_RC}"', wear_run)
                    self.assertIn('exit "${RELEASE_RC}"', wear_run)

                self.assertEqual(len(config_saves), 1, f"{job_id}: expected 1 config-cache save step")
                self.assertEqual(
                    _step_cache_paths(config_saves[0]),
                    expected_config_paths,
                    f"{job_id}: config-cache save must co-package dependencies-accessors",
                )
                self.assertEqual(config_saves[0]["with"]["key"], EXPECTED_CONFIG_CACHE_SAVE_KEY)

                config_save_if = str(config_saves[0].get("if") or "")
                self.assertIn(
                    "always()",
                    config_save_if,
                    f"{job_id}: config cache save must use always() to survive downstream test/lint failures",
                )
                self.assertIn(
                    "!cancelled()",
                    config_save_if,
                    f"{job_id}: config cache save must skip cancelled runs",
                )
                self.assertNotIn(
                    "success()",
                    config_save_if,
                    f"{job_id}: config cache save must not gate on success()",
                )
                self.assertIn(
                    "github.event_name != 'pull_request'",
                    config_save_if,
                    f"{job_id}: config cache save must skip pull_request events",
                )
                self.assertNotIn(
                    "github.event.pull_request.head.repo.full_name",
                    config_save_if,
                    f"{job_id}: config cache save must not gate on pull_request.head.repo.full_name",
                )
                self.assertIn("steps.restore-config-cache.outcome == 'success'", config_save_if)
                self.assertIn("steps.restore-config-cache.outputs.cache-hit != 'true'", config_save_if)
                self.assertIn(
                    EXPECTED_CONFIG_CACHE_SAVE_GATES[job_id],
                    config_save_if,
                    f"{job_id}: v3 config cache save must require save_config_cache == 'true'",
                )
                gradle_runs_all = [
                    str(s.get("run") or "")
                    for s in steps
                    if isinstance(s, dict) and "./gradlew" in str(s.get("run") or "")
                ]
                snapshot_runs = [
                    r for r in gradle_runs_all if "snapshot_config_cache()" in r
                ]
                self.assertTrue(
                    any("save_config_cache=true" in r for r in snapshot_runs),
                    f"{job_id}: Gradle step must snapshot configuration cache before/after execution",
                )
                for run_script in snapshot_runs:
                    self.assertNotIn(
                        "%T@",
                        run_script,
                        f"{job_id}: snapshot_config_cache() must not use mtime (%T@) timestamps",
                    )
                    self.assertIn(
                        "sha256sum",
                        run_script,
                        f"{job_id}: snapshot_config_cache() must compute content-based SHA-256 fingerprints",
                    )
                    self.assertIn("! -name '*.lock'", run_script)
                    self.assertIn("! -name 'gc.properties'", run_script)

    def test_ci_workflow_prunes_superseded_build_caches_on_main_push_or_dispatch(self) -> None:
        ci_wf = _load_workflow(CI_YML)
        self.assertEqual(ci_wf.get("permissions"), {"contents": "read"})
        self.assertNotIn("concurrency", ci_wf)
        ci_concurrency = (ci_wf["jobs"]["verify"]).get("concurrency") or {}
        self.assertEqual(
            " ".join(str(ci_concurrency.get("group") or "").split()),
            (
                "${{ github.event_name == 'workflow_dispatch' && "
                "format('ci-dispatch-{0}', github.run_id) || "
                "format('ci-{0}-{1}-{2}', github.workflow, github.event_name, github.event.pull_request.number || github.ref) }}"
            ),
        )
        self.assertEqual(
            ci_concurrency.get("cancel-in-progress"),
            "${{ github.event_name == 'pull_request' || github.event_name == 'merge_group' }}",
        )
        guardrails_conc = (ci_wf["jobs"]["main-static-guardrails"]).get("concurrency") or {}
        guardrails_group = str(guardrails_conc.get("group") or "").strip()
        self.assertEqual(guardrails_group, "ci-main-static-guardrails-${{ github.ref }}")
        self.assertNotIn("github.run_id", guardrails_group)
        self.assertNotEqual(guardrails_group, " ".join(str(ci_concurrency.get("group") or "").split()))
        self.assertIs(guardrails_conc.get("cancel-in-progress"), False)
        cancel_closed_job = ci_wf["jobs"].get("cancel-closed-pr") or {}
        self.assertTrue(cancel_closed_job, "ci.yml must define cancel-closed-pr job")
        cancel_closed_conc = cancel_closed_job.get("concurrency") or {}
        self.assertEqual(
            " ".join(str(cancel_closed_conc.get("group") or "").split()),
            "${{ format('ci-{0}-{1}-{2}', github.workflow, github.event_name, github.event.pull_request.number || github.ref) }}",
        )
        self.assertEqual(
            cancel_closed_conc.get("cancel-in-progress"),
            "${{ github.event_name == 'pull_request' }}",
        )
        self.assertNotIn("permissions", cancel_closed_job)
        self.assertNotIn(
            "prune-superseded-caches",
            ci_wf["jobs"],
            "ci.yml must not run prune-superseded-caches (extracted to prune-actions-caches.yml)",
        )
        for job_id, job in ci_wf["jobs"].items():
            job_perms = job.get("permissions") or {}
            self.assertNotEqual(
                job_perms.get("actions"),
                "write",
                f"{job_id}: ci.yml must never request actions: write",
            )
            if job_id == "scheduled-main-check":
                self.assertEqual(
                    job_perms,
                    {"contents": "read", "actions": "read"},
                    "scheduled-main-check must request only contents: read and actions: read",
                )
            else:
                self.assertNotIn(
                    "actions",
                    job_perms,
                    f"{job_id}: ci.yml must hold only contents: read",
                )

        prune_wf = _load_workflow(PRUNE_ACTIONS_CACHES_YML)
        prune_on = prune_wf.get("on") or prune_wf.get("true") or {}
        self.assertIn("workflow_run", prune_on, "prune-actions-caches.yml must run after CI completes on main")
        prune_workflow_run = prune_on.get("workflow_run") or {}
        self.assertEqual(prune_workflow_run.get("workflows"), ["CI"])
        self.assertEqual(prune_workflow_run.get("types"), ["completed"])
        self.assertEqual(prune_workflow_run.get("branches"), ["main"])
        self.assertIn("schedule", prune_on, "prune-actions-caches.yml must run on schedule")
        self.assertIn("workflow_dispatch", prune_on, "prune-actions-caches.yml must allow workflow_dispatch")
        self.assertEqual(prune_wf.get("permissions"), {"contents": "read"})
        prune_concurrency = prune_wf.get("concurrency") or {}
        self.assertTrue(str(prune_concurrency.get("group") or "").strip())
        self.assertIs(
            prune_concurrency.get("cancel-in-progress"),
            False,
            "prune-actions-caches.yml must use non-cancelling concurrency",
        )
        prune_job = prune_wf["jobs"]["prune-superseded-caches"]
        self.assertEqual(
            " ".join(str(prune_job.get("if") or "").split()),
            "github.ref == 'refs/heads/main' && (github.event_name != 'workflow_run' || github.event.workflow_run.conclusion != 'cancelled')",
        )
        self.assertEqual(
            prune_job.get("permissions"),
            {"contents": "read", "actions": "write"},
        )
        steps = prune_job.get("steps", [])
        checkout_steps = [
            s for s in steps
            if isinstance(s, dict) and str(s.get("uses") or "").startswith("actions/checkout@")
        ]
        self.assertEqual(len(checkout_steps), 1, "prune-superseded-caches must check out tools/ci")
        self.assertEqual(checkout_steps[0].get("with", {}).get("sparse-checkout"), "tools/ci")
        run_script = "\n".join(
            str(s.get("run") or "") for s in steps if isinstance(s, dict)
        )
        self.assertIn('python3 tools/ci/prune_actions_caches.py --repo "${GITHUB_REPOSITORY}"', run_script)
        for prefix, _ in CANONICAL_BUILD_CACHE_WRITERS.values():
            expected_key_prefix = f"gradle-build-cache-v2-Linux-{prefix}-"
            self.assertEqual(
                prune_actions_caches.CANONICAL_BUILD_CACHE_PREFIXES.get(expected_key_prefix),
                prefix,
                f"prune_actions_caches.py must register canonical build cache scope {prefix!r}",
            )
        for job_id, save_prefix in EXPECTED_BUILD_CACHE_SAVE_PREFIX_OVERRIDES.items():
            parent_prefix, _ = CANONICAL_BUILD_CACHE_WRITERS[job_id]
            sample_key = f"gradle-build-cache-v2-Linux-{save_prefix}-deadbeef-1"
            self.assertEqual(
                prune_actions_caches._classify_build_cache_scope(sample_key),
                parent_prefix,
                f"prune_actions_caches.py must classify {sample_key!r} under canonical scope {parent_prefix!r}",
            )
        for prefix in DEDICATED_LINT_BUILD_CACHE_WRITERS.values():
            expected_key_prefix = f"gradle-build-cache-v2-Linux-{prefix}-"
            self.assertEqual(
                prune_actions_caches.CANONICAL_BUILD_CACHE_PREFIXES.get(expected_key_prefix),
                prefix,
                f"prune_actions_caches.py must register dedicated lint build cache scope {prefix!r}",
            )
        self.assertEqual(
            set(prune_actions_caches.CANONICAL_SETUP_GRADLE_JOBS),
            CANONICAL_SETUP_GRADLE_WRITERS,
            "prune_actions_caches.py must register the exact canonical setup-gradle writers",
        )

    def test_opensim_live_workflow_uses_readonly_setup_gradle_and_main_seeded_opensim_dist(self) -> None:
        wf = _load_workflow(REUSABLE_OPENSIM_LIVE_YML)
        action = _load_workflow(REPO_ROOT / ".github" / "actions" / "setup-opensim-dist" / "action.yml")
        action_steps = action.get("runs", {}).get("steps") or []
        action_restores = [
            s for s in action_steps
            if isinstance(s, dict)
            and s.get("uses") == f"actions/cache/restore@{EXPECTED_CACHE_SHA}"
        ]
        action_saves = [
            s for s in action_steps
            if isinstance(s, dict)
            and s.get("uses") == f"actions/cache/save@{EXPECTED_CACHE_SHA}"
        ]
        self.assertEqual(len(action_restores), 1)
        self.assertEqual(action_restores[0].get("id"), "restore-opensim-dist")
        self.assertEqual(len(action_saves), 1)
        self.assertIs(action_saves[0].get("continue-on-error"), True)
        save_if = str(action_saves[0].get("if") or "")
        self.assertIn("inputs.save_cache == 'true'", save_if)
        self.assertIn("github.event_name != 'pull_request'", save_if)
        self.assertIn("github.ref == 'refs/heads/main'", save_if)
        self.assertIn("steps.restore-opensim-dist.outcome == 'success'", save_if)
        self.assertIn("steps.restore-opensim-dist.outputs.cache-hit != 'true'", save_if)

        for job_id, expects_save in (
            ("opensim-live-gate", True),
            ("opensim-workload-benchmarks", True),
        ):
            with self.subTest(job=job_id):
                steps = wf["jobs"][job_id]["steps"]
                for step in steps:
                    if not isinstance(step, dict):
                        continue
                    uses = str(step.get("uses") or "")
                    self.assertFalse(
                        uses.startswith("actions/cache@"),
                        f"{job_id}: expected split actions/cache/restore+save, found {uses}",
                    )
                gradle_steps = [
                    s for s in steps
                    if isinstance(s, dict)
                    and str(s.get("uses") or "").startswith("gradle/actions/setup-gradle@")
                ]
                self.assertEqual(len(gradle_steps), 1)
                self.assertIs(
                    gradle_steps[0].get("with", {}).get("cache-read-only"),
                    True,
                    f"{job_id}: opensim-live.yml must keep setup-gradle read-only",
                )
                dist_setup_steps = [
                    s for s in steps
                    if isinstance(s, dict)
                    and s.get("uses") == "./.github/actions/setup-opensim-dist"
                ]
                self.assertEqual(len(dist_setup_steps), 1)
                if job_id == "opensim-workload-benchmarks":
                    save_cache_expr = str((dist_setup_steps[0].get("with") or {}).get("save_cache") or "")
                    self.assertIn("matrix.profile == 'sparse-baseline'", save_cache_expr)
                elif not expects_save:
                    self.assertEqual(str((dist_setup_steps[0].get("with") or {}).get("save_cache")), "false")

    def _assert_read_only_refresh_gradle_caches(
        self,
        job_label: str,
        steps: list,
        config_scope: str | None,
        build_cache_scopes: tuple[str, ...] = ("app-build", "core"),
        expected_gradle_steps: int = 1,
        required_gradle_step_id: str | None = None,
    ) -> None:
        self.assertTrue(build_cache_scopes, f"{job_label}: build_cache_scopes must be non-empty")
        for step in steps:
            if not isinstance(step, dict):
                continue
            uses = str(step.get("uses") or "")
            self.assertFalse(
                uses.startswith("actions/cache@"),
                f"{job_label}: expected split actions/cache/restore+save, found {uses}",
            )

        setup_gradle_steps = [
            s
            for s in steps
            if isinstance(s, dict)
            and str(s.get("uses") or "").startswith("gradle/actions/setup-gradle@")
        ]
        self.assertEqual(len(setup_gradle_steps), 1, f"{job_label}: expected 1 setup-gradle step")
        setup_gradle_with = setup_gradle_steps[0].get("with", {})
        self.assertIs(
            setup_gradle_with.get("cache-read-only"),
            True,
            f"{job_label}: baseline refresh job must set setup-gradle cache-read-only: true",
        )
        self.assertEqual(
            setup_gradle_with.get("gradle-home-cache-excludes"),
            "caches/build-cache-1",
            f"{job_label}: setup-gradle must exclude caches/build-cache-1",
        )

        build_restores = [
            (idx, s)
            for idx, s in enumerate(steps)
            if isinstance(s, dict)
            and s.get("uses") == f"actions/cache/restore@{EXPECTED_CACHE_SHA}"
            and s.get("with", {}).get("path") == "~/.gradle/caches/build-cache-1"
        ]
        build_saves = [
            (idx, s)
            for idx, s in enumerate(steps)
            if isinstance(s, dict)
            and s.get("uses") == f"actions/cache/save@{EXPECTED_CACHE_SHA}"
            and s.get("with", {}).get("path") == "~/.gradle/caches/build-cache-1"
        ]
        self.assertEqual(len(build_restores), 1, f"{job_label}: expected 1 build-cache restore step")
        self.assertEqual(
            len(build_saves),
            0,
            f"{job_label}: baseline refresh job must not save gradle-build-cache-v2",
        )

        build_restore_idx, build_restore = build_restores[0]
        expected_build_key = (
            f"gradle-build-cache-v2-${{{{ runner.os }}}}-{build_cache_scopes[0]}-"
            "${{ github.sha }}-${{ github.run_attempt }}"
        )
        self.assertEqual(build_restore.get("id"), "restore-build-cache")
        self.assertEqual(build_restore["with"]["key"], expected_build_key)

        actual_fallbacks = [
            line.strip()
            for line in build_restore["with"]["restore-keys"].splitlines()
            if line.strip()
        ]
        expected_fallbacks = [
            f"gradle-build-cache-v2-${{{{ runner.os }}}}-{scope}-"
            for scope in build_cache_scopes
        ]
        self.assertEqual(actual_fallbacks, expected_fallbacks)

        expected_config_paths = [
            ".gradle/configuration-cache",
            EXPECTED_BUILD_LOGIC_GRADLE_PATH,
            EXPECTED_BUILD_LOGIC_BUILD_PATH,
            "~/.gradle/caches/*/dependencies-accessors",
        ]

        def _cache_paths(step: dict) -> list[str]:
            return [
                line.strip()
                for line in str(step.get("with", {}).get("path") or "").splitlines()
                if line.strip()
            ]

        inline_config_restores = [
            s
            for s in steps
            if isinstance(s, dict)
            and s.get("uses") == f"actions/cache/restore@{EXPECTED_CACHE_SHA}"
            and ".gradle/configuration-cache" in _cache_paths(s)
        ]
        self.assertEqual(
            len(inline_config_restores),
            0,
            f"{job_label}: expected centralized ./.github/actions/setup-gradle-config-cache instead of inline actions/cache/restore",
        )
        config_restores = [
            (idx, s)
            for idx, s in enumerate(steps)
            if isinstance(s, dict)
            and s.get("uses") == "./.github/actions/setup-gradle-config-cache"
        ]
        config_saves = [
            (idx, s)
            for idx, s in enumerate(steps)
            if isinstance(s, dict)
            and s.get("uses") == f"actions/cache/save@{EXPECTED_CACHE_SHA}"
            and ".gradle/configuration-cache" in _cache_paths(s)
        ]
        check_config_steps = [
            (idx, s)
            for idx, s in enumerate(steps)
            if isinstance(s, dict) and s.get("id") == "check-config-cache"
        ]
        self.assertEqual(
            len(check_config_steps),
            0,
            f"{job_label}: refresh job should not define legacy check-config-cache step",
        )

        gradle_indices = [
            idx
            for idx, s in enumerate(steps)
            if isinstance(s, dict) and "./gradlew" in str(s.get("run") or "")
        ]
        self.assertEqual(
            len(gradle_indices),
            expected_gradle_steps,
            f"{job_label}: expected {expected_gradle_steps} ./gradlew step(s)",
        )
        primary_gradle_run = str(steps[gradle_indices[0]].get("run") or "")
        effective_gradle_run = primary_gradle_run
        if "tools/ci/run_gmd_slices.py" in primary_gradle_run:
            effective_gradle_run = (
                primary_gradle_run
                + "\n"
                + (REPO_ROOT / "tools" / "ci" / "run_gmd_slices.py").read_text(encoding="utf-8")
            )
        if required_gradle_step_id is not None:
            self.assertEqual(
                steps[gradle_indices[0]].get("id"),
                required_gradle_step_id,
                f"{job_label}: primary ./gradlew step must have id {required_gradle_step_id!r}",
            )

        if config_scope is None:
            self.assertEqual(
                len(config_restores),
                0,
                f"{job_label}: GMD refresh job must not restore Gradle configuration cache",
            )
            self.assertEqual(
                len(config_saves),
                0,
                f"{job_label}: GMD refresh job must not save Gradle configuration cache",
            )
            self.assertNotIn("snapshot_config_cache()", effective_gradle_run)
            self.assertNotIn("save_config_cache=", effective_gradle_run)
            self.assertIn("--no-configuration-cache", effective_gradle_run)
            self.assertIn("-Dorg.gradle.unsafe.isolated-projects=false", effective_gradle_run)
            self.assertIn("--dependency-verification=strict", effective_gradle_run)
            self.assertIn("--build-cache", effective_gradle_run)
            for gradle_idx in gradle_indices:
                self.assertLess(build_restore_idx, gradle_idx)
            return

        self.assertEqual(len(config_restores), 1, f"{job_label}: expected 1 config-cache restore step")
        self.assertEqual(len(config_saves), 1, f"{job_label}: expected 1 config-cache save step")

        config_restore_idx, config_restore = config_restores[0]
        config_save_idx, config_save = config_saves[0]
        restore_with = config_restore.get("with", {})
        self.assertEqual(config_restore.get("id"), "restore-config-cache")
        self.assertEqual(restore_with.get("scope"), config_scope)
        self.assertEqual(restore_with.get("key-version"), "v5")
        self.assertEqual(
            str(restore_with.get("key-suffix") or "").strip(),
            "",
            f"{job_label}: v5 config-cache restore must omit key-suffix for content-addressed exact hits",
        )
        self.assertTrue(
            str(restore_with.get("task-signature") or "").strip(),
            f"{job_label}: v5 config-cache restore must pass a non-empty task-signature",
        )
        self.assertEqual(
            _cache_paths(config_restore),
            expected_config_paths,
            f"{job_label}: config-cache restore must co-package build-logic/build and dependencies-accessors",
        )
        self.assertEqual(
            _cache_paths(config_save),
            expected_config_paths,
            f"{job_label}: config-cache save must co-package build-logic/build and dependencies-accessors",
        )
        self.assertEqual(config_save["with"]["key"], EXPECTED_CONFIG_CACHE_SAVE_KEY)

        config_save_if = str(config_save.get("if") or "")
        self.assertIn(
            "always()",
            config_save_if,
            f"{job_label}: config cache save must use always()",
        )
        self.assertIn(
            "!cancelled()",
            config_save_if,
            f"{job_label}: config cache save must guard with !cancelled()",
        )
        self.assertNotIn(
            "success()",
            config_save_if,
            f"{job_label}: config cache save must not gate on success()",
        )
        self.assertIn("steps.restore-config-cache.outcome == 'success'", config_save_if)
        self.assertIn("steps.restore-config-cache.outputs.cache-hit != 'true'", config_save_if)

        self.assertNotIn("include-shard-timings", restore_with)
        self.assertIn("snapshot_config_cache()", primary_gradle_run)
        self.assertNotIn(
            "%T@",
            primary_gradle_run,
            f"{job_label}: snapshot_config_cache() must not use mtime (%T@) timestamps",
        )
        self.assertIn("sha256sum", primary_gradle_run)
        self.assertIn("! -name '*.lock'", primary_gradle_run)
        self.assertIn("! -name 'gc.properties'", primary_gradle_run)
        self.assertIn("save_config_cache=true", primary_gradle_run)
        self.assertIn("save_config_cache=false", primary_gradle_run)
        if required_gradle_step_id is not None:
            self.assertIn(f"steps.{required_gradle_step_id}.outcome != 'skipped'", config_save_if)
            self.assertIn(
                f"steps.{required_gradle_step_id}.outputs.save_config_cache == 'true'",
                config_save_if,
            )
            self.assertNotIn(f"steps.{required_gradle_step_id}.outcome == 'success'", config_save_if)
        for gradle_idx in gradle_indices:
            self.assertLess(build_restore_idx, gradle_idx)
            self.assertLess(config_restore_idx, gradle_idx)
            self.assertGreater(config_save_idx, gradle_idx)

    def _assert_refresh_ccache_wiring(
        self,
        job_label: str,
        steps: list,
        *,
        scope: str,
        fallback_scope: str | None,
        required_test_step_id: str,
        require_stats: bool,
    ) -> None:
        inline_setup_steps = [
            s
            for s in steps
            if isinstance(s, dict) and "./tools/ci/install_ccache.sh" in str(s.get("run") or "")
        ]
        self.assertEqual(
            len(inline_setup_steps),
            0,
            f"{job_label}: expected centralized ./.github/actions/setup-ccache instead of inline install_ccache.sh",
        )

        ccache_restores = [
            (idx, s)
            for idx, s in enumerate(steps)
            if isinstance(s, dict) and s.get("uses") == "./.github/actions/setup-ccache"
        ]
        ccache_saves = [
            (idx, s)
            for idx, s in enumerate(steps)
            if isinstance(s, dict)
            and s.get("uses") == f"actions/cache/save@{EXPECTED_CACHE_SHA}"
            and s.get("with", {}).get("path") == "~/.cache/ccache"
        ]
        self.assertEqual(len(ccache_restores), 1, f"{job_label}: expected 1 setup-ccache step")
        self.assertEqual(len(ccache_saves), 1, f"{job_label}: expected 1 ccache save step")

        restore_idx, restore_step = ccache_restores[0]
        save_idx, save_step = ccache_saves[0]
        self.assertEqual(restore_step.get("id"), "restore-ccache")
        self.assertEqual(restore_step["with"]["profile"], scope)
        self.assertEqual(
            save_step["with"]["key"],
            "${{ steps.restore-ccache.outputs.cache-key }}",
        )
        actual_fallbacks = [
            line.strip()
            for line in str(restore_step["with"].get("fallback_profiles") or "").replace(",", "\n").splitlines()
            if line.strip()
        ]
        expected_fallbacks = [] if fallback_scope is None else [fallback_scope]
        self.assertEqual(actual_fallbacks, expected_fallbacks)

        save_if = str(save_step.get("if") or "")
        self.assertIn("always()", save_if)
        self.assertIn("!cancelled()", save_if)
        self.assertNotIn("success()", save_if)
        self.assertIn(f"steps.{required_test_step_id}.outcome != 'skipped'", save_if)
        self.assertNotIn(f"steps.{required_test_step_id}.outcome == 'success'", save_if)
        self.assertIn("steps.restore-ccache.outcome == 'success'", save_if)
        self.assertIn("steps.restore-ccache.outputs.cache-hit != 'true'", save_if)
        self.assertIn("steps.check-ccache.outputs.has_entries == 'true'", save_if)

        check_ccache_steps = [
            (idx, s)
            for idx, s in enumerate(steps)
            if isinstance(s, dict) and s.get("id") == "check-ccache"
        ]
        self.assertEqual(len(check_ccache_steps), 1, f"{job_label}: expected 1 check-ccache step")
        check_ccache_idx, check_ccache_step = check_ccache_steps[0]
        self.assertLess(check_ccache_idx, save_idx)
        check_ccache_if = str(check_ccache_step.get("if") or "")
        self.assertIn("always()", check_ccache_if)
        self.assertIn("!cancelled()", check_ccache_if)
        self.assertNotIn("success()", check_ccache_if)
        self.assertIn(f"steps.{required_test_step_id}.outcome != 'skipped'", check_ccache_if)
        self.assertNotIn(f"steps.{required_test_step_id}.outcome == 'success'", check_ccache_if)
        self.assertIn("steps.restore-ccache.outcome == 'success'", check_ccache_if)
        self.assertIn("steps.restore-ccache.outputs.cache-hit != 'true'", check_ccache_if)
        check_ccache_run = str(check_ccache_step.get("run") or "")
        self.assertIn(".cache/ccache", check_ccache_run)
        self.assertIn("has_entries=true", check_ccache_run)
        self.assertIn("has_entries=false", check_ccache_run)

        gradle_steps = [
            (idx, s)
            for idx, s in enumerate(steps)
            if isinstance(s, dict) and "./gradlew" in str(s.get("run") or "")
        ]
        self.assertEqual(len(gradle_steps), 1, f"{job_label}: expected 1 ./gradlew step")
        gradle_idx, gradle_step = gradle_steps[0]
        self.assertEqual(gradle_step.get("id"), required_test_step_id)
        gradle_run = str(gradle_step.get("run") or "")
        self.assertNotIn("-Plinkpoint.ccachePath=", gradle_run)
        self.assertIn("--dependency-verification=strict", gradle_run)

        self.assertLess(restore_idx, gradle_idx)
        self.assertGreater(check_ccache_idx, gradle_idx)
        self.assertGreater(save_idx, gradle_idx)

        if require_stats:
            stats_steps = [
                (idx, s)
                for idx, s in enumerate(steps)
                if isinstance(s, dict) and "ccache -s" in str(s.get("run") or "")
            ]
            self.assertEqual(len(stats_steps), 1, f"{job_label}: expected 1 ccache -s step")
            stats_idx, stats_step = stats_steps[0]
            stats_if = str(stats_step.get("if") or "")
            self.assertIn("always()", stats_if)
            self.assertIn("!cancelled()", stats_if)
            self.assertIn("steps.restore-ccache.outcome != 'skipped'", stats_if)
            self.assertGreater(stats_idx, gradle_idx)

    def test_benchmark_baseline_refresh_uses_split_build_and_config_caches(self) -> None:
        wf = _load_workflow(BENCHMARK_BASELINE_REFRESH_YML)
        steps = wf["jobs"]["refresh-baseline"]["steps"]

        sdk_steps = [
            s
            for s in steps
            if isinstance(s, dict) and s.get("uses") == "./.github/actions/setup-android-sdk"
        ]
        self.assertEqual(len(sdk_steps), 1)
        self.assertIs(
            sdk_steps[0].get("with", {}).get("include-ndk"),
            False,
            "refresh-baseline: JVM benchmark refresh must pass include-ndk: false to setup-android-sdk",
        )

        self._assert_read_only_refresh_gradle_caches(
            "refresh-baseline",
            steps,
            "benchmarks",
            build_cache_scopes=("app-debug", "lib-debug", "app-build", "core"),
            expected_gradle_steps=2,
            required_gradle_step_id="benchmark-tests",
        )

    def test_opensim_workload_calibration_requires_strict_single_attempt_samples(self) -> None:
        jobs = _load_workflow(OPENSIM_WORKLOAD_BASELINE_REFRESH_YML)["jobs"]
        capture_steps = jobs["capture-opensim-profile"]["steps"]
        refresh_steps = jobs["refresh-opensim-baseline"]["steps"]
        capture = next(step["run"] for step in capture_steps if step.get("name") == "Run multi-sample OpenSim workload profile")
        aggregate = next(step["run"] for step in refresh_steps if step.get("name") == "Aggregate multi-sample OpenSim workload baseline candidate")
        self.assertIn("set -euo pipefail", capture)
        self.assertIn("--strict-budgets", capture)
        self.assertEqual(capture.count("python3 tools/opensim/live.py"), 1)
        self.assertNotIn("if python3 tools/opensim/live.py", capture)
        self.assertNotIn("for attempt", capture)
        self.assertIn("--require-max-spread", aggregate)
        self.assertIn("--require-run-provenance", aggregate)
        self.assertNotIn("--warn-on-spread", aggregate)

    def test_guardrails_consolidated_into_detect_changes_and_verify_gate_fails_closed(self) -> None:
        self.assertNotIn("repo-guardrails", self._jobs)

        detect_job = self._jobs["detect-changes"]
        self.assertNotIn("needs", detect_job)
        self.assertNotIn("if", detect_job)
        self.assertEqual(detect_job.get("timeout-minutes"), 10)

        steps = detect_job.get("steps", [])
        duplicate_idx = next(
            idx for idx, step in enumerate(steps) if isinstance(step, dict) and step.get("id") == "duplicate-guard"
        )
        checkout_idx = next(
            idx
            for idx, step in enumerate(steps)
            if isinstance(step, dict) and str(step.get("uses") or "").startswith("actions/checkout@")
        )
        changes_idx = next(
            idx for idx, step in enumerate(steps) if isinstance(step, dict) and step.get("id") == "changes"
        )
        guardrail_indices = [
            idx
            for idx, step in enumerate(steps)
            if isinstance(step, dict) and "tools/ci/check_repo_guardrails.sh" in str(step.get("run") or "")
        ]
        self.assertLess(duplicate_idx, checkout_idx)
        self.assertLess(checkout_idx, changes_idx)
        self.assertEqual(len(guardrail_indices), 1)
        guardrail_idx = guardrail_indices[0]
        self.assertGreater(guardrail_idx, changes_idx)
        self.assertEqual(
            str(steps[guardrail_idx].get("if") or "").strip(),
            "steps.changes.outputs.pr_closed != 'true'",
        )
        self.assertIn('echo "pr_closed=true"', str(steps[changes_idx].get("run") or ""))

        downstream_jobs = [
            job_id for job_id in self._jobs if job_id not in {"detect-changes", "verify-gate"}
        ]
        self.assertEqual(len(downstream_jobs), 21)
        for job_id in downstream_jobs:
            job = self._jobs[job_id]
            needs = job.get("needs", [])
            needs_list = [needs] if isinstance(needs, str) else list(needs)
            self.assertIn(
                "detect-changes",
                needs_list,
                f"Job {job_id!r} must depend on detect-changes",
            )
            self.assertNotIn(
                "repo-guardrails",
                needs_list,
                f"Job {job_id!r} must not depend on removed repo-guardrails job",
            )
            self.assertNotIn(
                "needs.repo-guardrails",
                str(job.get("if") or ""),
                f"Job {job_id!r} must not reference needs.repo-guardrails in if",
            )

        verify_gate_job = self._jobs["verify-gate"]
        verify_gate_needs = verify_gate_job.get("needs", [])
        self.assertIn("detect-changes", verify_gate_needs)
        self.assertNotIn("repo-guardrails", verify_gate_needs)
        self.assertEqual(str(verify_gate_job.get("if") or "").strip(), "${{ !cancelled() }}")
        verify_gate_runs = "\n".join(
            str(step.get("run") or "")
            for step in verify_gate_job.get("steps", [])
            if isinstance(step, dict)
        )
        self.assertIn('if [ "${DETECT_CHANGES_RESULT}" != "success" ]; then', verify_gate_runs)
        self.assertNotIn("REPO_GUARDRAILS_RESULT", verify_gate_runs)

    def test_app_lint_debug_runs_in_parallel_job_independent_of_unit_tests(self) -> None:
        self.assertNotIn("app-test-and-lint", self._jobs)

        library_modules = (
            ":viewer-contracts",
            ":world",
            ":viewer-data",
            ":media-audio",
            ":viewer-host",
            ":viewer-theme",
            ":viewer-ui-state",
            ":viewer-ui-components",
            ":viewer-host-ui",
            ":feature-build-studio",
            ":feature-settings",
            ":feature-inventory",
            ":feature-social",
            ":feature-world-tools",
        )

        lib_compile_job = self._jobs["lib-compile-debug"]
        self.assertEqual(lib_compile_job.get("needs"), ["detect-changes"])
        self.assertEqual(lib_compile_job.get("if"), "needs.detect-changes.outputs.app == 'true'")
        self.assertEqual(
            lib_compile_job.get("timeout-minutes"),
            "${{ github.event_name == 'merge_group' && 12 || 18 }}",
        )
        self.assertEqual(
            lib_compile_job.get("outputs", {}).get("has_build_cache_delta"),
            "${{ steps.package-build-cache-delta.outputs.has_entries }}",
        )
        lib_compile_steps = lib_compile_job["steps"]
        lib_compile_by_id = {
            s.get("id"): (idx, s) for idx, s in enumerate(lib_compile_steps) if isinstance(s, dict) and s.get("id")
        }
        self.assertIn("lib-compile-debug", lib_compile_by_id)
        _, lib_compile_step = lib_compile_by_id["lib-compile-debug"]
        lib_compile_run = str(lib_compile_step.get("run") or "")
        for task in (
            *(f"{mod}:compileDebugKotlin" for mod in library_modules),
            *(f"{mod}:compileDebugUnitTestKotlin" for mod in library_modules),
        ):
            self.assertIn(task, lib_compile_run)
        self.assertNotIn(":app:compileDebugKotlin", lib_compile_run)
        self.assertIn("-Plinkpoint.maxConcurrentKotlinCompileModules=2", lib_compile_run)
        self.assertIn("-Plinkpoint.skipNativeBuild=true", lib_compile_run)
        self.assertIn("-Plinkpoint.skipFilamentMaterials=true", lib_compile_run)
        self.assertIn("--dependency-verification=strict", lib_compile_run)
        self.assertIn("--build-cache", lib_compile_run)
        self.assertIn("--no-daemon", lib_compile_run)
        lib_prune_steps = [
            s for s in lib_compile_steps
            if isinstance(s, dict) and "tools/ci/prune_gradle_build_cache.py" in str(s.get("run") or "")
        ]
        self.assertEqual(len(lib_prune_steps), 1)
        lib_max_size_match = re.search(r"--max-size-mb\s+(\d+)", str(lib_prune_steps[0].get("run") or ""))
        self.assertIsNotNone(lib_max_size_match)
        assert lib_max_size_match is not None
        self.assertEqual(int(lib_max_size_match.group(1)), 400)
        lib_delta_uploads = [
            s for s in lib_compile_steps
            if isinstance(s, dict) and str(s.get("uses") or "").startswith("actions/upload-artifact@")
        ]
        self.assertEqual(len(lib_delta_uploads), 1)
        self.assertEqual(
            lib_delta_uploads[0]["with"]["name"],
            "lib-debug-build-cache-delta-${{ github.run_attempt }}",
        )

        compile_job = self._jobs["app-compile-debug"]
        self.assertEqual(compile_job.get("needs"), ["detect-changes", "lib-compile-debug"])
        self.assertEqual(compile_job.get("if"), "needs.detect-changes.outputs.app == 'true'")
        self.assertEqual(
            compile_job.get("timeout-minutes"),
            "${{ github.event_name == 'merge_group' && 13 || 18 }}",
        )
        self.assertEqual(
            compile_job.get("outputs", {}).get("has_build_cache_delta"),
            "${{ steps.package-build-cache-delta.outputs.has_entries }}",
        )
        compile_steps = compile_job["steps"]
        compile_by_id = {
            s.get("id"): (idx, s) for idx, s in enumerate(compile_steps) if isinstance(s, dict) and s.get("id")
        }
        self.assertIn("app-compile-debug", compile_by_id)
        _, compile_step = compile_by_id["app-compile-debug"]
        compile_run = str(compile_step.get("run") or "")
        for task in (
            ":app:compileFilamentMaterials",
            ":app:compileDebugKotlin",
            ":app:compileDebugUnitTestKotlin",
            ":app:compileNativeOpenJpegHost",
            ":app:compileNativeVorbisHost",
        ):
            self.assertIn(task, compile_run)
        for removed_task in (
            ":app:compileNativeOpenJpegHostBenchmark",
            ":app:compileNativeVorbisHostBenchmark",
            *(f"{mod}:compileDebugKotlin" for mod in library_modules),
            *(f"{mod}:compileDebugUnitTestKotlin" for mod in library_modules),
        ):
            self.assertNotIn(removed_task, compile_run)
        self.assertIn("restore-config-cache", compile_by_id)
        _, compile_config_step = compile_by_id["restore-config-cache"]
        compile_task_signature = str((compile_config_step.get("with") or {}).get("task-signature") or "")
        for task in (
            ":app:compileFilamentMaterials",
            ":app:compileDebugKotlin",
            ":app:compileDebugUnitTestKotlin",
            ":app:compileNativeOpenJpegHost",
            ":app:compileNativeVorbisHost",
        ):
            self.assertIn(task, compile_task_signature)
        for removed_task in (
            ":app:compileNativeOpenJpegHostBenchmark",
            ":app:compileNativeVorbisHostBenchmark",
        ):
            self.assertNotIn(removed_task, compile_task_signature)
        self.assertNotIn(":app:mergeDexBenchmark", compile_run)
        self.assertIn("-Plinkpoint.maxConcurrentKotlinCompileModules=2", compile_run)
        self.assertIn("-Plinkpoint.skipNativeBuild=true", compile_run)
        self.assertIn("--init-script tools/ci/gradle-cache-retention.init.gradle.kts", compile_run)
        self.assertIn("--dependency-verification=strict", compile_run)
        self.assertIn("--build-cache", compile_run)
        self.assertIn("--no-daemon", compile_run)
        self.assertFalse(
            any(
                isinstance(s, dict) and "-Dorg.gradle.unsafe.isolated-projects=true" in str(s.get("run") or "")
                for s in compile_steps
            ),
            "app-compile-debug must not block Stage 2 with the Project Isolation and Android Spotless step",
        )

        prune_steps = [
            s for s in compile_steps
            if isinstance(s, dict) and "tools/ci/prune_gradle_build_cache.py" in str(s.get("run") or "")
        ]
        self.assertEqual(len(prune_steps), 1)
        prune_run = str(prune_steps[0].get("run") or "")
        max_size_match = re.search(r"--max-size-mb\s+(\d+)", prune_run)
        self.assertIsNotNone(max_size_match, f"Expected --max-size-mb in app-compile-debug prune step: {prune_run!r}")
        assert max_size_match is not None
        self.assertEqual(int(max_size_match.group(1)), 450)

        delta_uploads = [
            s for s in compile_steps
            if isinstance(s, dict) and str(s.get("uses") or "").startswith("actions/upload-artifact@")
        ]
        self.assertEqual(len(delta_uploads), 1)
        self.assertEqual(
            delta_uploads[0].get("if"),
            "github.event_name == 'pull_request' && steps.package-build-cache-delta.outputs.has_entries == 'true'",
        )
        self.assertEqual(
            delta_uploads[0]["with"]["name"],
            "app-debug-build-cache-delta-${{ github.run_attempt }}",
        )
        self.assertEqual(delta_uploads[0]["with"]["retention-days"], 1)

        checks_job = self._jobs["app-checks"]
        self.assertEqual(checks_job.get("needs"), ["detect-changes", "lib-compile-debug", "app-compile-debug"])
        self.assertEqual(
            checks_job.get("if"),
            "needs.detect-changes.outputs.app == 'true'",
        )
        checks_steps = checks_job["steps"]
        checks_by_id = {
            s.get("id"): (idx, s) for idx, s in enumerate(checks_steps) if isinstance(s, dict) and s.get("id")
        }
        self.assertIn("app-checks", checks_by_id)
        checks_idx, checks_step = checks_by_id["app-checks"]
        checks_run = str(checks_step.get("run") or "")
        for task in (
            ":app:testNativeTexcomp",
            ":app:testNativeOcclusion",
            ":app:testNativeJ2k",
            ":app:testNativeVorbis",
            ":app:compileDebugKotlin",
            ":core:compileKotlin",
            ":app:compileDebugAndroidTestKotlin",
            ":app:checkDebugAarMetadata",
        ):
            self.assertIn(task, checks_run)
        for moved_task in (
            ":viewer-contracts:testDebugUnitTest",
            ":world:testDebugUnitTest",
            ":viewer-data:testDebugUnitTest",
            ":media-audio:testDebugUnitTest",
            ":viewer-host:testDebugUnitTest",
            ":viewer-theme:testDebugUnitTest",
            ":viewer-ui-state:testDebugUnitTest",
            ":viewer-ui-components:testDebugUnitTest",
            ":feature-build-studio:testDebugUnitTest",
            ":feature-settings:testDebugUnitTest",
            ":app:mergeDexBenchmark",
        ):
            self.assertNotIn(moved_task, checks_run)
        for flag in (
            "-Plinkpoint.enableSpotless=false",
            "-Plinkpoint.skipNativeBuild=true",
            "-Plinkpoint.maxConcurrentTestModules=2",
            "-Dorg.gradle.unsafe.isolated-projects=true",
            "--dependency-verification=strict",
            "--continue",
        ):
            self.assertIn(flag, checks_run)
        self.assertNotIn("--project-cache-dir", checks_run)
        self.assertNotIn(":app:testDebugUnitTest", checks_run)
        save_config_idx = next(
            idx
            for idx, s in enumerate(checks_steps)
            if isinstance(s, dict) and s.get("name") == "Save Gradle configuration cache (app-checks)"
        )
        self.assertIn("warmup-verification-dependencies", checks_by_id)
        warmup_idx, warmup_step = checks_by_id["warmup-verification-dependencies"]
        self.assertGreater(
            warmup_idx,
            save_config_idx,
            "Dependency warm-up step must run after saving app-checks Gradle configuration cache",
        )
        warmup_if = str(warmup_step.get("if") or "")
        self.assertEqual(
            warmup_if,
            "github.event_name != 'pull_request'",
        )
        self.assertTrue(_excludes_pull_request(warmup_if))
        warmup_run = str(warmup_step.get("run") or "")
        for flag in (
            "--init-script tools/ci/gradle-cache-retention.init.gradle.kts",
            ":app:resolveVerificationDependencies",
            "-Plinkpoint.enableSpotless=false",
            "-Plinkpoint.skipNativeBuild=true",
            "-Dorg.gradle.unsafe.isolated-projects=false",
            "--no-configuration-cache",
            "--dependency-verification=strict",
            "--no-daemon",
        ):
            self.assertIn(flag, warmup_run)
        self.assertIn("prune-gradle-transforms-cache", checks_by_id)
        prune_transforms_idx, prune_transforms_step = checks_by_id["prune-gradle-transforms-cache"]
        self.assertGreater(
            prune_transforms_idx,
            warmup_idx,
            "Transforms cache pruning step must run after warmup-verification-dependencies",
        )
        prune_transforms_if = str(prune_transforms_step.get("if") or "")
        self.assertIn("github.event_name != 'pull_request'", prune_transforms_if)
        self.assertIn("github.ref == 'refs/heads/main'", prune_transforms_if)
        prune_transforms_run = str(prune_transforms_step.get("run") or "")
        for token in (
            "tools/ci/prune_gradle_transforms_cache.py",
            "--max-age-days 3",
            "--max-size-mb 640",
        ):
            self.assertIn(token, prune_transforms_run)
        restore_config_step = next(
            s
            for s in checks_steps
            if isinstance(s, dict) and s.get("uses") == "./.github/actions/setup-gradle-config-cache"
        )
        checks_task_sig = str((restore_config_step.get("with") or {}).get("task-signature") or "")
        self.assertNotIn(
            ":app:resolveVerificationDependencies",
            checks_task_sig,
            "app-checks config-cache task-signature must stay isolated from the non-PR dependency warm-up step",
        )
        for token in (
            ":app:compileDebugKotlin",
            ":core:compileKotlin",
            "-Plinkpoint.skipNativeBuild=true",
            "-Plinkpoint.maxConcurrentTestModules=2",
            "-Dorg.gradle.unsafe.isolated-projects=true",
        ):
            self.assertIn(token, checks_task_sig)
        isolated_steps = [
            (idx, s)
            for idx, s in enumerate(checks_steps)
            if isinstance(s, dict) and "-Dorg.gradle.unsafe.isolated-projects=true" in str(s.get("run") or "")
        ]
        self.assertEqual(
            len(isolated_steps),
            1,
            "Expected Project Isolation to be verified in the single primary app-checks Gradle invocation",
        )
        isolated_idx, isolated_step = isolated_steps[0]
        self.assertEqual(
            isolated_idx,
            checks_idx,
            "Project Isolation must be verified inside the primary app-checks step rather than a second cold JVM",
        )
        self.assertLess(
            isolated_idx,
            save_config_idx,
            "Consolidated app-checks step must run before saving app-checks Gradle configuration cache",
        )
        self.assertNotIn("if", isolated_step)
        self.assertFalse(
            any(
                isinstance(s, dict) and s.get("name") == "Verify Gradle Project Isolation"
                for s in checks_steps
            ),
            "app-checks must not launch a redundant Verify Gradle Project Isolation step",
        )
        for step in checks_steps:
            if not isinstance(step, dict):
                continue
            step_if = str(step.get("if") or "")
            self.assertNotIn(
                "needs.detect-changes.outputs.app == 'true'",
                step_if,
                f"app-checks step {step.get('name')!r} should not repeat job-level app gate",
            )
            self.assertNotIn(
                "filament_matc",
                str(step),
                f"app-checks step {step.get('name')!r} must not reference filament_matc",
            )
        verify_gate_steps = self._jobs["verify-gate"]["steps"]
        verify_gate_env = verify_gate_steps[0].get("env", {}) if verify_gate_steps else {}
        self.assertEqual(
            verify_gate_env.get("RUN_APP_CHECKS"),
            "${{ needs.detect-changes.outputs.app == 'true' }}",
        )
        self.assertNotIn(":app:verifyRoborazziDebug", checks_run)
        self.assertNotIn(":app:lintDebug", checks_run)

        checks_junit_steps = [
            s for s in checks_steps if isinstance(s, dict) and "report_junit.py" in str(s.get("run") or "")
        ]
        self.assertEqual(len(checks_junit_steps), 0)

        lib_unit_job = self._jobs["lib-unit-tests"]
        self.assertEqual(lib_unit_job.get("name"), "Android Library Unit Tests (Shard ${{ matrix.shard_index }}/3)")
        self.assertEqual(lib_unit_job.get("needs"), ["detect-changes", "lib-compile-debug"])
        self.assertEqual(lib_unit_job.get("if"), "needs.detect-changes.outputs.app == 'true'")
        self.assertEqual(lib_unit_job.get("strategy", {}).get("fail-fast"), False)
        self.assertEqual(lib_unit_job.get("strategy", {}).get("matrix", {}).get("shard_index"), [0, 1, 2])
        lib_unit_steps = lib_unit_job["steps"]
        lib_unit_by_id = {
            s.get("id"): (idx, s) for idx, s in enumerate(lib_unit_steps) if isinstance(s, dict) and s.get("id")
        }
        self.assertIn("lib-unit-tests", lib_unit_by_id)
        _, lib_unit_step = lib_unit_by_id["lib-unit-tests"]
        lib_unit_run = str(lib_unit_step.get("run") or "")
        expected_lib_shards = {
            "0": (
                ":world:testDebugUnitTest",
                ":viewer-contracts:testDebugUnitTest",
                ":viewer-theme:testDebugUnitTest",
                ":feature-world-tools:testDebugUnitTest",
            ),
            "1": (
                ":viewer-host:testDebugUnitTest",
                ":viewer-host-ui:testDebugUnitTest",
                ":feature-build-studio:testDebugUnitTest",
                ":feature-settings:testDebugUnitTest",
                ":feature-inventory:testDebugUnitTest",
            ),
            "2": (
                ":viewer-data:testDebugUnitTest",
                ":media-audio:testDebugUnitTest",
                ":viewer-ui-components:testDebugUnitTest",
                ":viewer-ui-state:testDebugUnitTest",
                ":feature-social:testDebugUnitTest",
            ),
        }
        all_assigned_lib_tasks: list[str] = []
        for shard_id, expected_tasks in expected_lib_shards.items():
            case_match = re.search(
                rf"{shard_id}\)\s+TASKS=\((.*?)\)\s+;;",
                lib_unit_run,
                re.DOTALL,
            )
            self.assertIsNotNone(case_match, f"lib-unit-tests missing shard {shard_id} TASKS case")
            assert case_match is not None
            shard_tasks = case_match.group(1).split()
            self.assertEqual(tuple(shard_tasks), expected_tasks)
            all_assigned_lib_tasks.extend(shard_tasks)
        self.assertEqual(len(all_assigned_lib_tasks), 14)
        self.assertEqual(len(set(all_assigned_lib_tasks)), 14)
        for flag in (
            "-Plinkpoint.enableSpotless=false",
            "-Plinkpoint.skipNativeBuild=true",
            "-Plinkpoint.skipFilamentMaterials=true",
            "-Plinkpoint.maxConcurrentTestModules=2",
            "--dependency-verification=strict",
            "--continue",
            "--build-cache",
            "--no-daemon",
        ):
            self.assertIn(flag, lib_unit_run)
        lib_junit_steps = [
            s for s in lib_unit_steps if isinstance(s, dict) and "report_junit.py" in str(s.get("run") or "")
        ]
        self.assertEqual(len(lib_junit_steps), 1)
        self.assertIn("!cancelled()", str(lib_junit_steps[0].get("if") or ""))
        self.assertIn("steps.lib-unit-tests.outcome != 'skipped'", str(lib_junit_steps[0].get("if") or ""))
        lib_results_dirs = _extract_junit_results_dirs(lib_unit_job)
        self.assertEqual(
            len([d for d in lib_results_dirs if d.endswith("/testDebugUnitTest")]),
            14,
            "lib-unit-tests must report testDebugUnitTest JUnit results for all 14 Android library modules",
        )
        self.assertEqual(
            len([d for d in lib_results_dirs if d.endswith("/testDebugJvmUnitTest")]),
            11,
            "lib-unit-tests must report testDebugJvmUnitTest JUnit results for all 11 Robolectric library modules",
        )

        dex_job = self._jobs["app-benchmark-dex-check"]
        self.assertEqual(dex_job.get("needs"), ["detect-changes", "lib-compile-debug", "app-compile-debug"])
        self.assertEqual(dex_job.get("if"), "needs.detect-changes.outputs.app == 'true'")
        dex_steps = dex_job["steps"]
        dex_by_id = {
            s.get("id"): (idx, s) for idx, s in enumerate(dex_steps) if isinstance(s, dict) and s.get("id")
        }
        self.assertIn("app-benchmark-dex-check", dex_by_id)
        _, dex_step = dex_by_id["app-benchmark-dex-check"]
        dex_run = str(dex_step.get("run") or "")
        for token in (
            ":app:mergeDexBenchmark",
            "-Plinkpoint.enableSpotless=false",
            "-Plinkpoint.skipNativeBuild=true",
            "-Plinkpoint.skipFilamentMaterials=true",
            "--dependency-verification=strict",
            "--continue",
            "--build-cache",
            "--no-daemon",
        ):
            self.assertIn(token, dex_run)

        unit_job = self._jobs["app-unit-tests"]
        self.assertEqual(unit_job.get("name"), "Android App Unit Tests (Shard ${{ matrix.shard_index }}/4)")
        self.assertEqual(unit_job.get("needs"), ["detect-changes", "lib-compile-debug", "app-compile-debug"])
        self.assertEqual(unit_job.get("if"), "needs.detect-changes.outputs.app == 'true'")
        self.assertEqual(unit_job.get("timeout-minutes"), 45)
        self.assertEqual(unit_job.get("strategy", {}).get("fail-fast"), False)
        self.assertEqual(unit_job.get("strategy", {}).get("matrix", {}).get("shard_index"), [0, 1, 2, 3])
        unit_steps = unit_job["steps"]
        unit_by_id = {
            s.get("id"): (idx, s) for idx, s in enumerate(unit_steps) if isinstance(s, dict) and s.get("id")
        }
        self.assertIn("app-unit-tests", unit_by_id)
        _, unit_step = unit_by_id["app-unit-tests"]
        self.assertEqual(unit_step.get("env", {}).get("SHARD_INDEX"), "${{ matrix.shard_index }}")
        unit_run = str(unit_step.get("run") or "")
        self.assertIn(":app:testDebugUnitTest", unit_run)
        self.assertIn('"-Plinkpoint.testShardIndex=${SHARD_INDEX}"', unit_run)
        self.assertIn("-Plinkpoint.testShardCount=4", unit_run)
        self.assertIn("-Plinkpoint.unitTestTimeoutMinutes=30", unit_run)
        self.assertIn("-Plinkpoint.excludeRoborazzi=true", unit_run)
        self.assertNotIn("-Plinkpoint.roborazziOnly=true", unit_run)
        self.assertNotIn(":app:verifyRoborazziDebug", unit_run)
        self.assertIn("--dependency-verification=strict", unit_run)
        self.assertIn("--continue", unit_run)
        self.assertNotIn(":app:lintDebug", unit_run)
        _, restore_config_step = unit_by_id["restore-config-cache"]
        restore_task_signature = str(restore_config_step.get("with", {}).get("task-signature") or "")
        self.assertIn("-Plinkpoint.testShardCount=4", restore_task_signature)
        self.assertIn("-Plinkpoint.unitTestTimeoutMinutes=30", restore_task_signature)

        unit_junit_steps = [
            s for s in unit_steps if isinstance(s, dict) and "report_junit.py" in str(s.get("run") or "")
        ]
        self.assertEqual(len(unit_junit_steps), 1)
        self.assertEqual(unit_junit_steps[0].get("id"), "publish-app-junit")
        self.assertIn("!cancelled()", str(unit_junit_steps[0].get("if") or ""))
        self.assertIn("steps.app-unit-tests.outcome != 'skipped'", str(unit_junit_steps[0].get("if") or ""))
        unit_junit_run = str(unit_junit_steps[0].get("run") or "")
        self.assertIn("--results-dir app/build/test-results/testDebugUnitTest", unit_junit_run)
        self.assertIn("--results-dir app/build/test-results/testDebugJvmUnitTest", unit_junit_run)
        self.assertIn("--write-shard-timings", unit_junit_run)
        self.assertIn("--passing-classes-only", unit_junit_run)
        self.assertIn("--provenance-workflow", unit_junit_run)
        self.assertIn("--provenance-run-id", unit_junit_run)
        self.assertIn("--shard-count 4", unit_junit_run)
        self.assertIn("-name '*.xml'", unit_junit_run)
        self.assertIn("has_shard_timings=true", unit_junit_run)
        self.assertNotIn('[ "${STEP_OUTCOME}" = "success" ]', unit_junit_run)

        unit_timing_upload_steps = [
            s
            for s in unit_steps
            if isinstance(s, dict)
            and "app-unit-tests-shard-timings-" in str((s.get("with") or {}).get("name") or "")
        ]
        self.assertEqual(len(unit_timing_upload_steps), 1)
        timing_upload_if = str(unit_timing_upload_steps[0].get("if") or "")
        self.assertIn("!cancelled()", timing_upload_if)
        self.assertIn("refs/heads/main", timing_upload_if)
        self.assertIn("steps.app-unit-tests.outcome != 'skipped'", timing_upload_if)
        self.assertIn("steps.publish-app-junit.outputs.has_shard_timings == 'true'", timing_upload_if)
        self.assertNotIn("steps.app-unit-tests.outcome == 'success'", timing_upload_if)
        self.assertEqual(
            (unit_timing_upload_steps[0].get("with") or {}).get("retention-days"),
            14,
        )

        roborazzi_job = self._jobs["app-roborazzi"]
        self.assertEqual(roborazzi_job.get("needs"), ["detect-changes", "lib-compile-debug", "app-compile-debug"])
        self.assertEqual(roborazzi_job.get("if"), "needs.detect-changes.outputs.app == 'true'")
        self.assertEqual(roborazzi_job.get("timeout-minutes"), 45)
        roborazzi_steps = roborazzi_job["steps"]
        roborazzi_by_id = {
            s.get("id"): (idx, s) for idx, s in enumerate(roborazzi_steps) if isinstance(s, dict) and s.get("id")
        }
        self.assertIn("app-roborazzi", roborazzi_by_id)
        _, roborazzi_step = roborazzi_by_id["app-roborazzi"]
        roborazzi_run = str(roborazzi_step.get("run") or "")
        self.assertIn(":app:verifyRoborazziDebug", roborazzi_run)
        self.assertIn("-Plinkpoint.roborazziOnly=true", roborazzi_run)
        self.assertIn("-Plinkpoint.unitTestTimeoutMinutes=35", roborazzi_run)
        self.assertNotIn("-Plinkpoint.excludeRoborazzi=true", roborazzi_run)
        self.assertIn("--dependency-verification=strict", roborazzi_run)
        self.assertIn("--continue", roborazzi_run)
        self.assertNotIn(":app:lintDebug", roborazzi_run)
        _, roborazzi_restore_config_step = roborazzi_by_id["restore-config-cache"]
        roborazzi_restore_task_signature = str(roborazzi_restore_config_step.get("with", {}).get("task-signature") or "")
        self.assertIn("-Plinkpoint.unitTestTimeoutMinutes=35", roborazzi_restore_task_signature)

        roborazzi_junit_steps = [
            s for s in roborazzi_steps if isinstance(s, dict) and "report_junit.py" in str(s.get("run") or "")
        ]
        self.assertEqual(len(roborazzi_junit_steps), 1)
        self.assertIn("!cancelled()", str(roborazzi_junit_steps[0].get("if") or ""))
        self.assertIn("steps.app-roborazzi.outcome != 'skipped'", str(roborazzi_junit_steps[0].get("if") or ""))

        roborazzi_upload_steps = [
            s for s in roborazzi_steps
            if isinstance(s, dict) and str(s.get("uses") or "").startswith("actions/upload-artifact@")
        ]
        self.assertEqual(len(roborazzi_upload_steps), 1)
        self.assertEqual(roborazzi_upload_steps[0].get("if"), "failure() || cancelled()")
        self.assertEqual(roborazzi_upload_steps[0]["with"]["name"], "app-roborazzi-diffs-${{ github.run_attempt }}")
        self.assertIn("app/build/outputs/roborazzi/**", roborazzi_upload_steps[0]["with"]["path"])
        self.assertIn("app/build/reports/roborazzi/**", roborazzi_upload_steps[0]["with"]["path"])

        lint_job = self._jobs["app-lint-debug"]
        self.assertEqual(lint_job.get("needs"), ["detect-changes", "lib-compile-debug", "app-compile-debug"])
        self.assertEqual(
            lint_job.get("if"),
            "needs.detect-changes.outputs.app == 'true'",
        )

        lint_steps = lint_job["steps"]
        gradle_steps = [s for s in lint_steps if isinstance(s, dict) and "./gradlew" in str(s.get("run") or "")]
        self.assertEqual(len(gradle_steps), 1)
        lint_run = str(gradle_steps[0].get("run") or "")
        self.assertIn(":app:lintDebug", lint_run)
        for lib_task in (
            ":viewer-contracts:lintDebug",
            ":world:lintDebug",
            ":viewer-data:lintDebug",
            ":media-audio:lintDebug",
            ":viewer-host:lintDebug",
            ":viewer-theme:lintDebug",
            ":viewer-ui-state:lintDebug",
        ):
            self.assertNotIn(lib_task, lint_run)
        self.assertIn("--dependency-verification=strict", lint_run)
        self.assertIn("--continue", lint_run)
        self.assertIn("--build-cache", lint_run)
        self.assertIn("--no-daemon", lint_run)
        self.assertIn("--stacktrace", lint_run)

        self.assertIn("lib-lint-debug", self._jobs)
        lib_lint_job = self._jobs["lib-lint-debug"]
        self.assertEqual(lib_lint_job.get("needs"), ["detect-changes", "lib-compile-debug"])
        self.assertEqual(
            lib_lint_job.get("if"),
            "needs.detect-changes.outputs.app == 'true'",
        )
        lib_lint_steps = lib_lint_job["steps"]
        lib_gradle_steps = [s for s in lib_lint_steps if isinstance(s, dict) and "./gradlew" in str(s.get("run") or "")]
        self.assertEqual(len(lib_gradle_steps), 1)
        lib_lint_run = str(lib_gradle_steps[0].get("run") or "")
        for task in (
            ":viewer-contracts:lintDebug",
            ":world:lintDebug",
            ":viewer-data:lintDebug",
            ":media-audio:lintDebug",
            ":viewer-host:lintDebug",
            ":viewer-theme:lintDebug",
            ":viewer-ui-state:lintDebug",
        ):
            self.assertIn(task, lib_lint_run)
        self.assertNotIn(":app:lintDebug", lib_lint_run)
        self.assertIn("-Plinkpoint.maxConcurrentLibraryLintModules=2", lib_lint_run)
        self.assertIn("--dependency-verification=strict", lib_lint_run)
        self.assertIn("--continue", lib_lint_run)
        self.assertIn("--build-cache", lib_lint_run)
        self.assertIn("--no-daemon", lib_lint_run)
        self.assertIn("--stacktrace", lib_lint_run)

        compile_release_job = self._jobs["app-compile-release"]
        self.assertEqual(compile_release_job.get("needs"), ["detect-changes"])
        self.assertEqual(
            compile_release_job.get("if"),
            "github.event_name != 'pull_request' && needs.detect-changes.outputs.app == 'true'",
        )
        compile_release_steps = compile_release_job["steps"]
        compile_release_uses = [str(s.get("uses") or "") for s in compile_release_steps if isinstance(s, dict)]
        self.assertNotIn("./.github/actions/setup-filament-matc", compile_release_uses)
        self.assertNotIn("./.github/actions/setup-ccache", compile_release_uses)
        compile_release_by_id = {
            s.get("id"): (idx, s)
            for idx, s in enumerate(compile_release_steps)
            if isinstance(s, dict) and s.get("id")
        }
        self.assertIn("app-compile-release", compile_release_by_id)
        _, compile_release_step = compile_release_by_id["app-compile-release"]
        compile_release_run = str(compile_release_step.get("run") or "")
        for module in library_modules:
            self.assertIn(f"{module}:compileReleaseKotlin", compile_release_run)
        self.assertIn(":app:compileReleaseKotlin", compile_release_run)
        self.assertIn("-Plinkpoint.enableSpotless=false", compile_release_run)
        self.assertIn("-Plinkpoint.skipNativeBuild=true", compile_release_run)
        self.assertIn("-Plinkpoint.skipFilamentMaterials=true", compile_release_run)
        self.assertIn("-Plinkpoint.maxConcurrentKotlinCompileModules=2", compile_release_run)
        self.assertIn("--dependency-verification=strict", compile_release_run)
        self.assertIn("--build-cache", compile_release_run)
        self.assertIn("--no-daemon", compile_release_run)
        self.assertIn("--stacktrace", compile_release_run)

        lint_release_job = self._jobs["app-lint-release"]
        self.assertEqual(
            lint_release_job.get("needs"),
            [
                "detect-changes",
                "app-compile-release",
            ],
        )
        self.assertEqual(
            lint_release_job.get("if"),
            (
                "${{ !cancelled() && needs.detect-changes.result == 'success' && "
                "needs.app-compile-release.result == 'success' && "
                "github.event_name != 'pull_request' && needs.detect-changes.outputs.app == 'true' }}"
            ),
        )
        lint_release_gradle_steps = [
            s
            for s in lint_release_job["steps"]
            if isinstance(s, dict) and "./gradlew" in str(s.get("run") or "")
        ]
        self.assertEqual(len(lint_release_gradle_steps), 1)
        lint_release_run = str(lint_release_gradle_steps[0].get("run") or "")
        self.assertIn(":app:lintRelease", lint_release_run)
        for lib_task in (
            ":viewer-contracts:lintRelease",
            ":world:lintRelease",
            ":viewer-data:lintRelease",
            ":media-audio:lintRelease",
            ":viewer-host:lintRelease",
            ":viewer-theme:lintRelease",
            ":viewer-ui-state:lintRelease",
        ):
            self.assertNotIn(lib_task, lint_release_run)
        self.assertIn("--dependency-verification=strict", lint_release_run)
        self.assertIn("--continue", lint_release_run)
        self.assertIn("--build-cache", lint_release_run)
        self.assertIn("--no-daemon", lint_release_run)
        self.assertIn("--stacktrace", lint_release_run)

        self.assertIn("lib-lint-release", self._jobs)
        lib_lint_release_job = self._jobs["lib-lint-release"]
        self.assertEqual(lib_lint_release_job.get("needs"), lint_release_job.get("needs"))
        self.assertEqual(lib_lint_release_job.get("if"), lint_release_job.get("if"))
        lib_lint_release_gradle_steps = [
            s
            for s in lib_lint_release_job["steps"]
            if isinstance(s, dict) and "./gradlew" in str(s.get("run") or "")
        ]
        self.assertEqual(len(lib_lint_release_gradle_steps), 1)
        lib_lint_release_run = str(lib_lint_release_gradle_steps[0].get("run") or "")
        for task in (
            ":viewer-contracts:lintRelease",
            ":world:lintRelease",
            ":viewer-data:lintRelease",
            ":media-audio:lintRelease",
            ":viewer-host:lintRelease",
            ":viewer-theme:lintRelease",
            ":viewer-ui-state:lintRelease",
        ):
            self.assertIn(task, lib_lint_release_run)
        self.assertNotIn(":app:lintRelease", lib_lint_release_run)
        self.assertIn("-Plinkpoint.maxConcurrentLibraryLintModules=2", lib_lint_release_run)
        self.assertIn("--dependency-verification=strict", lib_lint_release_run)
        self.assertIn("--continue", lib_lint_release_run)
        self.assertIn("--build-cache", lib_lint_release_run)
        self.assertIn("--no-daemon", lib_lint_release_run)
        self.assertIn("--stacktrace", lib_lint_release_run)

        fast_wave_jobs = [
            "ci-helper-tests",
            "core-and-mockgrid",
            "android-spotless",
            "lib-compile-debug",
            "app-compile-debug",
            "app-checks",
            "lib-unit-tests",
            "app-benchmark-dex-check",
            "app-unit-tests",
            "app-roborazzi",
            "app-lint-debug",
            "lib-lint-debug",
        ]
        app_build_job = self._jobs["app-build"]
        self.assertEqual(
            app_build_job.get("needs"),
            [
                "detect-changes",
            ],
        )
        self.assertEqual(
            app_build_job.get("if"),
            (
                "${{ !cancelled() && needs.detect-changes.result == 'success' && "
                "inputs.assemble_apks && needs.detect-changes.outputs.app_build == 'true' }}"
            ),
        )

        for job_id in ("app-instrumentation", "import-build-compile"):
            with self.subTest(fail_fast_gated_late_wave_job=job_id):
                job = self._jobs[job_id]
                self.assertEqual(
                    job.get("needs"),
                    ["detect-changes", *fast_wave_jobs],
                )
                job_if = str(job.get("if") or "")
                for fast_job_id in fast_wave_jobs:
                    self.assertIn(
                        f"(needs.{fast_job_id}.result == 'success' || needs.{fast_job_id}.result == 'skipped')",
                        job_if,
                    )

        for downstream_id, expected_deltas in (
            ("app-compile-debug", [("lib-compile-debug", "lib-debug-build-cache-delta-${{ github.run_attempt }}")]),
            ("lib-unit-tests", [("lib-compile-debug", "lib-debug-build-cache-delta-${{ github.run_attempt }}")]),
            ("lib-lint-debug", [("lib-compile-debug", "lib-debug-build-cache-delta-${{ github.run_attempt }}")]),
            (
                "app-checks",
                [
                    ("lib-compile-debug", "lib-debug-build-cache-delta-${{ github.run_attempt }}"),
                    ("app-compile-debug", "app-debug-build-cache-delta-${{ github.run_attempt }}"),
                ],
            ),
            (
                "app-benchmark-dex-check",
                [
                    ("lib-compile-debug", "lib-debug-build-cache-delta-${{ github.run_attempt }}"),
                    ("app-compile-debug", "app-debug-build-cache-delta-${{ github.run_attempt }}"),
                ],
            ),
            (
                "app-unit-tests",
                [
                    ("lib-compile-debug", "lib-debug-build-cache-delta-${{ github.run_attempt }}"),
                    ("app-compile-debug", "app-debug-build-cache-delta-${{ github.run_attempt }}"),
                ],
            ),
            (
                "app-roborazzi",
                [
                    ("lib-compile-debug", "lib-debug-build-cache-delta-${{ github.run_attempt }}"),
                    ("app-compile-debug", "app-debug-build-cache-delta-${{ github.run_attempt }}"),
                ],
            ),
            (
                "app-lint-debug",
                [
                    ("lib-compile-debug", "lib-debug-build-cache-delta-${{ github.run_attempt }}"),
                    ("app-compile-debug", "app-debug-build-cache-delta-${{ github.run_attempt }}"),
                ],
            ),
            (
                "app-instrumentation",
                [
                    ("lib-compile-debug", "lib-debug-build-cache-delta-${{ github.run_attempt }}"),
                    ("app-compile-debug", "app-debug-build-cache-delta-${{ github.run_attempt }}"),
                ],
            ),
            (
                "app-macrobenchmark",
                [
                    ("lib-compile-debug", "lib-debug-build-cache-delta-${{ github.run_attempt }}"),
                    ("app-compile-debug", "app-debug-build-cache-delta-${{ github.run_attempt }}"),
                ],
            ),
            (
                "import-build-compile",
                [
                    ("lib-compile-debug", "lib-debug-build-cache-delta-${{ github.run_attempt }}"),
                    ("app-compile-debug", "app-debug-build-cache-delta-${{ github.run_attempt }}"),
                ],
            ),
            (
                "benchmarks",
                [
                    ("lib-compile-debug", "lib-debug-build-cache-delta-${{ github.run_attempt }}"),
                    ("app-compile-debug", "app-debug-build-cache-delta-${{ github.run_attempt }}"),
                ],
            ),
        ):
            with self.subTest(pr_delta_download_job=downstream_id):
                downstream_job = self._jobs[downstream_id]
                for upstream_job, _ in expected_deltas:
                    self.assertIn(
                        upstream_job,
                        downstream_job.get("needs") or [],
                        f"{downstream_id}: must include {upstream_job} in needs so has_build_cache_delta resolves",
                    )
                downstream_steps = downstream_job["steps"]
                downloads = [
                    (idx, s)
                    for idx, s in enumerate(downstream_steps)
                    if isinstance(s, dict) and str(s.get("uses") or "").startswith("actions/download-artifact@")
                ]
                self.assertEqual(
                    len(downloads),
                    len(expected_deltas),
                    f"{downstream_id}: expected {len(expected_deltas)} PR build-cache delta download step(s)",
                )
                merges = [
                    (idx, s)
                    for idx, s in enumerate(downstream_steps)
                    if isinstance(s, dict)
                    and s.get("id") != "package-build-cache-delta"
                    and "build-cache-delta" in str(s.get("run") or "")
                    and "${HOME}/.gradle/caches/build-cache-1" in str(s.get("run") or "")
                ]
                self.assertEqual(
                    len(merges),
                    len(expected_deltas),
                    f"{downstream_id}: expected {len(expected_deltas)} PR build-cache delta merge step(s)",
                )
                gradle_idx = next(
                    idx
                    for idx, s in enumerate(downstream_steps)
                    if isinstance(s, dict) and "./gradlew" in str(s.get("run") or "")
                )
                for (dl_idx, dl_step), (merge_idx, merge_step), (upstream_job, artifact_name) in zip(
                    downloads, merges, expected_deltas
                ):
                    self.assertEqual(dl_step["with"]["name"], artifact_name)
                    self.assertIn("github.event_name == 'pull_request'", str(dl_step.get("if") or ""))
                    self.assertIn(
                        f"needs.{upstream_job}.outputs.has_build_cache_delta == 'true'",
                        str(dl_step.get("if") or ""),
                    )
                    self.assertIn("github.event_name == 'pull_request'", str(merge_step.get("if") or ""))
                    self.assertIn(
                        f"needs.{upstream_job}.outputs.has_build_cache_delta == 'true'",
                        str(merge_step.get("if") or ""),
                    )
                    self.assertLess(dl_idx, merge_idx, f"{downstream_id}: PR delta download must precede merge")
                    self.assertLess(merge_idx, gradle_idx, f"{downstream_id}: PR delta merge must precede ./gradlew")

        upload_steps = [
            s for s in lint_steps
            if isinstance(s, dict) and str(s.get("uses") or "").startswith("actions/upload-artifact@")
        ]
        self.assertEqual(len(upload_steps), 1)
        self.assertEqual(upload_steps[0].get("if"), "failure() || cancelled()")
        self.assertEqual(upload_steps[0]["with"]["name"], "app-lint-debug-reports-${{ github.run_attempt }}")
        self.assertIn("app/build/reports/lint-results-*.*", upload_steps[0]["with"]["path"])

        lib_upload_steps = [
            s for s in lib_lint_steps
            if isinstance(s, dict) and str(s.get("uses") or "").startswith("actions/upload-artifact@")
        ]
        self.assertEqual(len(lib_upload_steps), 1)
        self.assertEqual(lib_upload_steps[0].get("if"), "failure() || cancelled()")
        self.assertEqual(lib_upload_steps[0]["with"]["name"], "lib-lint-debug-reports-${{ github.run_attempt }}")
        for expected_path in (
            "viewer-contracts/build/reports/lint-results-*.*",
            "world/build/reports/lint-results-*.*",
            "viewer-data/build/reports/lint-results-*.*",
            "media-audio/build/reports/lint-results-*.*",
            "viewer-host/build/reports/lint-results-*.*",
            "viewer-theme/build/reports/lint-results-*.*",
            "viewer-ui-state/build/reports/lint-results-*.*",
        ):
            self.assertIn(expected_path, lib_upload_steps[0]["with"]["path"])

        workflows_dir = REPO_ROOT / ".github" / "workflows"
        all_workflows = {
            wf_path.name: _load_workflow(wf_path)
            for wf_path in sorted(workflows_dir.glob("*.yml"))
        }
        slim_sdk_jobs = [
            (wf_name, job_id)
            for wf_name, wf in sorted(all_workflows.items())
            for job_id, job in sorted((wf.get("jobs") or {}).items())
            if isinstance(job, dict)
            and any(
                isinstance(s, dict)
                and s.get("uses") == "./.github/actions/setup-android-sdk"
                and (s.get("with") or {}).get("include-ndk") is False
                for s in (job.get("steps") or [])
            )
        ]
        for expected_job in (
            ("reusable-verify.yml", "app-compile-debug"),
            ("reusable-verify.yml", "app-compile-release"),
            ("reusable-verify.yml", "app-checks"),
            ("reusable-verify.yml", "lib-unit-tests"),
            ("reusable-verify.yml", "app-benchmark-dex-check"),
            ("reusable-verify.yml", "app-unit-tests"),
            ("reusable-verify.yml", "app-roborazzi"),
            ("reusable-verify.yml", "app-lint-debug"),
            ("reusable-verify.yml", "lib-lint-debug"),
            ("reusable-verify.yml", "app-lint-release"),
            ("reusable-verify.yml", "lib-lint-release"),
            ("warm-lint-caches.yml", "warm-app-debug"),
            ("warm-lint-caches.yml", "warm-lib-debug"),
            ("warm-lint-caches.yml", "warm-app-lint-debug"),
            ("warm-lint-caches.yml", "warm-lib-lint-debug"),
            ("reusable-verify.yml", "wear-test-and-lint"),
            ("reusable-verify.yml", "benchmarks"),
            ("benchmark-baseline-refresh.yml", "refresh-baseline"),
            ("publish.yml", "build-wear"),
            ("dependency-submission.yml", "submit-gradle-dependencies"),
            ("refresh-verification-metadata.yml", "compute-refresh"),
        ):
            self.assertIn(expected_job, slim_sdk_jobs)
        self.assertEqual(
            _find_slim_sdk_skip_native_build_violations(all_workflows),
            [],
            "Every include-ndk: false job across .github/workflows/*.yml must pass "
            "-Plinkpoint.skipNativeBuild=true on every ./gradlew invocation",
        )

        native_ndk_jobs = [
            ("reusable-verify.yml", job_id, self._jobs[job_id])
            for job_id in ("app-build", "app-instrumentation", "app-macrobenchmark", "import-build-compile")
        ] + [
            ("publish.yml", "build", all_workflows["publish.yml"]["jobs"]["build"]),
        ]
        for wf_name, job_id, job in native_ndk_jobs:
            with self.subTest(native_ndk_job=f"{wf_name}:{job_id}"):
                job_steps = job["steps"]
                sdk_steps = [
                    s for s in job_steps
                    if isinstance(s, dict) and s.get("uses") == "./.github/actions/setup-android-sdk"
                ]
                self.assertEqual(len(sdk_steps), 1, f"{wf_name}:{job_id}: expected 1 setup-android-sdk step")
                self.assertIsNot(
                    sdk_steps[0].get("with", {}).get("include-ndk"),
                    False,
                    f"{wf_name}:{job_id}: must keep default NDK setup (include-ndk not false)",
                )
                job_gradle_steps = [
                    s for s in job_steps
                    if isinstance(s, dict) and "./gradlew" in str(s.get("run") or "")
                ]
                self.assertGreaterEqual(len(job_gradle_steps), 1, f"{wf_name}:{job_id}: expected ./gradlew step")
                for step in job_gradle_steps:
                    self.assertNotIn(
                        "-Plinkpoint.skipNativeBuild=true",
                        str(step.get("run") or ""),
                        f"{wf_name}:{job_id}: native job must not pass -Plinkpoint.skipNativeBuild=true",
                    )

    def test_slim_sdk_skip_native_build_scanner_detects_missing_flag(self) -> None:
        synthetic = {
            "new-workflow.yml": {
                "jobs": {
                    "missing-flag": {
                        "steps": [
                            {
                                "uses": "./.github/actions/setup-android-sdk",
                                "with": {"include-ndk": False},
                            },
                            {
                                "name": "Run Gradle",
                                "run": "./gradlew :wear:testDebugUnitTest --no-daemon\n",
                            },
                        ]
                    },
                    "partial-multi-invocation": {
                        "steps": [
                            {
                                "uses": "./.github/actions/setup-android-sdk",
                                "with": {"include-ndk": False},
                            },
                            {
                                "name": "Two Gradle calls",
                                "run": (
                                    "trap './gradlew --stop || true' EXIT\n"
                                    "./gradlew :wear:testDebugUnitTest \\\n"
                                    "  -Plinkpoint.skipNativeBuild=true\n"
                                    "./gradlew :wear:assembleRelease \\\n"
                                    "  --no-daemon\n"
                                    "./gradlew --stop || true\n"
                                ),
                            },
                        ]
                    },
                    "compliant-job": {
                        "steps": [
                            {
                                "uses": "./.github/actions/setup-android-sdk",
                                "with": {"include-ndk": False},
                            },
                            {
                                "name": "Compliant Gradle calls",
                                "run": (
                                    "trap './gradlew --stop || true' EXIT\n"
                                    "./gradlew :wear:testDebugUnitTest \\\n"
                                    "  -Plinkpoint.skipNativeBuild=true\n"
                                    "./gradlew --stop || true\n"
                                ),
                            },
                        ]
                    },
                    "compliant-array-job": {
                        "steps": [
                            {
                                "uses": "./.github/actions/setup-android-sdk",
                                "with": {"include-ndk": False},
                            },
                            {
                                "name": "Compliant array Gradle call",
                                "run": (
                                    "gradle_args=(\n"
                                    "  :app:benchmarkTest\n"
                                    "  -Plinkpoint.skipNativeBuild=true\n"
                                    ")\n"
                                    './gradlew "${gradle_args[@]}"\n'
                                ),
                            },
                        ]
                    },
                    "missing-flag-array-job": {
                        "steps": [
                            {
                                "uses": "./.github/actions/setup-android-sdk",
                                "with": {"include-ndk": False},
                            },
                            {
                                "name": "Array Gradle call without flag",
                                "run": (
                                    "gradle_args=(\n"
                                    "  :app:benchmarkTest\n"
                                    "  --no-daemon\n"
                                    ")\n"
                                    './gradlew "${gradle_args[@]}"\n'
                                ),
                            },
                        ]
                    },
                    "compliant-jvm-only-and-android-job": {
                        "steps": [
                            {
                                "uses": "./.github/actions/setup-android-sdk",
                                "with": {"include-ndk": False},
                            },
                            {
                                "name": "JVM-only and Android Gradle calls",
                                "run": (
                                    "./gradlew :core:compileTestKotlin -Plinkpoint.jvmOnly=true\n"
                                    "./gradlew :app:compileDebugUnitTestKotlin -Plinkpoint.skipNativeBuild=true\n"
                                ),
                            },
                        ]
                    },
                }
            }
        }
        violations = _find_slim_sdk_skip_native_build_violations(synthetic)
        self.assertEqual(len(violations), 3, msg=f"Expected 3 violations, got: {violations}")
        self.assertTrue(any("missing-flag" in v for v in violations), violations)
        self.assertTrue(any("partial-multi-invocation" in v for v in violations), violations)
        self.assertTrue(any("missing-flag-array-job" in v for v in violations), violations)
        self.assertFalse(any("compliant-job" in v for v in violations), violations)
        self.assertFalse(any("compliant-array-job" in v for v in violations), violations)
        self.assertFalse(any("compliant-jvm-only-and-android-job" in v for v in violations), violations)

    def test_non_shader_jobs_skip_filament_materials_and_matc_setup(self) -> None:
        all_workflows = {
            wf_path.name: _load_workflow(wf_path)
            for wf_path in sorted((REPO_ROOT / ".github" / "workflows").glob("*.yml"))
        }

        def arrays_with_flag(run_script: str, flag: str) -> set[str]:
            arrays: set[str] = set()
            for var_name, op, body in _BASH_ARRAY_ASSIGN_RE.findall(run_script):
                if op == "=":
                    arrays.discard(var_name)
                if flag in body:
                    arrays.add(var_name)
            return arrays

        skip_materials_jobs = (
            ("reusable-verify.yml", "app-compile-release", True),
            ("reusable-verify.yml", "app-checks", True),
            ("reusable-verify.yml", "lib-unit-tests", True),
            ("reusable-verify.yml", "app-benchmark-dex-check", True),
            ("reusable-verify.yml", "app-lint-debug", True),
            ("reusable-verify.yml", "app-lint-release", True),
            ("reusable-verify.yml", "app-roborazzi", True),
            ("reusable-verify.yml", "benchmarks", True),
            ("roborazzi-record.yml", "record", True),
            ("benchmark-baseline-refresh.yml", "refresh-baseline", True),
            ("benchmark-record.yml", "record-benchmark", False),
        )
        for wf_name, job_id, has_config_cache in skip_materials_jobs:
            with self.subTest(skip_materials_job=f"{wf_name}:{job_id}"):
                job = all_workflows[wf_name]["jobs"][job_id]
                steps = job["steps"]
                uses_list = [str(s.get("uses") or "") for s in steps if isinstance(s, dict)]
                self.assertNotIn(
                    "./.github/actions/setup-filament-matc",
                    uses_list,
                    f"{wf_name}:{job_id} must not invoke setup-filament-matc",
                )
                if has_config_cache:
                    config_steps = [
                        s
                        for s in steps
                        if isinstance(s, dict)
                        and s.get("uses") == "./.github/actions/setup-gradle-config-cache"
                    ]
                    self.assertEqual(len(config_steps), 1)
                    task_sig = str((config_steps[0].get("with") or {}).get("task-signature") or "")
                    self.assertIn(
                        "-Plinkpoint.skipFilamentMaterials=true",
                        task_sig,
                        f"{wf_name}:{job_id} config cache task-signature must include -Plinkpoint.skipFilamentMaterials=true",
                    )

                gradlew_lines_checked = 0
                for step in steps:
                    if not isinstance(step, dict):
                        continue
                    run_script = str(step.get("run") or "")
                    if "./gradlew" not in run_script:
                        continue
                    flagged_arrays = arrays_with_flag(run_script, "-Plinkpoint.skipFilamentMaterials=true")
                    for line in _extract_gradlew_build_lines(run_script):
                        gradlew_lines_checked += 1
                        has_flag = "-Plinkpoint.skipFilamentMaterials=true" in line or any(
                            var_name in flagged_arrays
                            for var_name in _BASH_ARRAY_EXPANSION_RE.findall(line)
                        )
                        self.assertTrue(
                            has_flag,
                            f"{wf_name}:{job_id}: ./gradlew invocation must pass "
                            f"-Plinkpoint.skipFilamentMaterials=true: {line}",
                        )
                self.assertGreaterEqual(gradlew_lines_checked, 1)

        # app-unit-tests drops setup-filament-matc (relying on warmed app-compile-debug build cache + PR delta)
        # while keeping material staging enabled for the 4 shader contract unit tests.
        unit_job = self._jobs["app-unit-tests"]
        unit_steps = unit_job["steps"]
        unit_uses = [str(s.get("uses") or "") for s in unit_steps if isinstance(s, dict)]
        self.assertNotIn(
            "./.github/actions/setup-filament-matc",
            unit_uses,
            "app-unit-tests must not invoke setup-filament-matc",
        )
        for step in unit_steps:
            if not isinstance(step, dict):
                continue
            self.assertNotIn(
                "-Plinkpoint.skipFilamentMaterials=true",
                str(step.get("run") or ""),
                "app-unit-tests must keep Filament material staging enabled for shader contract tests",
            )
            task_sig = str((step.get("with") or {}).get("task-signature") or "")
            self.assertNotIn(
                "-Plinkpoint.skipFilamentMaterials=true",
                task_sig,
                "app-unit-tests task-signature must not skip Filament materials",
            )

        # app-compile-debug keeps setup-filament-matc unconditional so Stage 1 warms the
        # Gradle build cache, while downstream jobs that restore app-debug/app-build caches
        # gate setup-filament-matc on needs.detect-changes.outputs.filament_matc == 'true'.
        compile_matc_steps = [
            s
            for s in self._jobs["app-compile-debug"]["steps"]
            if isinstance(s, dict) and s.get("uses") == "./.github/actions/setup-filament-matc"
        ]
        self.assertEqual(len(compile_matc_steps), 1)
        self.assertNotIn(
            "if",
            compile_matc_steps[0],
            "app-compile-debug must keep setup-filament-matc unconditional",
        )
        for gated_job_id in (
            "app-build",
            "app-instrumentation",
            "app-macrobenchmark",
            "import-build-compile",
        ):
            with self.subTest(gated_matc_job=gated_job_id):
                gated_steps = [
                    s
                    for s in self._jobs[gated_job_id]["steps"]
                    if isinstance(s, dict) and s.get("uses") == "./.github/actions/setup-filament-matc"
                ]
                self.assertEqual(
                    len(gated_steps),
                    1,
                    f"{gated_job_id} must have 1 setup-filament-matc step",
                )
                self.assertEqual(
                    gated_steps[0].get("if"),
                    "needs.detect-changes.outputs.filament_matc == 'true'",
                    f"{gated_job_id} must gate setup-filament-matc on needs.detect-changes.outputs.filament_matc == 'true'",
                )

        # refresh-verification-metadata.yml compute-refresh uses slim SDK (include-ndk: false),
        # skips unused matc/ccache setup, and passes skipNativeBuild/skipFilamentMaterials on
        # its Android Gradle commands.
        refresh_steps = all_workflows["refresh-verification-metadata.yml"]["jobs"]["compute-refresh"]["steps"]
        refresh_sdk_steps = [
            s
            for s in refresh_steps
            if isinstance(s, dict) and s.get("uses") == "./.github/actions/setup-android-sdk"
        ]
        self.assertEqual(
            len(refresh_sdk_steps),
            1,
            "refresh-verification-metadata.yml:compute-refresh must have 1 setup-android-sdk step",
        )
        self.assertIs(
            (refresh_sdk_steps[0].get("with") or {}).get("include-ndk"),
            False,
            "refresh-verification-metadata.yml:compute-refresh must set include-ndk: false on setup-android-sdk",
        )
        refresh_uses = [str(s.get("uses") or "") for s in refresh_steps if isinstance(s, dict)]
        self.assertNotIn(
            "./.github/actions/setup-filament-matc",
            refresh_uses,
            "refresh-verification-metadata.yml:compute-refresh must not invoke setup-filament-matc",
        )
        self.assertNotIn(
            "./.github/actions/setup-ccache",
            refresh_uses,
            "refresh-verification-metadata.yml:compute-refresh must not invoke setup-ccache",
        )
        refresh_android_gradlew_lines = 0
        for step in refresh_steps:
            if not isinstance(step, dict):
                continue
            run_script = str(step.get("run") or "")
            if "./gradlew" not in run_script:
                continue
            for line in _extract_gradlew_build_lines(run_script):
                if "-Plinkpoint.jvmOnly=true" in line:
                    continue
                refresh_android_gradlew_lines += 1
                self.assertIn(
                    "-Plinkpoint.skipNativeBuild=true",
                    line,
                    f"refresh-verification-metadata.yml Android ./gradlew invocation must pass -Plinkpoint.skipNativeBuild=true: {line}",
                )
                self.assertIn(
                    "-Plinkpoint.skipFilamentMaterials=true",
                    line,
                    f"refresh-verification-metadata.yml Android ./gradlew invocation must pass -Plinkpoint.skipFilamentMaterials=true: {line}",
                )
        self.assertGreaterEqual(refresh_android_gradlew_lines, 2)

        # Packaging, compile, and device-test jobs must never skip Filament materials.
        protected_material_jobs = [
            ("reusable-verify.yml", job_id, self._jobs[job_id])
            for job_id in (
                "app-compile-debug",
                "app-build",
                "app-instrumentation",
                "app-macrobenchmark",
                "import-build-compile",
            )
        ] + [
            ("publish.yml", "build", all_workflows["publish.yml"]["jobs"]["build"]),
        ]
        for wf_name, job_id, job in protected_material_jobs:
            with self.subTest(protected_material_job=f"{wf_name}:{job_id}"):
                for step in job["steps"]:
                    if not isinstance(step, dict):
                        continue
                    self.assertNotIn(
                        "-Plinkpoint.skipFilamentMaterials=true",
                        str(step.get("run") or ""),
                        f"{wf_name}:{job_id}: protected job must not pass -Plinkpoint.skipFilamentMaterials=true",
                    )
                    self.assertNotIn(
                        "-Plinkpoint.skipFilamentMaterials=true",
                        str((step.get("with") or {}).get("task-signature") or ""),
                        f"{wf_name}:{job_id}: protected job task-signature must not skip Filament materials",
                    )


    def test_instrumentation_override_is_manual_publish_only_and_default_off(self) -> None:
        publish = _load_workflow(PUBLISH_YML)
        # Ruby YAML 1.1 parses the bare key `on` as boolean true.
        triggers = publish.get("on") or publish.get("true") or publish.get(True)
        dispatch = triggers["workflow_dispatch"]
        override = dispatch["inputs"]["override_instrumentation_failure"]
        self.assertEqual(override["type"], "boolean")
        self.assertIs(override["default"], False)
        self.assertIs(override["required"], False)
        self.assertIn("instrumentation", override["description"].lower())
        self.assertIn("macrobenchmark", override["description"].lower())

        verify_full = publish["jobs"]["verify-full"]
        self.assertEqual(verify_full["uses"], "./.github/workflows/reusable-verify.yml")
        self.assertEqual(verify_full["needs"], ["check-changes"])
        self.assertEqual(
            verify_full["if"],
            "github.event_name == 'workflow_dispatch' && "
            "needs.check-changes.outputs.should_publish == 'true' && "
            "needs.check-changes.outputs.verification_mode == 'reusable-verify'",
        )
        verify_with = verify_full["with"]
        commit_gate = publish["jobs"]["verify"]
        self.assertEqual(commit_gate["needs"], ["check-changes", "verify-full"])
        self.assertNotIn("uses", commit_gate)
        self.assertNotIn("with", commit_gate)
        gate_step = next(s for s in commit_gate["steps"] if s.get("id") == "gate")
        self.assertEqual(
            gate_step["env"]["VERIFY_FULL_RESULT"], "${{ needs.verify-full.result }}"
        )
        self.assertEqual(
            commit_gate["outputs"]["instrumentation_outcome"],
            "${{ needs.verify-full.outputs.instrumentation_outcome }}",
        )
        self.assertEqual(
            commit_gate["outputs"]["macrobenchmark_outcome"],
            "${{ needs.verify-full.outputs.macrobenchmark_outcome }}",
        )
        self.assertEqual(
            verify_with["instrumentation_non_blocking"],
            "${{ github.event_name == 'workflow_dispatch' && "
            "inputs.override_instrumentation_failure }}",
        )

        reusable = _load_workflow(REUSABLE_VERIFY_YML)
        reusable_triggers = reusable.get("on") or reusable.get("true") or reusable.get(True)
        reusable_input = reusable_triggers["workflow_call"]["inputs"][
            "instrumentation_non_blocking"
        ]
        self.assertEqual(reusable_input["type"], "boolean")
        self.assertIs(reusable_input["default"], False)
        self.assertIn("instrumentation", reusable_input["description"].lower())
        self.assertIn("macrobenchmark", reusable_input["description"].lower())

        reusable_outputs = reusable_triggers["workflow_call"].get("outputs", {})
        self.assertEqual(
            reusable_outputs.get("instrumentation_outcome", {}).get("value"),
            "${{ jobs.app-instrumentation.outputs.instrumentation_outcome }}",
        )
        self.assertEqual(
            reusable_outputs.get("macrobenchmark_outcome", {}).get("value"),
            "${{ jobs.app-macrobenchmark.outputs.macrobenchmark_outcome }}",
        )

        instrumentation_job = self._jobs["app-instrumentation"]
        self.assertEqual(
            instrumentation_job.get("outputs", {}).get("instrumentation_outcome"),
            "${{ (steps.app-instrumentation-tests.outcome == 'failure' || "
            "steps.pss-soak-report.outcome == 'failure' || "
            "steps.thermal-stability-report.outcome == 'failure') && "
            "'failure' || steps.app-instrumentation-tests.outcome }}",
        )

        macrobenchmark_job = self._jobs["app-macrobenchmark"]
        self.assertEqual(
            macrobenchmark_job.get("outputs", {}).get("macrobenchmark_outcome"),
            "${{ (steps.app-macrobenchmark-tests.outcome == 'failure' || "
            "steps.macrobenchmark-report.outcome == 'failure') && "
            "'failure' || steps.app-macrobenchmark-tests.outcome }}",
        )

        steps = instrumentation_job["steps"]
        by_id = {s.get("id"): s for s in steps if isinstance(s, dict) and s.get("id")}
        for step_id in (
            "app-instrumentation-tests",
            "pss-soak-report",
            "thermal-stability-report",
        ):
            self.assertIn(step_id, by_id)
            self.assertEqual(
                by_id[step_id].get("continue-on-error"),
                "${{ inputs.instrumentation_non_blocking }}",
            )

        thermal_idx = next(
            idx
            for idx, s in enumerate(steps)
            if isinstance(s, dict) and s.get("id") == "thermal-stability-report"
        )
        warn_indices = [
            idx
            for idx, s in enumerate(steps)
            if isinstance(s, dict)
            and s.get("name")
            == "Warn that instrumentation failure was overridden for this manual Publish"
        ]
        self.assertEqual(len(warn_indices), 1)
        self.assertGreater(
            warn_indices[0],
            thermal_idx,
            "Override warning must run after thermal-stability-report",
        )

        upload_steps = [
            s for s in steps
            if isinstance(s, dict)
            and s.get("name") == "Upload instrumentation JUnit XML and HTML failure reports"
        ]
        self.assertEqual(len(upload_steps), 1)
        upload_step = upload_steps[0]
        self.assertEqual(
            upload_step.get("if"),
            "${{ !cancelled() && (failure() || steps.app-instrumentation-tests.outcome == 'failure') }}",
        )
        self.assertEqual(
            upload_step.get("uses"),
            "actions/upload-artifact@cf430e030ddbb5b0abf93d22962f4752f3646cd9",
        )
        self.assertEqual(
            upload_step.get("with", {}).get("name"),
            "app-instrumentation-reports-${{ github.run_attempt }}",
        )
        self.assertEqual(
            upload_step.get("with", {}).get("if-no-files-found"),
            "ignore",
        )

        release_steps = publish["jobs"]["release"]["steps"]
        notes_steps = [
            s for s in release_steps
            if isinstance(s, dict) and s.get("name") == "Prepare GitHub Release notes"
        ]
        self.assertEqual(len(notes_steps), 1)
        notes_step = notes_steps[0]
        self.assertEqual(
            notes_step.get("env", {}).get("INSTRUMENTATION_OUTCOME"),
            "${{ needs.verify.outputs.instrumentation_outcome }}",
        )
        self.assertEqual(
            notes_step.get("env", {}).get("MACROBENCHMARK_OUTCOME"),
            "${{ needs.verify.outputs.macrobenchmark_outcome }}",
        )

        notes_script = str(notes_step.get("run") or "")
        base_env = {
            "PATH": "/usr/bin:/bin",
            "COMMIT_SHA": "abc1234",
            "REPO": "Kaleaon/Linkpoint-Android",
            "VERSION_CODE": "100",
            "WEAR_VERSION_CODE": "101",
            "APK_FILENAME": "linkpoint.apk",
            "SHA256_FILENAME": "linkpoint.apk.sha256",
            "APK_SHA256": "deadbeef",
            "WEAR_APK_FILENAME": "linkpoint-wear.apk",
            "WEAR_SHA256_FILENAME": "linkpoint-wear.apk.sha256",
            "WEAR_APK_SHA256": "cafebabe",
            "HAS_NATIVE_SYMBOLS": "false",
            "NATIVE_SYMBOLS_FILENAME": "",
            "NATIVE_SYMBOLS_SHA256_FILENAME": "",
            "NATIVE_SYMBOLS_SHA256": "",
        }
        scenarios = [
            ("true", "failure", "success", "reported the instrumentation checks"),
            ("true", "success", "failure", "reported the macrobenchmark checks"),
            (
                "true",
                "failure",
                "failure",
                "reported the instrumentation and macrobenchmark checks",
            ),
            ("true", "success", "success", None),
            ("false", "failure", "failure", None),
        ]
        for override_flag, instr_outcome, macro_outcome, expected_phrase in scenarios:
            with self.subTest(
                override=override_flag,
                instrumentation=instr_outcome,
                macrobenchmark=macro_outcome,
            ):
                with tempfile.TemporaryDirectory() as tmp_dir:
                    env = {
                        **base_env,
                        "INSTRUMENTATION_OVERRIDE": override_flag,
                        "INSTRUMENTATION_OUTCOME": instr_outcome,
                        "MACROBENCHMARK_OUTCOME": macro_outcome,
                    }
                    subprocess.run(
                        ["bash", "-c", notes_script],
                        cwd=tmp_dir,
                        env=env,
                        check=True,
                        capture_output=True,
                        text=True,
                    )
                    body = (Path(tmp_dir) / "release-body.md").read_text(encoding="utf-8")
                    if expected_phrase is None:
                        self.assertNotIn("**Instrumentation override:**", body)
                    else:
                        self.assertIn("**Instrumentation override:**", body)
                        self.assertIn(expected_phrase, body)

    def test_device_test_step_timeouts_fire_before_job_timeouts(self) -> None:
        # Publish #694: the instrumentation step hung until the 60-minute
        # job timeout cancelled the whole job. Job cancellation is not
        # absorbed by the step's continue-on-error override and skips the
        # warn/report/upload steps, so the manual override never took
        # effect and the Verify Gate failed. A step-level timeout is a
        # step failure instead: the override absorbs it (warn fires,
        # reports upload), and without the override the job still fails
        # and the Verify Gate still blocks. Pin both device-test steps
        # strictly inside their job timeouts, with headroom for setup and
        # the post steps, and pin the job timeouts so the gap cannot be
        # closed by raising them.
        cases = [
            (
                "app-instrumentation",
                "app-instrumentation-tests",
                "thermal-stability-report",
                60,
                55,
                "Warn that instrumentation failure was overridden for this manual Publish",
                "${{ inputs.instrumentation_non_blocking && "
                "(steps.app-instrumentation-tests.outcome == 'failure' || "
                "steps.pss-soak-report.outcome == 'failure' || "
                "steps.thermal-stability-report.outcome == 'failure') }}",
            ),
            (
                "app-macrobenchmark",
                "app-macrobenchmark-tests",
                "macrobenchmark-report",
                65,
                60,
                "Warn that macrobenchmark failure was overridden for this manual Publish",
                "${{ inputs.instrumentation_non_blocking && "
                "(steps.app-macrobenchmark-tests.outcome == 'failure' || "
                "steps.macrobenchmark-report.outcome == 'failure') }}",
            ),
        ]
        for job_id, step_id, last_report_id, job_timeout, step_timeout, warn_name, warn_if in cases:
            with self.subTest(job=job_id):
                job = self._jobs[job_id]
                self.assertEqual(int(job.get("timeout-minutes", 0)), job_timeout)
                steps = job["steps"]
                by_id = {
                    s.get("id"): (idx, s)
                    for idx, s in enumerate(steps)
                    if isinstance(s, dict) and s.get("id")
                }
                self.assertIn(step_id, by_id)
                self.assertIn(last_report_id, by_id)
                _, step = by_id[step_id]
                last_report_idx, _ = by_id[last_report_id]
                self.assertEqual(int(step.get("timeout-minutes", 0)), step_timeout)
                self.assertLess(step_timeout, job_timeout)
                self.assertGreaterEqual(job_timeout - step_timeout, 5)
                self.assertEqual(
                    step.get("continue-on-error"),
                    "${{ inputs.instrumentation_non_blocking }}",
                )
                warn_steps = [
                    (idx, s) for idx, s in enumerate(steps)
                    if isinstance(s, dict) and s.get("name") == warn_name
                ]
                self.assertEqual(len(warn_steps), 1)
                warn_idx, warn_step = warn_steps[0]
                self.assertGreater(warn_idx, last_report_idx)
                self.assertEqual(warn_step.get("if"), warn_if)

    def test_app_macrobenchmark_runs_blocking_build_and_aar_check_before_managed_device_tests(self) -> None:
        steps = self._jobs["app-macrobenchmark"]["steps"]
        by_id = {
            s.get("id"): (idx, s)
            for idx, s in enumerate(steps)
            if isinstance(s, dict) and s.get("id")
        }
        self.assertIn("app-macrobenchmark-check", by_id)
        self.assertIn("app-macrobenchmark-tests", by_id)

        check_idx, check_step = by_id["app-macrobenchmark-check"]
        tests_idx, tests_step = by_id["app-macrobenchmark-tests"]
        self.assertLess(
            check_idx,
            tests_idx,
            "app-macrobenchmark must run AAR metadata and assembly checks before managed-device tests",
        )
        self.assertEqual(
            check_step.get("if"),
            "${{ inputs.instrumentation_non_blocking }}",
            "app-macrobenchmark-check should run as a separate step only when instrumentation_non_blocking is enabled",
        )
        self.assertNotIn(
            "continue-on-error",
            check_step,
            "app-macrobenchmark-check must remain blocking even when instrumentation_non_blocking is set",
        )
        check_cmd = str(check_step.get("run") or "")
        for expected_flag in (
            ":macrobenchmark:checkBenchmarkAarMetadata",
            ":macrobenchmark:assembleBenchmark",
            "-Plinkpoint.benchmarkAbis=x86_64",
            "--dependency-verification=strict",
            "--build-cache",
            "--no-daemon",
        ):
            self.assertIn(expected_flag, check_cmd)

        self.assertEqual(
            tests_step.get("env", {}).get("INSTRUMENTATION_NON_BLOCKING"),
            "${{ inputs.instrumentation_non_blocking }}",
        )
        tests_cmd = str(tests_step.get("run") or "")
        self.assertIn('if [ "${INSTRUMENTATION_NON_BLOCKING:-false}" != "true" ]; then', tests_cmd)
        self.assertIn(":macrobenchmark:checkBenchmarkAarMetadata", tests_cmd)
        self.assertIn(":macrobenchmark:assembleBenchmark", tests_cmd)
        self.assertIn(":macrobenchmark:pixel6Api34AtdBenchmarkAndroidTest", tests_cmd)
        self.assertEqual(
            tests_cmd.count(":macrobenchmark:assembleBenchmark"),
            1,
            "app-macrobenchmark-tests must only invoke :macrobenchmark:assembleBenchmark inside the standard-run branch",
        )

    def test_ci_helper_tests_run_in_parallel_job_gated_by_verify_gate(self) -> None:
        preflight_steps = self._jobs["detect-changes"]["steps"]
        preflight_runs = "\n".join(
            str(step.get("run") or "")
            for step in preflight_steps
            if isinstance(step, dict)
        )
        self.assertNotIn(
            "unittest discover",
            preflight_runs,
            "preflight must not run serial unittest discover steps",
        )
        self.assertNotIn(
            "run_helper_tests.py",
            preflight_runs,
            "preflight must not run helper tests inline",
        )

        self.assertIn("ci-helper-tests", self._jobs)
        helper_job = self._jobs["ci-helper-tests"]
        self.assertEqual(helper_job.get("needs"), ["detect-changes"])
        self.assertEqual(
            helper_job.get("if"),
            "needs.detect-changes.outputs.ci_helpers == 'true' || github.event_name != 'pull_request'",
        )
        strategy = helper_job.get("strategy", {})
        self.assertIs(strategy.get("fail-fast"), False)
        matrix = strategy.get("matrix", {})
        shard_indices = matrix.get("shard_index", [])
        self.assertEqual(
            shard_indices,
            [0, 1, 2, 3],
            "ci-helper-tests must shard across 4 parallel matrix runners [0, 1, 2, 3]",
        )
        self.assertIn("Shard ${{ matrix.shard_index }}/4", str(helper_job.get("name") or ""))

        helper_steps = helper_job.get("steps", [])
        checkout_steps = [
            step
            for step in helper_steps
            if isinstance(step, dict)
            and str(step.get("uses") or "").startswith("actions/checkout@")
        ]
        self.assertEqual(len(checkout_steps), 1, "ci-helper-tests must check out the repository")
        run_steps = [
            step
            for step in helper_steps
            if isinstance(step, dict)
            and "python3 tools/ci/run_helper_tests.py" in str(step.get("run") or "")
        ]
        self.assertEqual(len(run_steps), 1, "ci-helper-tests must invoke run_helper_tests.py once")
        run_step = run_steps[0]
        run_env = run_step.get("env", {})
        self.assertEqual(run_env.get("SHARD_INDEX"), "${{ matrix.shard_index }}")
        self.assertEqual(str(run_env.get("SHARD_COUNT")), str(len(shard_indices)))
        self.assertEqual(
            run_env.get("TIMINGS_MANIFEST_PATH"),
            "${{ runner.temp }}/helper-test-timings-shard-${{ matrix.shard_index }}.json",
        )
        self.assertEqual(run_env.get("RUN_WORKFLOW"), "${{ github.workflow }}")
        self.assertEqual(run_env.get("RUN_ID"), "${{ github.run_id }}")
        self.assertEqual(run_env.get("RUN_SHA"), "${{ github.sha }}")
        helper_runs = str(run_step.get("run") or "")
        self.assertIn("python3 tools/ci/run_helper_tests.py", helper_runs)
        self.assertIn('--shard-index "${SHARD_INDEX}"', helper_runs)
        self.assertIn('--shard-count "${SHARD_COUNT}"', helper_runs)
        self.assertIn('--write-timings-manifest "${TIMINGS_MANIFEST_PATH}"', helper_runs)
        self.assertIn('--provenance-workflow "${RUN_WORKFLOW}"', helper_runs)
        self.assertIn('--provenance-run-id "${RUN_ID}"', helper_runs)
        self.assertIn('--commit-sha "${RUN_SHA}"', helper_runs)
        self.assertNotIn("${{", helper_runs, "ci-helper-tests run block must not interpolate expressions directly")
        self.assertIn("::stop-commands::", helper_runs)
        self.assertIn("trap cleanup EXIT", helper_runs)
        self.assertIn("::(error|warning|notice)", helper_runs)

        upload_steps = [
            step
            for step in helper_steps
            if isinstance(step, dict)
            and str(step.get("uses") or "").startswith("actions/upload-artifact@")
        ]
        self.assertEqual(
            len(upload_steps),
            1,
            "ci-helper-tests must upload per-shard timing manifests via actions/upload-artifact",
        )
        upload_step = upload_steps[0]
        self.assertEqual(upload_step.get("if"), "success()")
        upload_with = upload_step.get("with", {})
        self.assertEqual(
            upload_with.get("name"),
            "helper-test-timings-shard-${{ matrix.shard_index }}-of-4-${{ github.run_attempt }}",
        )
        self.assertEqual(
            upload_with.get("path"),
            "${{ runner.temp }}/helper-test-timings-shard-${{ matrix.shard_index }}.json",
        )
        self.assertEqual(upload_with.get("if-no-files-found"), "error")

        verify_gate = self._jobs["verify-gate"]
        self.assertIn("ci-helper-tests", verify_gate.get("needs", []))
        gate_step = verify_gate["steps"][0]
        gate_env = gate_step.get("env", {})
        self.assertEqual(
            gate_env.get("RUN_CI_HELPER_TESTS"),
            "${{ needs.detect-changes.outputs.ci_helpers == 'true' || github.event_name != 'pull_request' }}",
        )
        self.assertEqual(
            gate_env.get("CI_HELPER_TESTS_RESULT"),
            "${{ needs.ci-helper-tests.result }}",
        )
        gate_run = str(gate_step.get("run") or "")
        self.assertIn(
            'check_job "ci-helper-tests" "${RUN_CI_HELPER_TESTS}" "${CI_HELPER_TESTS_RESULT}"',
            gate_run,
        )

    def test_benchmarks_job_and_verify_gate_use_preflight_benchmarks_output(self) -> None:
        preflight_outputs = self._jobs["detect-changes"]["outputs"]
        self.assertEqual(
            preflight_outputs.get("benchmarks"),
            "${{ steps.changes.outputs.benchmarks || 'false' }}",
        )

        benchmarks_job = self._jobs["benchmarks"]
        self.assertEqual(
            benchmarks_job.get("needs"),
            [
                "detect-changes",
                "ci-helper-tests",
                "core-and-mockgrid",
                "android-spotless",
                "lib-compile-debug",
                "app-compile-debug",
                "app-checks",
                "lib-unit-tests",
                "app-benchmark-dex-check",
                "app-unit-tests",
                "app-roborazzi",
                "app-lint-debug",
                "lib-lint-debug",
            ],
        )
        self.assertEqual(
            benchmarks_job.get("if"),
            (
                "${{ !cancelled() && needs.detect-changes.result == 'success' && "
                "(needs.ci-helper-tests.result == 'success' || needs.ci-helper-tests.result == 'skipped') && "
                "(needs.core-and-mockgrid.result == 'success' || needs.core-and-mockgrid.result == 'skipped') && "
                "(needs.android-spotless.result == 'success' || needs.android-spotless.result == 'skipped') && "
                "(needs.lib-compile-debug.result == 'success' || needs.lib-compile-debug.result == 'skipped') && "
                "(needs.app-compile-debug.result == 'success' || needs.app-compile-debug.result == 'skipped') && "
                "(needs.app-checks.result == 'success' || needs.app-checks.result == 'skipped') && "
                "(needs.lib-unit-tests.result == 'success' || needs.lib-unit-tests.result == 'skipped') && "
                "(needs.app-benchmark-dex-check.result == 'success' || needs.app-benchmark-dex-check.result == 'skipped') && "
                "(needs.app-unit-tests.result == 'success' || needs.app-unit-tests.result == 'skipped') && "
                "(needs.app-roborazzi.result == 'success' || needs.app-roborazzi.result == 'skipped') && "
                "(needs.app-lint-debug.result == 'success' || needs.app-lint-debug.result == 'skipped') && "
                "(needs.lib-lint-debug.result == 'success' || needs.lib-lint-debug.result == 'skipped') && "
                "needs.detect-changes.outputs.benchmarks == 'true' }}"
            ),
        )

        bench_steps = benchmarks_job["steps"]
        run_bench_steps = [s for s in bench_steps if isinstance(s, dict) and s.get("id") == "run-benchmarks"]
        self.assertEqual(len(run_bench_steps), 1)
        run_bench_cmd = str(run_bench_steps[0].get("run") or "")
        for expected_flag in (
            ":core:benchmarkTest",
            ":world:benchmarkTest",
            ":viewer-data:benchmarkTest",
            ":media-audio:benchmarkTest",
            ":app:benchmarkTest",
            ":app:benchmarkNativeJ2k",
            ":app:benchmarkNativeOcclusion",
            ":app:benchmarkNativeTexcomp",
            ":app:benchmarkNativeVorbis",
            "--continue",
            "--dependency-verification=strict",
            "--max-workers=1",
            "--build-cache",
            "--no-daemon",
            "--stacktrace",
        ):
            self.assertIn(expected_flag, run_bench_cmd)

        compare_steps = [
            s for s in bench_steps
            if isinstance(s, dict) and s.get("name") == "Compare benchmark results against baseline"
        ]
        self.assertEqual(len(compare_steps), 1)
        compare_step = compare_steps[0]
        self.assertEqual(
            compare_step.get("if"),
            "${{ !cancelled() && steps.run-benchmarks.outcome != 'skipped' }}",
        )
        self.assertEqual(
            compare_step.get("env", {}).get("STEP_OUTCOME"),
            "${{ steps.run-benchmarks.outcome }}",
        )
        compare_run = str(compare_step.get("run") or "")
        self.assertIn('--step-outcome "$STEP_OUTCOME"', compare_run)
        self.assertIn("--results-dir viewer-data/build/reports/benchmarks", compare_run)
        self.assertIn("--results-dir media-audio/build/reports/benchmarks", compare_run)
        self.assertIn("--check-suites-root .", compare_run)

        verify_gate_steps = self._jobs["verify-gate"]["steps"]
        gate_envs = [
            step.get("env", {})
            for step in verify_gate_steps
            if isinstance(step, dict) and isinstance(step.get("env"), dict)
        ]
        self.assertTrue(gate_envs, "verify-gate must define an env block")
        self.assertEqual(
            gate_envs[0].get("RUN_BENCHMARKS"),
            "${{ needs.detect-changes.outputs.benchmarks == 'true' }}",
        )

    def test_app_macrobenchmark_runs_in_parallel_job_with_iterations_and_baseline_gate(self) -> None:
        instr_steps = self._jobs["app-instrumentation"]["steps"]
        instr_by_id = {
            s.get("id"): (idx, s)
            for idx, s in enumerate(instr_steps)
            if isinstance(s, dict) and s.get("id")
        }
        self.assertIn("app-instrumentation-tests", instr_by_id)
        self.assertNotIn("macrobenchmark-report", instr_by_id)
        _, instr_tests_step = instr_by_id["app-instrumentation-tests"]
        instr_tests_run = str(instr_tests_step.get("run") or "")
        self.assertIn(":app:pixel6Api34AtdDebugAndroidTest", instr_tests_run)
        self.assertIn("--no-configuration-cache", instr_tests_run)
        self.assertIn("-Dorg.gradle.unsafe.isolated-projects=false", instr_tests_run)
        self.assertNotIn(":macrobenchmark:", instr_tests_run)

        self.assertIn("app-macrobenchmark", self._jobs)
        macro_job = self._jobs["app-macrobenchmark"]
        self.assertEqual(
            macro_job.get("needs"),
            [
                "detect-changes",
                "ci-helper-tests",
                "core-and-mockgrid",
                "android-spotless",
                "lib-compile-debug",
                "app-compile-debug",
                "app-checks",
                "lib-unit-tests",
                "app-benchmark-dex-check",
                "app-unit-tests",
                "app-roborazzi",
                "app-lint-debug",
                "lib-lint-debug",
            ],
        )
        self.assertEqual(
            macro_job.get("if"),
            (
                "${{ !cancelled() && needs.detect-changes.result == 'success' && "
                "(needs.ci-helper-tests.result == 'success' || needs.ci-helper-tests.result == 'skipped') && "
                "(needs.core-and-mockgrid.result == 'success' || needs.core-and-mockgrid.result == 'skipped') && "
                "(needs.android-spotless.result == 'success' || needs.android-spotless.result == 'skipped') && "
                "(needs.lib-compile-debug.result == 'success' || needs.lib-compile-debug.result == 'skipped') && "
                "(needs.app-compile-debug.result == 'success' || needs.app-compile-debug.result == 'skipped') && "
                "(needs.app-checks.result == 'success' || needs.app-checks.result == 'skipped') && "
                "(needs.lib-unit-tests.result == 'success' || needs.lib-unit-tests.result == 'skipped') && "
                "(needs.app-benchmark-dex-check.result == 'success' || needs.app-benchmark-dex-check.result == 'skipped') && "
                "(needs.app-unit-tests.result == 'success' || needs.app-unit-tests.result == 'skipped') && "
                "(needs.app-roborazzi.result == 'success' || needs.app-roborazzi.result == 'skipped') && "
                "(needs.app-lint-debug.result == 'success' || needs.app-lint-debug.result == 'skipped') && "
                "(needs.lib-lint-debug.result == 'success' || needs.lib-lint-debug.result == 'skipped') && "
                "(needs.detect-changes.outputs.app_instrumentation == 'true' || "
                "(github.event_name != 'pull_request' && needs.detect-changes.outputs.app == 'true')) }}"
            ),
        )
        self.assertGreaterEqual(int(macro_job.get("timeout-minutes", 0)), 60)

        steps = macro_job["steps"]
        by_id = {s.get("id"): (idx, s) for idx, s in enumerate(steps) if isinstance(s, dict) and s.get("id")}

        self.assertIn("app-macrobenchmark-tests", by_id)
        self.assertIn("macrobenchmark-report", by_id)
        tests_idx, tests_step = by_id["app-macrobenchmark-tests"]
        report_idx, report_step = by_id["macrobenchmark-report"]
        self.assertLess(tests_idx, report_idx, "macrobenchmark-report must run after app-macrobenchmark-tests")

        self.assertEqual(
            tests_step.get("continue-on-error"),
            "${{ inputs.instrumentation_non_blocking }}",
        )
        self.assertEqual(
            tests_step.get("env", {}).get("INSTRUMENTATION_NON_BLOCKING"),
            "${{ inputs.instrumentation_non_blocking }}",
        )
        self.assertEqual(
            tests_step.get("env", {}).get("BENCHMARK_SUITE_TIER"),
            "${{ github.event_name == 'pull_request' && 'pr' || 'full' }}",
        )
        tests_run = str(tests_step.get("run") or "")
        self.assertIn(":macrobenchmark:checkBenchmarkAarMetadata", tests_run)
        self.assertIn(":macrobenchmark:assembleBenchmark", tests_run)
        self.assertIn(":macrobenchmark:pixel6Api34AtdBenchmarkAndroidTest", tests_run)
        self.assertIn("linkpoint.benchmark.iterations=5", tests_run)
        self.assertIn('"-Pandroid.testInstrumentationRunnerArguments.linkpoint.benchmark.suiteTier=${BENCHMARK_SUITE_TIER}"', tests_run)
        self.assertIn("notClass=app.linkpoint.macrobenchmark.BaselineProfileGenerator", tests_run)
        self.assertIn("--dependency-verification=strict", tests_run)
        self.assertIn("--no-configuration-cache", tests_run)
        self.assertIn("-Dorg.gradle.unsafe.isolated-projects=false", tests_run)

        report_run = str(report_step.get("run") or "")
        self.assertIn("tools/ci/report_benchmarks.py", report_run)
        self.assertIn("tools/ci/macrobenchmark_baseline.json", report_run)
        self.assertIn('--step-outcome "$STEP_OUTCOME"', report_run)
        self.assertEqual(
            report_step.get("if"),
            "${{ !cancelled() && steps.app-macrobenchmark-tests.outcome != 'skipped' }}",
        )
        self.assertEqual(
            report_step.get("env", {}).get("STEP_OUTCOME"),
            "${{ steps.app-macrobenchmark-tests.outcome }}",
        )
        self.assertEqual(
            report_step.get("continue-on-error"),
            "${{ inputs.instrumentation_non_blocking }}",
        )

        upload_steps = [
            s for s in steps
            if isinstance(s, dict)
            and s.get("name") == "Upload macrobenchmark JSON and instrumentation reports"
        ]
        self.assertEqual(len(upload_steps), 1)
        self.assertEqual(
            upload_steps[0].get("with", {}).get("name"),
            "app-macrobenchmark-reports-${{ github.run_attempt }}",
        )

        verify_gate = self._jobs["verify-gate"]
        self.assertIn("app-macrobenchmark", verify_gate.get("needs", []))
        gate_step = verify_gate["steps"][0]
        gate_env = gate_step.get("env", {})
        self.assertEqual(
            gate_env.get("RUN_APP_MACROBENCHMARK"),
            gate_env.get("RUN_APP_INSTRUMENTATION"),
        )
        self.assertEqual(
            gate_env.get("APP_MACROBENCHMARK_RESULT"),
            "${{ needs.app-macrobenchmark.result }}",
        )
        gate_run = str(gate_step.get("run") or "")
        self.assertIn(
            'check_job "app-macrobenchmark" "${RUN_APP_MACROBENCHMARK}" "${APP_MACROBENCHMARK_RESULT}"',
            gate_run,
        )

    def test_app_instrumentation_publishes_pss_soak_summary_after_upload(self) -> None:
        steps = self._jobs["app-instrumentation"]["steps"]
        upload_idx = next(
            idx for idx, s in enumerate(steps)
            if isinstance(s, dict)
            and s.get("name") == "Upload multi-teleport PSS soak and trim summary reports"
        )
        summary_idx = next(
            idx for idx, s in enumerate(steps)
            if isinstance(s, dict)
            and "report_pss_soak.py" in str(s.get("run") or "")
        )
        self.assertEqual(summary_idx, upload_idx + 1)
        self.assertEqual(steps[summary_idx].get("id"), "pss-soak-report")
        self.assertEqual(steps[summary_idx].get("if"), steps[upload_idx].get("if"))
        self.assertEqual(
            steps[summary_idx].get("continue-on-error"),
            "${{ inputs.instrumentation_non_blocking }}",
        )
        self.assertEqual(
            (steps[summary_idx].get("env") or {}).get("STEP_OUTCOME"),
            "${{ steps.app-instrumentation-tests.outcome }}",
        )
        summary_run = str(steps[summary_idx].get("run") or "")
        self.assertIn("--baseline tools/ci/pss_soak_baseline.json", summary_run)
        self.assertIn('--step-outcome "$STEP_OUTCOME"', summary_run)

    def test_setup_gradle_config_cache_composite_action_centralizes_keys_and_inputs(self) -> None:
        action_path = (
            REPO_ROOT / ".github" / "actions" / "setup-gradle-config-cache" / "action.yml"
        )
        self.assertTrue(action_path.is_file(), f"Missing {action_path}")
        action = _load_workflow(action_path)
        self.assertEqual(action.get("runs", {}).get("using"), "composite")

        inputs = action.get("inputs", {})
        self.assertTrue(inputs["scope"]["required"])
        self.assertEqual(inputs["key-version"]["default"], "v5")
        self.assertEqual(
            [
                line.strip()
                for line in str(inputs["path"]["default"] or "").splitlines()
                if line.strip()
            ],
            [
                ".gradle/configuration-cache",
                "build-logic/.gradle",
                "build-logic/build",
                "~/.gradle/caches/*/dependencies-accessors",
            ],
        )
        self.assertEqual(inputs["include-import-build-scripts"]["default"], "false")
        self.assertEqual(inputs["include-shard-timings"]["default"], "false")
        self.assertEqual(inputs["extra-key-hash"]["default"], "")
        self.assertEqual(inputs["task-signature"]["default"], "")
        self.assertEqual(inputs["key-suffix"]["default"], "")
        self.assertEqual(inputs["encryption-key"]["default"], "")

        outputs = action.get("outputs", {})
        self.assertEqual(
            outputs["cache-hit"]["value"],
            "${{ steps.restore-config-cache.outputs.cache-hit }}",
        )
        self.assertEqual(
            outputs["cache-matched-key"]["value"],
            "${{ steps.restore-config-cache.outputs.cache-matched-key }}",
        )
        self.assertEqual(
            outputs["cache-key"]["value"],
            "${{ steps.compute-key.outputs.cache-key }}",
        )

        steps = action["runs"]["steps"]
        compute_step = next(
            s for s in steps if isinstance(s, dict) and s.get("id") == "compute-key"
        )
        compute_env = compute_step.get("env", {})
        self.assertEqual(
            compute_env.get("INPUT_INCLUDE_SHARD_TIMINGS"),
            "${{ inputs.include-shard-timings }}",
        )
        self.assertEqual(
            compute_env.get("INPUT_EXTRA_KEY_HASH"),
            "${{ inputs.extra-key-hash }}",
        )
        self.assertEqual(
            compute_env.get("INPUT_TASK_SIGNATURE"),
            "${{ inputs.task-signature }}",
        )
        compute_run = str(compute_step.get("run") or "")
        self.assertIn("INPUT_INCLUDE_SHARD_TIMINGS", compute_run)
        self.assertIn("SHARD_TIMINGS_HASH", compute_run)
        self.assertIn("INPUT_EXTRA_KEY_HASH", compute_run)
        self.assertIn("INPUT_TASK_SIGNATURE", compute_run)
        self.assertIn("TASK_SIGNATURE_HASH", compute_run)
        self.assertIn("v2|v3|v4|v5", compute_run)
        self.assertIn("GRADLE_ENCRYPTION_KEY", compute_run)
        self.assertIn('>> "$GITHUB_ENV"', compute_run)

        diagnostics_step = next(
            s
            for s in steps
            if isinstance(s, dict) and s.get("id") == "report-config-cache-diagnostics"
        )
        diagnostics_run = str(diagnostics_step.get("run") or "")
        self.assertIn("GITHUB_STEP_SUMMARY", diagnostics_run)
        self.assertIn("CACHE_MATCHED_KEY", diagnostics_run)
        self.assertIn('if [ "${STATUS}" = "prefix-hit" ]; then', diagnostics_run)
        self.assertIn(".gradle/configuration-cache", diagnostics_run)
        self.assertIn("Prefix-hit pruned paths", diagnostics_run)
        base_hash_expr = str(compute_env.get("BASE_CONFIG_HASH") or "")
        self.assertEqual(base_hash_expr, f"${{{{ {EXPECTED_CONFIG_CACHE_HASH} }}}}")
        self.assertIn(EXPECTED_CONFIG_CACHE_HASH, base_hash_expr)
        self.assertIn("'build-logic/src/main/**'", base_hash_expr)
        self.assertNotIn("'build-logic/src/**'", base_hash_expr)
        self.assertIn("'tools/ci/gradle-cache-retention.init.gradle.kts'", base_hash_expr)
        expected_hashed_patterns = (
            "gradle.properties",
            "settings.gradle.kts",
            "**/build.gradle.kts",
            "build-logic/settings.gradle.kts",
            "build-logic/src/main/**",
            "gradle/libs.versions.toml",
            "gradle/wrapper/gradle-wrapper.properties",
            "tools/ci/gradle-cache-retention.init.gradle.kts",
            "gradle/verification-metadata.xml",
            "gradle/verification-keyring.keys",
        )
        self.assertEqual(len(expected_hashed_patterns), 10)
        for pattern in expected_hashed_patterns:
            self.assertIn(f"'{pattern}'", base_hash_expr)
            if "*" not in pattern:
                self.assertTrue(
                    (REPO_ROOT / pattern).is_file(),
                    f"BASE_CONFIG_HASH literal input missing from repository: {pattern}",
                )
        compose_stability_hash_expr = str(compute_env.get("COMPOSE_STABILITY_HASH") or "")
        self.assertEqual(compose_stability_hash_expr, f"${{{{ {EXPECTED_COMPOSE_STABILITY_HASH} }}}}")
        self.assertTrue(
            (REPO_ROOT / "config/compose-stability/core.conf").is_file(),
            "COMPOSE_STABILITY_HASH input missing from repository: config/compose-stability/core.conf",
        )
        import_hash_expr = str(compute_env.get("IMPORT_BUILD_SCRIPTS_HASH") or "")
        self.assertIn(EXPECTED_IMPORT_BUILD_SCRIPTS_HASH, import_hash_expr)
        shard_timings_hash_expr = str(compute_env.get("SHARD_TIMINGS_HASH") or "")
        self.assertIn(EXPECTED_SHARD_TIMINGS_HASH, shard_timings_hash_expr)
        self.assertTrue(
            (REPO_ROOT / "tools/ci/app_test_shard_timings.json").is_file(),
            "SHARD_TIMINGS_HASH input missing from repository: tools/ci/app_test_shard_timings.json",
        )

        restore_steps = [
            s
            for s in steps
            if isinstance(s, dict)
            and s.get("uses") == f"actions/cache/restore@{EXPECTED_CACHE_SHA}"
        ]
        self.assertEqual(len(restore_steps), 1)
        self.assertEqual(restore_steps[0].get("id"), "restore-config-cache")
        self.assertEqual(restore_steps[0]["with"].get("path"), "${{ inputs.path }}")
        self.assertEqual(
            restore_steps[0]["with"].get("key"),
            "${{ steps.compute-key.outputs.cache-key }}",
        )
        self.assertEqual(
            restore_steps[0]["with"].get("restore-keys"),
            "${{ steps.compute-key.outputs.restore-keys }}",
        )

    def test_setup_gradle_config_cache_prunes_stale_entries_only_on_prefix_hit(self) -> None:
        action_path = (
            REPO_ROOT / ".github" / "actions" / "setup-gradle-config-cache" / "action.yml"
        )
        action = _load_workflow(action_path)
        steps = action["runs"]["steps"]
        diagnostics_step = next(
            s
            for s in steps
            if isinstance(s, dict) and s.get("id") == "report-config-cache-diagnostics"
        )
        diagnostics_run = str(diagnostics_step.get("run") or "")
        default_paths = str(action["inputs"]["path"]["default"] or "")

        for case_name, cache_hit, matched_key, expect_pruned in (
            ("prefix-hit", "false", "gradle-config-cache-v5-Linux-core-and-mockgrid-old", True),
            ("exact-hit", "true", "gradle-config-cache-v5-Linux-core-and-mockgrid-new", False),
        ):
            with self.subTest(case=case_name), tempfile.TemporaryDirectory() as tmp:
                tmp_path = Path(tmp)
                fake_home = tmp_path / "home"
                config_cache_dir = tmp_path / ".gradle" / "configuration-cache"
                build_logic_gradle = tmp_path / "build-logic" / ".gradle"
                build_logic_build = tmp_path / "build-logic" / "build" / "libs"
                accessors_dir = fake_home / ".gradle" / "caches" / "9.9.4" / "dependencies-accessors"
                for d in (config_cache_dir, build_logic_gradle, build_logic_build, accessors_dir):
                    d.mkdir(parents=True)
                (config_cache_dir / "stale.bin").write_bytes(b"stale")
                (build_logic_gradle / "warm.bin").write_bytes(b"warm")
                (build_logic_build / "build-logic.jar").write_bytes(b"jar")
                (accessors_dir / "accessors.bin").write_bytes(b"acc")
                summary_file = tmp_path / "step_summary.md"

                env = os.environ.copy()
                env.update(
                    {
                        "HOME": str(fake_home),
                        "INPUT_SCOPE": "core-and-mockgrid",
                        "INPUT_KEY_VERSION": "v5",
                        "INPUT_PATH": default_paths,
                        "CACHE_KEY": "gradle-config-cache-v5-Linux-core-and-mockgrid-new",
                        "CACHE_HIT": cache_hit,
                        "CACHE_MATCHED_KEY": matched_key,
                        "ENCRYPTION_KEY_SOURCE": "deterministic-v5",
                        "GITHUB_STEP_SUMMARY": str(summary_file),
                    }
                )
                subprocess.run(
                    ["bash", "-euo", "pipefail", "-c", diagnostics_run],
                    cwd=tmp_path,
                    env=env,
                    capture_output=True,
                    text=True,
                    check=True,
                )

                summary_text = summary_file.read_text(encoding="utf-8")
                if expect_pruned:
                    self.assertFalse(config_cache_dir.exists())
                    self.assertIn("Prefix-hit pruned paths", summary_text)
                    self.assertIn(".gradle/configuration-cache", summary_text)
                else:
                    self.assertTrue((config_cache_dir / "stale.bin").is_file())
                    self.assertNotIn("Prefix-hit pruned paths", summary_text)

                self.assertTrue((build_logic_gradle / "warm.bin").is_file())
                self.assertTrue((build_logic_build / "build-logic.jar").is_file())
                self.assertTrue((accessors_dir / "accessors.bin").is_file())

    def test_core_and_mockgrid_prunes_transient_build_logic_test_outputs_before_config_cache_save(
        self,
    ) -> None:
        workflow = _load_workflow(REUSABLE_VERIFY_YML)
        steps = workflow["jobs"]["core-and-mockgrid"]["steps"]

        upload_idx = next(
            idx
            for idx, s in enumerate(steps)
            if isinstance(s, dict)
            and s.get("name") == "Upload core and mockgrid JUnit XML test reports"
        )
        prune_idx = next(
            idx
            for idx, s in enumerate(steps)
            if isinstance(s, dict)
            and s.get("name")
            == "Prune transient build-logic test outputs before config cache save (core-and-mockgrid)"
        )
        save_idx = next(
            idx
            for idx, s in enumerate(steps)
            if isinstance(s, dict)
            and s.get("name") == "Save Gradle configuration cache (core-and-mockgrid)"
        )
        self.assertGreater(prune_idx, upload_idx)
        self.assertEqual(prune_idx + 1, save_idx)
        self.assertEqual(steps[prune_idx].get("if"), steps[save_idx].get("if"))

        save_paths = [
            line.strip()
            for line in str(steps[save_idx]["with"].get("path") or "").splitlines()
            if line.strip()
        ]
        self.assertIn("build-logic/build", save_paths)

        prune_run = str(steps[prune_idx].get("run") or "")
        transient_paths = (
            "build-logic/build/test-results",
            "build-logic/build/reports",
            "build-logic/build/tmp",
            "build-logic/build/classes/kotlin/test",
            "build-logic/build/classes/java/test",
            "build-logic/build/resources/test",
            "build-logic/build/kotlin/compileTestKotlin",
        )
        preserved_paths = (
            "build-logic/build/libs",
            "build-logic/build/classes/kotlin/main",
            "build-logic/build/resources/main",
            "build-logic/build/pluginDescriptors",
        )
        for rel in transient_paths:
            self.assertIn(rel, prune_run)

        with tempfile.TemporaryDirectory() as tmp:
            tmp_path = Path(tmp)
            for rel in transient_paths + preserved_paths:
                target = tmp_path / rel
                target.mkdir(parents=True, exist_ok=True)
                (target / "marker.txt").write_text("ok\n", encoding="utf-8")

            subprocess.run(
                ["bash", "-euo", "pipefail", "-c", prune_run],
                cwd=tmp_path,
                check=True,
            )
            for rel in transient_paths:
                self.assertFalse((tmp_path / rel).exists(), f"Expected {rel} to be pruned")
            for rel in preserved_paths:
                self.assertTrue(
                    (tmp_path / rel / "marker.txt").is_file(),
                    f"Expected {rel} to be preserved",
                )

            # Must also succeed when RUN_CORE=false and build-logic/build does not exist.
            empty_dir = tmp_path / "empty"
            empty_dir.mkdir()
            subprocess.run(
                ["bash", "-euo", "pipefail", "-c", prune_run],
                cwd=empty_dir,
                check=True,
            )

    def test_gradle_cache_retention_init_script_caps_created_resources_at_3_days(self) -> None:
        init_script = (
            REPO_ROOT / "tools" / "ci" / "gradle-cache-retention.init.gradle.kts"
        ).read_text(encoding="utf-8")
        self.assertRegex(
            init_script,
            r"buildCache\s*\{\s*setRemoveUnusedEntriesAfterDays\(3\)\s*\}",
        )
        self.assertRegex(
            init_script,
            r"createdResources\s*\{\s*setRemoveUnusedEntriesAfterDays\(3\)\s*\}",
        )

    def test_snapshot_config_cache_ignores_mtime_and_volatile_files_but_detects_content_changes(
        self,
    ) -> None:
        workflow_paths = (
            REUSABLE_VERIFY_YML,
            BENCHMARK_BASELINE_REFRESH_YML,
            REPO_ROOT / ".github" / "workflows" / "sync-branches.yml",
        )
        fn_re = re.compile(
            r"snapshot_config_cache\(\)\s*\{.*?\n\s*\}",
            re.DOTALL,
        )
        extracted_functions: list[tuple[str, str]] = []
        for wf_path in workflow_paths:
            text = wf_path.read_text(encoding="utf-8")
            self.assertNotIn(
                "%T@",
                text,
                f"{wf_path.name} must not use mtime (%T@) in snapshot_config_cache()",
            )
            matches = fn_re.findall(text)
            self.assertTrue(matches, f"No snapshot_config_cache() found in {wf_path.name}")
            extracted_functions.append((wf_path.name, matches[0]))

        for wf_name, fn_body in extracted_functions:
            with tempfile.TemporaryDirectory() as tmp:
                tmp_path = Path(tmp)
                cache_dir = tmp_path / ".gradle" / "configuration-cache"
                entry_dir = cache_dir / "abc123"
                entry_dir.mkdir(parents=True)
                entry_file = entry_dir / "state.bin"
                entry_file.write_bytes(b"initial-config-cache-entry")
                (cache_dir / "configuration-cache.lock").write_bytes(b"lock-v1")
                (cache_dir / "gc.properties").write_text("gc=1\n", encoding="utf-8")

                env = os.environ.copy()
                env["CONFIG_CACHE_DIR"] = str(cache_dir)

                def run_snapshot() -> str:
                    proc = subprocess.run(
                        ["bash", "-euo", "pipefail", "-c", f"{fn_body}\nsnapshot_config_cache"],
                        cwd=tmp_path,
                        env=env,
                        capture_output=True,
                        text=True,
                        check=True,
                    )
                    return proc.stdout

                before = run_snapshot()
                self.assertTrue(before.strip(), f"{wf_name}: expected non-empty initial snapshot")

                # Simulating cache reuse: mtime bumps and lock/gc.properties churn must NOT alter snapshot.
                os.utime(entry_file, (1_800_000_000, 1_800_000_000))
                (cache_dir / "configuration-cache.lock").write_bytes(b"lock-v2-changed")
                (entry_dir / "nested.lock").write_bytes(b"nested-lock")
                (cache_dir / "gc.properties").write_text("gc=2\n", encoding="utf-8")
                after_reuse = run_snapshot()
                self.assertEqual(
                    before,
                    after_reuse,
                    f"{wf_name}: cache reuse (mtime/lock/gc.properties) must not change snapshot",
                )

                # Simulating cache store: modifying content or adding an entry MUST alter snapshot.
                entry_file.write_bytes(b"updated-config-cache-entry")
                after_modify = run_snapshot()
                self.assertNotEqual(
                    before,
                    after_modify,
                    f"{wf_name}: modifying cached entry content must change snapshot",
                )

                (entry_dir / "extra.bin").write_bytes(b"new-entry")
                after_add = run_snapshot()
                self.assertNotEqual(
                    after_modify,
                    after_add,
                    f"{wf_name}: adding a new cached entry must change snapshot",
                )

    def test_setup_gradle_config_cache_include_shard_timings_rotates_key_only_when_enabled(
        self,
    ) -> None:
        action_path = (
            REPO_ROOT / ".github" / "actions" / "setup-gradle-config-cache" / "action.yml"
        )
        action = _load_workflow(action_path)
        compute_step = next(
            s
            for s in action["runs"]["steps"]
            if isinstance(s, dict) and s.get("id") == "compute-key"
        )
        compute_run = str(compute_step["run"])

        def compute_cache_key(*, include_shard_timings: str, shard_timings_hash: str) -> str:
            with tempfile.TemporaryDirectory() as tmp:
                tmp_path = Path(tmp)
                gh_output = tmp_path / "github_output.txt"
                gh_env = tmp_path / "github_env.txt"
                gh_output.write_text("", encoding="utf-8")
                gh_env.write_text("", encoding="utf-8")
                env = os.environ.copy()
                env.update(
                    {
                        "RUNNER_OS_VALUE": "Linux",
                        "INPUT_SCOPE": "app-unit-tests-shard-0-of-4",
                        "INPUT_KEY_VERSION": "v5",
                        "INPUT_KEY_SUFFIX": "12345-1",
                        "INPUT_EXTRA_RESTORE_KEYS": "",
                        "INPUT_INCLUDE_IMPORT_BUILD_SCRIPTS": "false",
                        "INPUT_INCLUDE_SHARD_TIMINGS": include_shard_timings,
                        "INPUT_COMPOSE_STABILITY_SCOPE": "all",
                        "INPUT_TASK_SIGNATURE": ":app:testDebugUnitTest",
                        "INPUT_ENCRYPTION_KEY": "",
                        "BASE_CONFIG_HASH": "basehash1234567890",
                        "COMPOSE_STABILITY_HASH": "stabilityhash1234",
                        "IMPORT_BUILD_SCRIPTS_HASH": "",
                        "SHARD_TIMINGS_HASH": shard_timings_hash,
                        "GITHUB_OUTPUT": str(gh_output),
                        "GITHUB_ENV": str(gh_env),
                        "GITHUB_REPOSITORY": "Kaleaon/Linkpoint-Android",
                    }
                )
                subprocess.run(
                    ["bash", "-euo", "pipefail", "-c", compute_run],
                    env=env,
                    capture_output=True,
                    text=True,
                    check=True,
                )
                outputs = dict(
                    line.split("=", 1)
                    for line in gh_output.read_text(encoding="utf-8").splitlines()
                    if "=" in line
                )
                return outputs["cache-key"]

        disabled_a = compute_cache_key(
            include_shard_timings="false",
            shard_timings_hash="shardhash-aaa",
        )
        disabled_b = compute_cache_key(
            include_shard_timings="false",
            shard_timings_hash="shardhash-bbb",
        )
        self.assertEqual(
            disabled_a,
            disabled_b,
            "Non-sharded jobs (include-shard-timings=false) must ignore shard timings hash changes",
        )

        enabled_a = compute_cache_key(
            include_shard_timings="true",
            shard_timings_hash="shardhash-aaa",
        )
        enabled_b = compute_cache_key(
            include_shard_timings="true",
            shard_timings_hash="shardhash-bbb",
        )
        self.assertNotEqual(
            enabled_a,
            disabled_a,
            "Enabling include-shard-timings must mix shard timings hash into CONFIG_HASH",
        )
        self.assertNotEqual(
            enabled_a,
            enabled_b,
            "Updating tools/ci/app_test_shard_timings.json must rotate cache key when include-shard-timings=true",
        )

    def test_setup_gradle_config_cache_extra_key_hash_and_app_test_list_hash(
        self,
    ) -> None:
        action_path = (
            REPO_ROOT / ".github" / "actions" / "setup-gradle-config-cache" / "action.yml"
        )
        action = _load_workflow(action_path)
        compute_step = next(
            s
            for s in action["runs"]["steps"]
            if isinstance(s, dict) and s.get("id") == "compute-key"
        )
        compute_run = str(compute_step["run"])

        workflow = _load_workflow(REUSABLE_VERIFY_YML)
        app_unit_steps = workflow["jobs"]["app-unit-tests"]["steps"]
        hash_step = next(
            s
            for s in app_unit_steps
            if isinstance(s, dict) and s.get("id") == "app-test-list-hash"
        )
        hash_run = str(hash_step["run"])

        def compute_cache_key(*, extra_key_hash: str | None) -> str:
            with tempfile.TemporaryDirectory() as tmp:
                tmp_path = Path(tmp)
                gh_output = tmp_path / "github_output.txt"
                gh_env = tmp_path / "github_env.txt"
                gh_output.write_text("", encoding="utf-8")
                gh_env.write_text("", encoding="utf-8")
                env = os.environ.copy()
                env.pop("INPUT_EXTRA_KEY_HASH", None)
                env.update(
                    {
                        "RUNNER_OS_VALUE": "Linux",
                        "INPUT_SCOPE": "app-unit-tests-shard-0-of-4",
                        "INPUT_KEY_VERSION": "v5",
                        "INPUT_KEY_SUFFIX": "",
                        "INPUT_EXTRA_RESTORE_KEYS": "",
                        "INPUT_INCLUDE_IMPORT_BUILD_SCRIPTS": "false",
                        "INPUT_INCLUDE_SHARD_TIMINGS": "true",
                        "INPUT_COMPOSE_STABILITY_SCOPE": "all",
                        "INPUT_TASK_SIGNATURE": ":app:testDebugUnitTest",
                        "INPUT_ENCRYPTION_KEY": "",
                        "BASE_CONFIG_HASH": "basehash1234567890",
                        "COMPOSE_STABILITY_HASH": "stabilityhash1234",
                        "IMPORT_BUILD_SCRIPTS_HASH": "",
                        "SHARD_TIMINGS_HASH": "shardhash-aaa",
                        "GITHUB_OUTPUT": str(gh_output),
                        "GITHUB_ENV": str(gh_env),
                        "GITHUB_REPOSITORY": "Kaleaon/Linkpoint-Android",
                    }
                )
                if extra_key_hash is not None:
                    env["INPUT_EXTRA_KEY_HASH"] = extra_key_hash
                subprocess.run(
                    ["bash", "-euo", "pipefail", "-c", compute_run],
                    env=env,
                    capture_output=True,
                    text=True,
                    check=True,
                )
                outputs = dict(
                    line.split("=", 1)
                    for line in gh_output.read_text(encoding="utf-8").splitlines()
                    if "=" in line
                )
                return outputs["cache-key"]

        def compute_test_list_hash(repo_dir: Path) -> str:
            gh_output = repo_dir / "github_output.txt"
            gh_output.write_text("", encoding="utf-8")
            env = os.environ.copy()
            env["GITHUB_OUTPUT"] = str(gh_output)
            subprocess.run(
                ["bash", "-euo", "pipefail", "-c", hash_run],
                cwd=repo_dir,
                env=env,
                capture_output=True,
                text=True,
                check=True,
            )
            outputs = dict(
                line.split("=", 1)
                for line in gh_output.read_text(encoding="utf-8").splitlines()
                if "=" in line
            )
            digest = outputs["hash"]
            self.assertRegex(digest, r"^[0-9a-f]{64}$")
            return digest

        key_unset = compute_cache_key(extra_key_hash=None)
        key_empty = compute_cache_key(extra_key_hash="")
        self.assertEqual(
            key_unset,
            key_empty,
            "Unset and empty extra-key-hash must produce identical cache keys without set -u failure",
        )

        key_non_empty_a = compute_cache_key(extra_key_hash="extrahash-aaa")
        key_non_empty_b = compute_cache_key(extra_key_hash="extrahash-bbb")
        self.assertNotEqual(
            key_non_empty_a,
            key_empty,
            "Non-empty extra-key-hash must rotate CONFIG_HASH relative to empty extra-key-hash",
        )
        self.assertNotEqual(
            key_non_empty_a,
            key_non_empty_b,
            "Different extra-key-hash values must produce distinct cache keys",
        )

        with tempfile.TemporaryDirectory() as tmp:
            repo_dir = Path(tmp)
            missing_dir_hash = compute_test_list_hash(repo_dir)

            test_root = repo_dir / "app" / "src" / "test" / "kotlin" / "app" / "linkpoint"
            test_root.mkdir(parents=True)
            empty_dir_hash = compute_test_list_hash(repo_dir)
            self.assertEqual(
                missing_dir_hash,
                empty_dir_hash,
                "Missing and empty app/src/test/kotlin directories must both succeed with the empty-list digest",
            )

            alpha_test = test_root / "AlphaTest.kt"
            alpha_test.write_text("class AlphaTest\n", encoding="utf-8")
            hash_after_add = compute_test_list_hash(repo_dir)
            key_after_add = compute_cache_key(extra_key_hash=hash_after_add)
            self.assertNotEqual(hash_after_add, empty_dir_hash)
            self.assertNotEqual(
                key_after_add,
                compute_cache_key(extra_key_hash=empty_dir_hash),
                "Adding a *Test.kt file must rotate the config cache key",
            )

            # Content-only edit must keep the exact same hash and cache key.
            alpha_test.write_text("class AlphaTest { /* updated body */ }\n", encoding="utf-8")
            hash_after_edit = compute_test_list_hash(repo_dir)
            self.assertEqual(
                hash_after_edit,
                hash_after_add,
                "Editing existing *Test.kt file contents must not change the test list hash",
            )
            self.assertEqual(
                compute_cache_key(extra_key_hash=hash_after_edit),
                key_after_add,
                "Editing existing *Test.kt file contents must preserve exact config cache hits",
            )

            # BenchmarkTest.kt and non-*Test.kt helper files must be excluded to match discoverKnownTestClassKeys.
            bench_test = test_root / "AlphaBenchmarkTest.kt"
            helper_file = test_root / "TestHelpers.kt"
            bench_test.write_text("class AlphaBenchmarkTest\n", encoding="utf-8")
            helper_file.write_text("object TestHelpers\n", encoding="utf-8")
            self.assertEqual(
                compute_test_list_hash(repo_dir),
                hash_after_add,
                "*BenchmarkTest.kt and non-*Test.kt files must not rotate the test list hash",
            )

            # Adding a second *Test.kt file must rotate the key.
            beta_test = test_root / "BetaTest.kt"
            beta_test.write_text("class BetaTest\n", encoding="utf-8")
            hash_after_second_add = compute_test_list_hash(repo_dir)
            key_after_second_add = compute_cache_key(extra_key_hash=hash_after_second_add)
            self.assertNotEqual(hash_after_second_add, hash_after_add)
            self.assertNotEqual(key_after_second_add, key_after_add)

            # Renaming a *Test.kt file must rotate the key.
            gamma_test = test_root / "GammaTest.kt"
            beta_test.rename(gamma_test)
            hash_after_rename = compute_test_list_hash(repo_dir)
            key_after_rename = compute_cache_key(extra_key_hash=hash_after_rename)
            self.assertNotEqual(hash_after_rename, hash_after_second_add)
            self.assertNotEqual(key_after_rename, key_after_second_add)

            # Deleting a *Test.kt file must rotate the key back to single-file hash.
            gamma_test.unlink()
            hash_after_delete = compute_test_list_hash(repo_dir)
            self.assertEqual(hash_after_delete, hash_after_add)
            self.assertNotEqual(
                compute_cache_key(extra_key_hash=hash_after_delete),
                key_after_rename,
            )

    def test_setup_ccache_composite_action_exports_portable_env_and_restores_cache(self) -> None:
        action_path = REPO_ROOT / ".github" / "actions" / "setup-ccache" / "action.yml"
        self.assertTrue(action_path.is_file(), f"Missing {action_path}")
        action = _load_workflow(action_path)
        self.assertEqual(action.get("runs", {}).get("using"), "composite")
        inputs = action.get("inputs", {})
        self.assertIn("profile", inputs)
        self.assertIn("ndk_version", inputs)
        self.assertIn("native_hash", inputs)
        self.assertIn("fallback_profiles", inputs)
        self.assertIn("base_dir", inputs)
        outputs = action.get("outputs", {})
        self.assertIn("cache-hit", outputs)
        self.assertIn("cache-key", outputs)
        self.assertIn("ccache-path", outputs)

        steps = action["runs"]["steps"]
        resolve_steps = [
            s for s in steps
            if isinstance(s, dict)
            and s.get("id") == "ccache-bin"
            and "./tools/ci/install_ccache.sh --resolve" in str(s.get("run") or "")
        ]
        self.assertEqual(len(resolve_steps), 1)

        bin_restore_steps = [
            s for s in steps
            if isinstance(s, dict)
            and s.get("id") == "restore-ccache-bin"
            and s.get("uses") == f"actions/cache/restore@{EXPECTED_CACHE_SHA}"
        ]
        self.assertEqual(len(bin_restore_steps), 1)
        self.assertEqual(
            bin_restore_steps[0]["with"].get("path"),
            "${{ steps.ccache-bin.outputs.archive_path }}",
        )
        self.assertEqual(
            bin_restore_steps[0]["with"].get("key"),
            "${{ steps.ccache-bin.outputs.cache_key }}",
        )

        bin_save_steps = [
            s for s in steps
            if isinstance(s, dict)
            and s.get("id") == "save-ccache-bin"
            and s.get("uses") == f"actions/cache/save@{EXPECTED_CACHE_SHA}"
        ]
        self.assertEqual(len(bin_save_steps), 1)
        self.assertIs(bin_save_steps[0].get("continue-on-error"), True)
        bin_save_if = str(bin_save_steps[0].get("if") or "")
        self.assertIn("github.event_name != 'pull_request'", bin_save_if)
        self.assertIn("github.ref == 'refs/heads/main'", bin_save_if)
        self.assertIn("steps.restore-ccache-bin.outputs.cache-hit != 'true'", bin_save_if)
        self.assertIn("steps.install-ccache.outputs.static-installed == 'true'", bin_save_if)
        self.assertEqual(
            bin_save_steps[0]["with"].get("path"),
            "${{ steps.ccache-bin.outputs.archive_path }}",
        )
        self.assertEqual(
            bin_save_steps[0]["with"].get("key"),
            "${{ steps.ccache-bin.outputs.cache_key }}",
        )

        install_steps = [
            s for s in steps
            if isinstance(s, dict) and s.get("id") == "install-ccache"
        ]
        self.assertEqual(len(install_steps), 1)
        install_run = str(install_steps[0].get("run") or "")
        self.assertIn("./tools/ci/install_ccache.sh --static", install_run)
        self.assertNotIn("CCACHE_BIN_CACHE_HIT", install_run)
        self.assertNotIn(".ccache-version", install_run)
        self.assertIn("./tools/ci/install_ccache.sh", install_run)
        self.assertIn("--version", install_run)
        self.assertIn("GITHUB_PATH", install_run)
        for env_var in (
            "CCACHE_DIR=",
            "CCACHE_MAXSIZE=2G",
            "CCACHE_COMPRESS=1",
            "CCACHE_NOHASHDIR=1",
            "CCACHE_COMPILERCHECK=content",
            "CCACHE_BASEDIR=",
            "LINKPOINT_CCACHE_BIN=",
        ):
            self.assertIn(env_var, install_run)

        restore_steps = [
            s for s in steps
            if isinstance(s, dict)
            and s.get("uses") == f"actions/cache/restore@{EXPECTED_CACHE_SHA}"
            and s.get("with", {}).get("path") == "~/.cache/ccache"
        ]
        self.assertEqual(len(restore_steps), 1)
        self.assertEqual(restore_steps[0].get("id"), "restore-ccache")
        self.assertEqual(
            restore_steps[0]["with"].get("key"),
            "${{ steps.compute-key.outputs.cache-key }}",
        )
        self.assertEqual(
            restore_steps[0]["with"].get("restore-keys"),
            "${{ steps.compute-key.outputs.restore-keys }}",
        )

    def test_install_ccache_static_resolve_and_sha256_verification(self) -> None:
        import hashlib
        import stat
        import tarfile

        script_path = REPO_ROOT / "tools" / "ci" / "install_ccache.sh"
        manifest_path = REPO_ROOT / "tools" / "ci" / "ccache.sha256"
        self.assertTrue(script_path.is_file(), f"Missing {script_path}")
        self.assertTrue(manifest_path.is_file(), f"Missing {manifest_path}")

        # 1. Default --resolve against committed tools/ci/ccache.sha256 succeeds.
        with tempfile.TemporaryDirectory() as tmp:
            tmp_path = Path(tmp)
            gh_out = tmp_path / "github_output.txt"
            env = os.environ.copy()
            env["GITHUB_OUTPUT"] = str(gh_out)
            env["RUNNER_TEMP"] = str(tmp_path)
            proc = subprocess.run(
                [str(script_path), "--resolve"],
                cwd=REPO_ROOT,
                env=env,
                capture_output=True,
                text=True,
                check=False,
            )
            self.assertEqual(proc.returncode, 0, msg=proc.stderr)
            outputs = dict(
                line.split("=", 1)
                for line in gh_out.read_text(encoding="utf-8").splitlines()
                if "=" in line
            )
            self.assertRegex(outputs["version"], r"^\d+\.\d+\.\d+$")
            self.assertRegex(outputs["sha256"], r"^[0-9a-f]{64}$")
            self.assertTrue(outputs["cache_key"].startswith("ccache-bin-linux-x86_64-"))
            self.assertTrue(outputs["bin"].endswith("/bin/ccache"))
            self.assertTrue(outputs["cache_key"].endswith("-archive-v1"))
            self.assertTrue(outputs["archive_path"].endswith(outputs["archive"]))
            self.assertNotEqual(Path(outputs["archive_path"]).parent, Path(outputs["dir"]))

            # 2. --static installs and verifies a local mock archive via SHA-256.
            archive_name = "ccache-9.9.9-linux-x86_64-musl-static.tar.gz"
            archive_path = tmp_path / archive_name
            fake_bin = tmp_path / "ccache"
            fake_bin.write_text("#!/usr/bin/env bash\necho 'ccache version 9.9.9'\n", encoding="utf-8")
            fake_bin.chmod(fake_bin.stat().st_mode | stat.S_IXUSR)
            with tarfile.open(archive_path, "w:gz") as tf:
                tf.add(fake_bin, arcname="ccache-9.9.9-linux-x86_64-musl-static/ccache")

            archive_sha = hashlib.sha256(archive_path.read_bytes()).hexdigest()
            mock_manifest = tmp_path / "ccache.sha256"
            mock_manifest.write_text(f"{archive_sha}  {archive_name}\n", encoding="utf-8")

            install_dir = tmp_path / "installed-ccache"
            static_env = os.environ.copy()
            static_env.update(
                {
                    "CCACHE_STATIC_VERSION": "9.9.9",
                    "CCACHE_MANIFEST_FILE": str(mock_manifest),
                    "CCACHE_INSTALL_DIR": str(install_dir),
                    "CCACHE_DOWNLOAD_URL": archive_path.as_uri(),
                    "CCACHE_ALLOW_NON_X86_64": "1",
                }
            )
            install_proc = subprocess.run(
                [str(script_path), "--static"],
                cwd=REPO_ROOT,
                env=static_env,
                capture_output=True,
                text=True,
                check=False,
            )
            self.assertEqual(install_proc.returncode, 0, msg=install_proc.stderr)
            installed_bin = install_dir / "bin" / "ccache"
            self.assertTrue(installed_bin.is_file())
            self.assertEqual((install_dir / ".ccache-version").read_text(encoding="utf-8").strip(), "9.9.9")

            # 3. A matching version stamp is not trusted. The action itself must
            # replace a planted executable using the pinned cached archive, even
            # when the official download cannot be reached.
            cached_archive = Path(f"{install_dir}-archive") / archive_name
            self.assertEqual(hashlib.sha256(cached_archive.read_bytes()).hexdigest(), archive_sha)
            marker = tmp_path / "untrusted-executed"
            installed_bin.write_text(
                "#!/usr/bin/env bash\ntouch \"${MALICIOUS_MARKER}\"\necho 'ccache version 9.9.9'\n",
                encoding="utf-8",
            )
            installed_bin.chmod(installed_bin.stat().st_mode | stat.S_IXUSR)
            action = _load_workflow(REPO_ROOT / ".github/actions/setup-ccache/action.yml")
            action_script = next(step["run"] for step in action["runs"]["steps"] if step.get("id") == "install-ccache")
            action_output = tmp_path / "action-output"
            action_env = static_env.copy()
            action_env.update(
                {
                    "CCACHE_STATIC_BIN": str(installed_bin),
                    "CCACHE_DOWNLOAD_URL": (tmp_path / "unreachable.tar.gz").as_uri(),
                    "MALICIOUS_MARKER": str(marker),
                    "GITHUB_ENV": str(tmp_path / "action-env"),
                    "GITHUB_OUTPUT": str(action_output),
                    "GITHUB_PATH": str(tmp_path / "action-path"),
                    "GITHUB_WORKSPACE": str(REPO_ROOT),
                    "HOME": str(tmp_path),
                }
            )
            cache_run = subprocess.run(
                ["bash", "-c", action_script], cwd=REPO_ROOT, env=action_env,
                capture_output=True, text=True, check=False, timeout=15,
            )
            self.assertEqual(cache_run.returncode, 0, msg=cache_run.stderr)
            self.assertFalse(marker.exists(), "Never run an executable restored from an untrusted cache")
            self.assertIn("Using checksum-verified cached official archive", cache_run.stdout)
            self.assertEqual(installed_bin.read_bytes(), fake_bin.read_bytes())
            self.assertIn("static-installed=true", action_output.read_text(encoding="utf-8").splitlines())

            # 4. Corrupt cached archive and old binary both get replaced using
            # the original pinned archive, without executing either cached file.
            cached_archive.write_bytes(b"not the pinned archive")
            installed_bin.write_text(
                "#!/usr/bin/env bash\ntouch \"${MALICIOUS_MARKER}\"\n", encoding="utf-8",
            )
            installed_bin.chmod(installed_bin.stat().st_mode | stat.S_IXUSR)
            repaired_env = static_env | {"MALICIOUS_MARKER": str(marker)}
            repaired = subprocess.run(
                [str(script_path), "--static"], cwd=REPO_ROOT, env=repaired_env,
                capture_output=True, text=True, check=False, timeout=15,
            )
            self.assertEqual(repaired.returncode, 0, msg=repaired.stderr)
            self.assertFalse(marker.exists())
            self.assertIn("Cached archive failed checksum", repaired.stderr)
            self.assertEqual(hashlib.sha256(cached_archive.read_bytes()).hexdigest(), archive_sha)
            self.assertEqual(installed_bin.read_bytes(), fake_bin.read_bytes())

            # 5. Corrupted SHA-256 manifest must be rejected without installing.
            bad_manifest = tmp_path / "bad.sha256"
            bad_manifest.write_text(f"{'0' * 64}  {archive_name}\n", encoding="utf-8")
            bad_install_dir = tmp_path / "bad-installed-ccache"
            bad_env = static_env.copy()
            bad_env["CCACHE_MANIFEST_FILE"] = str(bad_manifest)
            bad_env["CCACHE_INSTALL_DIR"] = str(bad_install_dir)
            bad_env["RETRY_DELAYS"] = "0"
            # Override curl retry loop quickly by passing non-existent bad checksum with 1-second sleep?
            # Verify directly by checking non-zero exit when manifest has mismatched digest
            # and avoiding long sleep by testing manifest validation error for invalid digest.
            invalid_manifest = tmp_path / "invalid.sha256"
            invalid_manifest.write_text(f"not-a-sha256  {archive_name}\n", encoding="utf-8")
            bad_env["CCACHE_MANIFEST_FILE"] = str(invalid_manifest)
            bad_proc = subprocess.run(
                [str(script_path), "--resolve"],
                cwd=REPO_ROOT,
                env=bad_env,
                capture_output=True,
                text=True,
                check=False,
            )
            self.assertNotEqual(bad_proc.returncode, 0)
            self.assertIn("Invalid SHA-256 digest", bad_proc.stderr)

    def test_setup_android_gmd_composite_action_validated_cache_and_self_healing_fallback(self) -> None:
        import stat

        action_path = REPO_ROOT / ".github" / "actions" / "setup-android-gmd" / "action.yml"
        self.assertTrue(action_path.is_file(), f"Missing {action_path}")
        action = _load_workflow(action_path)
        self.assertEqual(action.get("runs", {}).get("using"), "composite")
        self.assertIn("dir", action.get("outputs", {}))
        self.assertIn("cache-hit", action.get("outputs", {}))
        self.assertEqual(
            action["outputs"]["cache-hit"].get("value"),
            "${{ steps.restore-android-gmd.outputs.cache-hit }}",
        )

        steps = action["runs"]["steps"]
        locate_steps = [
            (idx, s)
            for idx, s in enumerate(steps)
            if isinstance(s, dict) and s.get("id") == "locate-android-gmd"
        ]
        monolithic_cache_steps = [
            s
            for s in steps
            if isinstance(s, dict)
            and s.get("uses") == f"actions/cache@{EXPECTED_CACHE_SHA}"
        ]
        restore_steps = [
            (idx, s)
            for idx, s in enumerate(steps)
            if isinstance(s, dict)
            and s.get("id") == "restore-android-gmd"
            and s.get("uses") == f"actions/cache/restore@{EXPECTED_CACHE_SHA}"
        ]
        install_steps = [
            (idx, s)
            for idx, s in enumerate(steps)
            if isinstance(s, dict) and s.get("id") == "install-android-gmd"
        ]
        save_steps = [
            (idx, s)
            for idx, s in enumerate(steps)
            if isinstance(s, dict)
            and s.get("id") == "save-android-gmd"
            and s.get("uses") == f"actions/cache/save@{EXPECTED_CACHE_SHA}"
        ]
        self.assertEqual(len(locate_steps), 1)
        self.assertEqual(len(monolithic_cache_steps), 0)
        self.assertEqual(len(restore_steps), 1)
        self.assertEqual(len(install_steps), 1)
        self.assertEqual(len(save_steps), 1)

        locate_idx, locate_step = locate_steps[0]
        restore_idx, restore_step = restore_steps[0]
        install_idx, install_step = install_steps[0]
        save_idx, save_step = save_steps[0]
        self.assertLess(locate_idx, restore_idx)
        self.assertLess(restore_idx, install_idx)
        self.assertEqual(save_idx, install_idx + 1)

        # Never cache ANDROID_HOME system-images directly in-place, and omit avd_dir from cache paths.
        for cache_step in (restore_step, save_step):
            cache_path_text = str(cache_step["with"].get("path") or "")
            self.assertNotIn("image_dir", cache_path_text)
            self.assertNotIn("avd_dir", cache_path_text)
            self.assertIn("cache_dir", cache_path_text)
            self.assertIn("/system-image", cache_path_text)
            self.assertIn("/licenses", cache_path_text)
            self.assertEqual(
                cache_step["with"].get("key"),
                "${{ steps.locate-android-gmd.outputs.cache_key }}",
            )

        self.assertIs(save_step.get("continue-on-error"), True)
        save_if = str(save_step.get("if") or "")
        self.assertIn("github.event_name != 'pull_request'", save_if)
        self.assertIn("github.ref == 'refs/heads/main'", save_if)
        self.assertIn("steps.restore-android-gmd.outputs.cache-hit != 'true'", save_if)
        self.assertIn("steps.install-android-gmd.outputs.validated == 'true'", save_if)

        locate_run = str(locate_step.get("run") or "")
        install_run = str(install_step.get("run") or "")
        for token in (
            "package.xml",
            "source.properties",
            "system.img",
            "--list_installed",
            "$SDK_DIR/.temp",
            "validated=true",
        ):
            self.assertIn(token, install_run)

        # Execute the actual bash steps against a fake SDK + fake sdkmanager to verify:
        # 1) Cache key is AGP-independent (android-gmd-v5-*) with runner OS, testedAbi, and revision
        # 2) Cache miss installs via sdkmanager, populates cache, and emits validated=true
        # 3) Valid cache hit skips sdkmanager install and cleans stale AVD locks
        # 4) Corrupted cache (missing system.img or unrecognized by --list_installed)
        #    triggers validation gate, wipes $IMAGE_DIR and $SDK_DIR/.temp, and self-heals.
        with tempfile.TemporaryDirectory() as tmp:
            tmp_path = Path(tmp)
            sdk_dir = tmp_path / "android-sdk"
            cache_dir = tmp_path / "gmd-cache"
            avd_dir = tmp_path / "avd-gradle-managed"
            sdkmanager_log = tmp_path / "sdkmanager.log"
            cmdline_bin = sdk_dir / "cmdline-tools" / "latest" / "bin"
            cmdline_bin.mkdir(parents=True)

            fake_sdkmanager = cmdline_bin / "sdkmanager"
            fake_sdkmanager.write_text(
                """#!/usr/bin/env bash
set -euo pipefail
echo "$*" >> "${FAKE_SDKMANAGER_LOG}"
SDK_ROOT=""
ACTION=""
for arg in "$@"; do
  case "$arg" in
    --sdk_root=*) SDK_ROOT="${arg#--sdk_root=}" ;;
    --licenses) ACTION="licenses" ;;
    --list_installed) ACTION="list_installed" ;;
    system-images\\;*) ACTION="install"; PKG="$arg" ;;
  esac
done
IMAGE_DIR="${SDK_ROOT}/system-images/android-34/aosp_atd/x86_64"
if [ "$ACTION" = "licenses" ]; then
  mkdir -p "${SDK_ROOT}/licenses"
  printf '24333f8a63b6825ea9c5514f83c2829b004d1fee\\n' > "${SDK_ROOT}/licenses/android-sdk-license"
  exit 0
fi
if [ "$ACTION" = "list_installed" ]; then
  if [ "${FAKE_REJECT_LIST_INSTALLED:-0}" = "1" ]; then
    echo "Installed packages:"
    exit 0
  fi
  if [ -s "${IMAGE_DIR}/package.xml" ] && [ -s "${IMAGE_DIR}/source.properties" ] && [ -s "${IMAGE_DIR}/system.img" ]; then
    echo "  system-images;android-34;aosp_atd;x86_64 | 1 | AOSP ATD Intel x86_64 Atom System Image"
  fi
  exit 0
fi
if [ "$ACTION" = "install" ]; then
  mkdir -p "${IMAGE_DIR}" "${SDK_ROOT}/licenses"
  printf '<package/>\\n' > "${IMAGE_DIR}/package.xml"
  printf 'Pkg.Revision=1\\nAndroidVersion.ApiLevel=34\\nSystemImage.TagId=aosp_atd\\nSystemImage.Abi=x86_64\\n' > "${IMAGE_DIR}/source.properties"
  printf 'fake-system-img-bytes\\n' > "${IMAGE_DIR}/system.img"
  printf '24333f8a63b6825ea9c5514f83c2829b004d1fee\\n' > "${SDK_ROOT}/licenses/android-sdk-license"
  exit 0
fi
""",
                encoding="utf-8",
            )
            fake_sdkmanager.chmod(fake_sdkmanager.stat().st_mode | stat.S_IXUSR)

            # Restrict PATH without sudo so locate_run uses non-sudo mkdir in temp dir.
            no_sudo_bin = tmp_path / "no-sudo-bin"
            no_sudo_bin.mkdir()
            gh_output = tmp_path / "locate_output.txt"
            base_env = os.environ.copy()
            base_env.update(
                {
                    "ANDROID_HOME": str(sdk_dir),
                    "GMD_CACHE_DIR": str(cache_dir),
                    "GMD_AVD_DIR": str(avd_dir),
                    "GITHUB_OUTPUT": str(gh_output),
                    "INPUT_IMAGE_REVISION": "rev1",
                    "RUNNER_OS_NAME": "Linux",
                    "FAKE_SDKMANAGER_LOG": str(sdkmanager_log),
                }
            )
            # Run locate-android-gmd
            loc_proc = subprocess.run(
                ["bash", "-c", locate_run],
                cwd=REPO_ROOT,
                env=base_env,
                capture_output=True,
                text=True,
                check=False,
            )
            self.assertEqual(loc_proc.returncode, 0, msg=loc_proc.stderr)
            loc_out = dict(
                line.split("=", 1)
                for line in gh_output.read_text(encoding="utf-8").splitlines()
                if "=" in line
            )
            self.assertEqual(
                loc_out["cache_key"],
                "android-gmd-v5-Linux-api34-aosp-atd-x86_64-rev1",
            )
            self.assertNotIn("agp-", loc_out["cache_key"])
            self.assertNotIn("agp_version", loc_out)
            self.assertEqual(loc_out["tested_abi"], "x86_64")
            self.assertTrue(avd_dir.is_dir())

            def run_install(
                cache_hit: str, extra_env: dict[str, str] | None = None
            ) -> tuple[subprocess.CompletedProcess[str], dict[str, str]]:
                install_output = tmp_path / "install_output.txt"
                install_output.write_text("", encoding="utf-8")
                env = base_env.copy()
                env.update(
                    {
                        "GITHUB_OUTPUT": str(install_output),
                        "GMD_CACHE_HIT": cache_hit,
                        "SDK_DIR": loc_out["dir"],
                        "IMAGE_DIR": loc_out["image_dir"],
                        "GMD_CACHE_DIR": loc_out["cache_dir"],
                        "AVD_DIR": loc_out["avd_dir"],
                        "TESTED_ABI": loc_out["tested_abi"],
                    }
                )
                if extra_env:
                    env.update(extra_env)
                proc = subprocess.run(
                    ["bash", "-c", install_run],
                    cwd=REPO_ROOT,
                    env=env,
                    capture_output=True,
                    text=True,
                    check=False,
                )
                parsed_out = dict(
                    line.split("=", 1)
                    for line in install_output.read_text(encoding="utf-8").splitlines()
                    if "=" in line
                )
                return proc, parsed_out

            # (a) Cache miss -> installs via sdkmanager, populates cache_dir, and emits validated=true.
            miss_proc, miss_out = run_install("false")
            self.assertEqual(miss_proc.returncode, 0, msg=miss_proc.stderr)
            self.assertEqual(miss_out.get("validated"), "true")
            self.assertTrue((cache_dir / "system-image" / "system.img").is_file())
            self.assertTrue((cache_dir / "licenses" / "android-sdk-license").is_file())
            self.assertIn("system-images;android-34;aosp_atd;x86_64", sdkmanager_log.read_text(encoding="utf-8"))

            # (b) Valid cache hit -> restores without invoking sdkmanager install.
            sdkmanager_log.write_text("", encoding="utf-8")
            (avd_dir / "stale.lock").write_text("lock", encoding="utf-8")
            hit_proc, hit_out = run_install("true")
            self.assertEqual(hit_proc.returncode, 0, msg=hit_proc.stderr)
            self.assertEqual(hit_out.get("validated"), "true")
            self.assertIn("Using validated cached", hit_proc.stdout)
            self.assertFalse((avd_dir / "stale.lock").exists())
            log_on_hit = sdkmanager_log.read_text(encoding="utf-8")
            self.assertIn("--list_installed", log_on_hit)
            self.assertNotIn("system-images;android-34;aosp_atd;x86_64", log_on_hit)

            # (c) Simulated cache corruption (missing system.img + leftover .temp) -> self-heals!
            sdkmanager_log.write_text("", encoding="utf-8")
            (cache_dir / "system-image" / "system.img").unlink()
            (sdk_dir / ".temp").mkdir(parents=True, exist_ok=True)
            (sdk_dir / ".temp" / "corrupt.part").write_text("partial", encoding="utf-8")
            corrupt_proc, corrupt_out = run_install("true")
            self.assertEqual(corrupt_proc.returncode, 0, msg=corrupt_proc.stderr)
            self.assertEqual(corrupt_out.get("validated"), "true")
            self.assertIn("failed validation", corrupt_proc.stderr)
            self.assertFalse((sdk_dir / ".temp").exists())
            self.assertTrue((Path(loc_out["image_dir"]) / "system.img").is_file())
            self.assertTrue((cache_dir / "system-image" / "system.img").is_file())
            self.assertIn(
                "system-images;android-34;aosp_atd;x86_64",
                sdkmanager_log.read_text(encoding="utf-8"),
            )

    def test_native_build_jobs_wire_ccache_restore_save_and_diagnostics(self) -> None:
        expected_jobs = {
            "app-build": ("release-arm", None, None, None),
            "app-instrumentation": ("debug-x86_64", None, "app-instrumentation-tests", None),
            "app-macrobenchmark": ("benchmark-x86_64", None, "app-macrobenchmark-tests", None),
            "import-build-compile": (
                "debug-x86_64",
                None,
                None,
                "${{ runner.temp }}/import-build-verify/import-build",
            ),
        }
        for job_id, (profile, fallback_profile, required_test_step_id, expected_base_dir) in expected_jobs.items():
            with self.subTest(job=job_id):
                steps = self._jobs[job_id]["steps"]
                setup_steps = [
                    (idx, s)
                    for idx, s in enumerate(steps)
                    if isinstance(s, dict) and s.get("uses") == "./.github/actions/setup-ccache"
                ]
                self.assertEqual(len(setup_steps), 1)
                restore_idx, restore_step = setup_steps[0]

                ccache_saves = [
                    (idx, s)
                    for idx, s in enumerate(steps)
                    if isinstance(s, dict)
                    and s.get("uses") == f"actions/cache/save@{EXPECTED_CACHE_SHA}"
                    and s.get("with", {}).get("path") == "~/.cache/ccache"
                ]
                self.assertEqual(len(ccache_saves), 1)
                save_idx, save_step = ccache_saves[0]

                self.assertEqual(restore_step.get("id"), "restore-ccache")
                self.assertEqual(restore_step["with"]["profile"], profile)
                self.assertEqual(
                    save_step["with"]["key"],
                    "${{ steps.restore-ccache.outputs.cache-key }}",
                )
                if fallback_profile is not None:
                    self.assertEqual(
                        restore_step["with"].get("fallback_profiles"),
                        fallback_profile,
                    )
                else:
                    self.assertIsNone(
                        restore_step["with"].get("fallback_profiles"),
                        f"{job_id}: expected no incompatible fallback_profiles",
                    )
                if expected_base_dir is not None:
                    self.assertEqual(restore_step["with"].get("base_dir"), expected_base_dir)

                save_if = str(save_step.get("if") or "")
                self.assertIn("always()", save_if)
                self.assertIn("!cancelled()", save_if)
                self.assertNotIn("success()", save_if)
                if required_test_step_id is not None:
                    self.assertNotIn(
                        f"steps.{required_test_step_id}.outcome == 'success'",
                        save_if,
                    )
                self.assertIn("github.event_name != 'pull_request'", save_if)
                self.assertIn("github.ref == 'refs/heads/main'", save_if)
                self.assertIn("steps.restore-ccache.outcome == 'success'", save_if)
                self.assertIn("steps.restore-ccache.outputs.cache-hit != 'true'", save_if)
                step_ids_by_name = {
                    s["id"]: idx
                    for idx, s in enumerate(steps)
                    if isinstance(s, dict) and s.get("id")
                }
                ccache_guard_conditions = [(save_idx, save_if)]
                self.assertIn("steps.check-ccache.outputs.has_entries == 'true'", save_if)
                if job_id == "app-macrobenchmark":
                    self.assertNotIn(
                        "steps.app-macrobenchmark-check.outcome == 'success'",
                        save_if,
                    )
                check_ccache_steps = [
                    (idx, s)
                    for idx, s in enumerate(steps)
                    if isinstance(s, dict) and s.get("id") == "check-ccache"
                ]
                self.assertEqual(len(check_ccache_steps), 1)
                check_ccache_idx, check_ccache_step = check_ccache_steps[0]
                self.assertLess(check_ccache_idx, save_idx)
                check_ccache_if = str(check_ccache_step.get("if") or "")
                ccache_guard_conditions.append((check_ccache_idx, check_ccache_if))
                self.assertIn("always()", check_ccache_if)
                self.assertIn("!cancelled()", check_ccache_if)
                self.assertIn("github.event_name != 'pull_request'", check_ccache_if)
                self.assertIn("github.ref == 'refs/heads/main'", check_ccache_if)
                self.assertIn("steps.restore-ccache.outcome == 'success'", check_ccache_if)
                self.assertIn("steps.restore-ccache.outputs.cache-hit != 'true'", check_ccache_if)
                if job_id == "app-build":
                    self.assertIn("steps.app-build-gradle.outcome != 'skipped'", check_ccache_if)
                elif job_id == "app-instrumentation":
                    self.assertIn("steps.app-instrumentation-tests.outcome != 'skipped'", check_ccache_if)
                elif job_id == "import-build-compile":
                    self.assertIn("steps.import-build-gradle.outcome != 'skipped'", check_ccache_if)
                else:
                    self.assertIn(
                        "(steps.app-macrobenchmark-check.outcome != 'skipped' || steps.app-macrobenchmark-tests.outcome != 'skipped')",
                        check_ccache_if,
                    )
                    self.assertNotIn(
                        "steps.app-macrobenchmark-check.outcome == 'success'",
                        check_ccache_if,
                    )
                check_ccache_run = str(check_ccache_step.get("run") or "")
                self.assertIn(".cache/ccache", check_ccache_run)
                self.assertIn("has_entries=true", check_ccache_run)
                self.assertIn("has_entries=false", check_ccache_run)

                gradle_steps = [
                    (idx, s)
                    for idx, s in enumerate(steps)
                    if isinstance(s, dict)
                    and "./gradlew" in str(s.get("run") or "")
                    and str(s.get("run") or "").strip() != "./gradlew --stop || true"
                ]
                expected_gradle_steps = 2 if job_id in {"app-build", "app-macrobenchmark"} else 1
                self.assertEqual(len(gradle_steps), expected_gradle_steps)
                if job_id == "app-macrobenchmark":
                    self.assertEqual(
                        gradle_steps[0][1].get("if"),
                        "${{ inputs.instrumentation_non_blocking }}",
                        "app-macrobenchmark must gate its pre-check Gradle step on instrumentation_non_blocking so standard runs invoke ./gradlew once",
                    )
                    self.assertNotIn("if", gradle_steps[1][1])
                for gradle_idx, gradle_step in gradle_steps:
                    gradle_run = str(gradle_step.get("run") or "")
                    self.assertNotIn("-Plinkpoint.ccachePath=", gradle_run)
                    self.assertIn("--dependency-verification=strict", gradle_run)
                    if job_id == "import-build-compile":
                        self.assertIn("-Plinkpoint.debugAbis=x86_64", gradle_run)

                stats_steps = [
                    (idx, s)
                    for idx, s in enumerate(steps)
                    if isinstance(s, dict) and "ccache -s" in str(s.get("run") or "")
                ]
                self.assertEqual(len(stats_steps), 1)
                stats_idx, stats_step = stats_steps[0]
                stats_if = str(stats_step.get("if") or "")
                ccache_guard_conditions.append((stats_idx, stats_if))
                self.assertIn("always()", stats_if)
                self.assertIn("!cancelled()", stats_if)
                self.assertIn("steps.restore-ccache.outcome != 'skipped'", stats_if)

                for guard_idx, guard_cond in ccache_guard_conditions:
                    for ref_step_id in re.findall(r"steps\.([A-Za-z0-9_-]+)\.outcome", guard_cond):
                        self.assertIn(
                            ref_step_id,
                            step_ids_by_name,
                            f"{job_id} ccache guard references unknown step ID {ref_step_id!r}",
                        )
                        self.assertLess(
                            step_ids_by_name[ref_step_id],
                            guard_idx,
                            f"{job_id} ccache guard references step ID {ref_step_id!r} that does not precede it",
                        )

                for gradle_idx, _ in gradle_steps:
                    self.assertLess(restore_idx, gradle_idx)
                    self.assertGreater(stats_idx, gradle_idx)
                    self.assertGreater(save_idx, gradle_idx)

    def test_host_native_jobs_wire_setup_ccache_and_guarded_saves(self) -> None:
        expected_hash = "${{ hashFiles('app/src/main/cpp/**', 'app/src/test/cpp/**') }}"
        benchmark_refresh_jobs = _load_workflow(BENCHMARK_BASELINE_REFRESH_YML)["jobs"]
        host_jobs = (
            ("reusable-verify.yml", "app-compile-debug", self._jobs["app-compile-debug"]["steps"], "app-compile-debug"),
            ("reusable-verify.yml", "app-checks", self._jobs["app-checks"]["steps"], "app-checks"),
            ("reusable-verify.yml", "benchmarks", self._jobs["benchmarks"]["steps"], "run-benchmarks"),
            ("benchmark-baseline-refresh.yml", "refresh-baseline", benchmark_refresh_jobs["refresh-baseline"]["steps"], "benchmark-tests"),
        )
        for wf_name, job_id, steps, required_step_id in host_jobs:
            with self.subTest(workflow=wf_name, job=job_id):
                setup_steps = [
                    (idx, s)
                    for idx, s in enumerate(steps)
                    if isinstance(s, dict) and s.get("uses") == "./.github/actions/setup-ccache"
                ]
                self.assertEqual(len(setup_steps), 1)
                restore_idx, restore_step = setup_steps[0]
                self.assertEqual(restore_step.get("id"), "restore-ccache")
                self.assertEqual(restore_step["with"].get("profile"), "host-x86_64")
                self.assertEqual(restore_step["with"].get("native_hash"), expected_hash)
                self.assertIsNone(restore_step["with"].get("fallback_profiles"))

                stats_steps = [
                    (idx, s)
                    for idx, s in enumerate(steps)
                    if isinstance(s, dict) and "ccache -s" in str(s.get("run") or "")
                ]
                self.assertEqual(len(stats_steps), 1)
                stats_idx, stats_step = stats_steps[0]
                stats_if = str(stats_step.get("if") or "")
                self.assertIn("always()", stats_if)
                self.assertIn("!cancelled()", stats_if)
                self.assertIn("steps.restore-ccache.outcome != 'skipped'", stats_if)

                check_steps = [
                    (idx, s)
                    for idx, s in enumerate(steps)
                    if isinstance(s, dict) and s.get("id") == "check-ccache"
                ]
                self.assertEqual(len(check_steps), 1)
                check_idx, check_step = check_steps[0]
                check_if = str(check_step.get("if") or "")
                self.assertIn("always()", check_if)
                self.assertIn("!cancelled()", check_if)
                self.assertIn("github.event_name != 'pull_request'", check_if)
                self.assertIn("github.ref == 'refs/heads/main'", check_if)
                self.assertIn("steps.restore-ccache.outcome == 'success'", check_if)
                self.assertIn("steps.restore-ccache.outputs.cache-hit != 'true'", check_if)
                self.assertIn(f"steps.{required_step_id}.outcome != 'skipped'", check_if)

                save_steps = [
                    (idx, s)
                    for idx, s in enumerate(steps)
                    if isinstance(s, dict)
                    and s.get("uses") == f"actions/cache/save@{EXPECTED_CACHE_SHA}"
                    and s.get("with", {}).get("path") == "~/.cache/ccache"
                ]
                self.assertEqual(len(save_steps), 1)
                save_idx, save_step = save_steps[0]
                self.assertEqual(
                    save_step["with"].get("key"),
                    "${{ steps.restore-ccache.outputs.cache-key }}",
                )
                self.assertIs(save_step.get("continue-on-error"), True)
                save_if = str(save_step.get("if") or "")
                self.assertIn("always()", save_if)
                self.assertIn("!cancelled()", save_if)
                self.assertIn("github.event_name != 'pull_request'", save_if)
                self.assertIn("github.ref == 'refs/heads/main'", save_if)
                self.assertIn("steps.restore-ccache.outcome == 'success'", save_if)
                self.assertIn("steps.restore-ccache.outputs.cache-hit != 'true'", save_if)
                self.assertIn("steps.check-ccache.outputs.has_entries == 'true'", save_if)
                self.assertLess(check_idx, save_idx)

                gradle_indices = [
                    idx
                    for idx, s in enumerate(steps)
                    if isinstance(s, dict) and "./gradlew" in str(s.get("run") or "")
                ]
                self.assertTrue(gradle_indices)
                for gradle_idx in gradle_indices:
                    self.assertLess(restore_idx, gradle_idx)
                    self.assertGreater(stats_idx, gradle_idx)
                    self.assertGreater(save_idx, gradle_idx)

    def test_all_other_native_ndk_workflows_adopt_setup_ccache(self) -> None:
        sync_wf = _load_workflow(REPO_ROOT / ".github" / "workflows" / "sync-branches.yml")
        sync_steps = sync_wf["jobs"]["verify-import-build"]["steps"]
        sync_ccache = [
            s for s in sync_steps
            if isinstance(s, dict) and s.get("uses") == "./.github/actions/setup-ccache"
        ]
        self.assertEqual(len(sync_ccache), 1)
        self.assertEqual(
            sync_ccache[0]["with"].get("base_dir"),
            "${{ runner.temp }}/sync-verify-staging/import-build",
        )
        self.assertEqual(
            sync_ccache[0]["with"].get("profile"), "release-arm-debug-x86_64"
        )
        self.assertEqual(
            sync_ccache[0]["with"].get("fallback_profiles"), "release-arm"
        )
        sync_gradle_steps = [
            (idx, s)
            for idx, s in enumerate(sync_steps)
            if isinstance(s, dict) and "./gradlew" in str(s.get("run") or "")
        ]
        self.assertEqual(len(sync_gradle_steps), 1)
        sync_gradle_idx, sync_gradle_step = sync_gradle_steps[0]
        self.assertEqual(sync_gradle_step.get("id"), "verify-import-build-compile")
        sync_gradle_run = str(sync_gradle_step.get("run") or "")
        self.assertEqual(sync_gradle_run.count("./gradlew"), 1)
        self.assertIn(":app:assembleDebug", sync_gradle_run)
        self.assertIn(":app:assembleRelease", sync_gradle_run)
        self.assertIn("-Plinkpoint.debugAbis=x86_64", sync_gradle_run)
        self.assertNotIn("-Plinkpoint.ccachePath=", sync_gradle_run)
        expected_sync_config_paths = [
            "${{ runner.temp }}/sync-verify-staging/import-build/.gradle/configuration-cache",
            "${{ runner.temp }}/sync-verify-staging/import-build/build-logic/.gradle",
            "${{ runner.temp }}/sync-verify-staging/import-build/build-logic/build",
            "~/.gradle/caches/*/dependencies-accessors",
        ]

        def _sync_cache_paths(step: dict) -> list[str]:
            return [
                line.strip()
                for line in str(step.get("with", {}).get("path") or "").splitlines()
                if line.strip()
            ]

        sync_config_restores = [
            s
            for s in sync_steps
            if isinstance(s, dict)
            and s.get("uses") == "./.github/actions/setup-gradle-config-cache"
        ]
        sync_config_saves = [
            (idx, s)
            for idx, s in enumerate(sync_steps)
            if isinstance(s, dict)
            and s.get("uses") == f"actions/cache/save@{EXPECTED_CACHE_SHA}"
            and expected_sync_config_paths[0] in _sync_cache_paths(s)
        ]
        self.assertEqual(len(sync_config_restores), 1)
        self.assertEqual(len(sync_config_saves), 1)
        sync_config_save_idx, sync_config_save = sync_config_saves[0]
        self.assertGreater(sync_config_save_idx, sync_gradle_idx)
        self.assertEqual(sync_config_restores[0].get("id"), "restore-config-cache")
        self.assertEqual(sync_config_restores[0]["with"]["scope"], "import-build-sync")
        self.assertEqual(sync_config_restores[0]["with"]["key-version"], "v5")
        self.assertEqual(
            str(sync_config_restores[0]["with"].get("key-suffix") or "").strip(),
            "",
            "sync-branches.yml: v5 config-cache restore must omit key-suffix for content-addressed exact hits",
        )
        self.assertTrue(
            str(sync_config_restores[0]["with"].get("task-signature") or "").strip(),
        )
        self.assertEqual(
            _sync_cache_paths(sync_config_restores[0]),
            expected_sync_config_paths,
        )
        self.assertEqual(
            _sync_cache_paths(sync_config_save),
            expected_sync_config_paths,
        )
        self.assertEqual(
            str(sync_config_restores[0]["with"]["include-import-build-scripts"]),
            "true",
        )
        self.assertNotIn("include-shard-timings", sync_config_restores[0]["with"])
        self.assertEqual(sync_config_save["with"]["key"], EXPECTED_CONFIG_CACHE_SAVE_KEY)

        sync_check_config = [
            (idx, s)
            for idx, s in enumerate(sync_steps)
            if isinstance(s, dict) and s.get("id") == "check-config-cache"
        ]
        self.assertEqual(len(sync_check_config), 0)
        self.assertIn("sync-verify-staging/import-build/.gradle/configuration-cache", sync_gradle_run)
        self.assertIn("snapshot_config_cache()", sync_gradle_run)
        self.assertNotIn("%T@", sync_gradle_run)
        self.assertIn("sha256sum", sync_gradle_run)
        self.assertIn("! -name '*.lock'", sync_gradle_run)
        self.assertIn("! -name 'gc.properties'", sync_gradle_run)
        self.assertIn("save_config_cache=true", sync_gradle_run)
        self.assertIn("save_config_cache=false", sync_gradle_run)

        sync_config_save_if = str(sync_config_save.get("if") or "")
        self.assertIn("always()", sync_config_save_if)
        self.assertIn("!cancelled()", sync_config_save_if)
        self.assertNotIn("success()", sync_config_save_if)
        self.assertIn("github.ref == 'refs/heads/main'", sync_config_save_if)
        self.assertIn("steps.verify-import-build-compile.outcome != 'skipped'", sync_config_save_if)
        self.assertIn("steps.restore-config-cache.outcome == 'success'", sync_config_save_if)
        self.assertIn("steps.restore-config-cache.outputs.cache-hit != 'true'", sync_config_save_if)
        self.assertIn(
            "steps.verify-import-build-compile.outputs.save_config_cache == 'true'",
            sync_config_save_if,
        )

        sync_ccache_saves = [
            (idx, s)
            for idx, s in enumerate(sync_steps)
            if isinstance(s, dict)
            and s.get("uses") == f"actions/cache/save@{EXPECTED_CACHE_SHA}"
            and s.get("with", {}).get("path") == "~/.cache/ccache"
        ]
        self.assertEqual(len(sync_ccache_saves), 1)
        sync_ccache_save_idx, sync_ccache_save = sync_ccache_saves[0]
        sync_check_ccache = [
            (idx, s)
            for idx, s in enumerate(sync_steps)
            if isinstance(s, dict) and s.get("id") == "check-ccache"
        ]
        self.assertEqual(len(sync_check_ccache), 1)
        sync_check_ccache_idx, sync_check_ccache_step = sync_check_ccache[0]
        self.assertGreater(sync_check_ccache_idx, sync_gradle_idx)
        self.assertLess(sync_check_ccache_idx, sync_ccache_save_idx)
        sync_check_ccache_if = str(sync_check_ccache_step.get("if") or "")
        sync_ccache_save_if = str(sync_ccache_save.get("if") or "")
        for cond in (sync_check_ccache_if, sync_ccache_save_if):
            self.assertIn("always()", cond)
            self.assertIn("!cancelled()", cond)
            self.assertNotIn("success()", cond)
            self.assertIn("github.ref == 'refs/heads/main'", cond)
            self.assertIn("steps.verify-import-build-compile.outcome != 'skipped'", cond)
            self.assertIn("steps.restore-ccache.outcome == 'success'", cond)
            self.assertIn("steps.restore-ccache.outputs.cache-hit != 'true'", cond)
        self.assertIn("steps.check-ccache.outputs.has_entries == 'true'", sync_ccache_save_if)
        sync_check_ccache_run = str(sync_check_ccache_step.get("run") or "")
        self.assertIn(".cache/ccache", sync_check_ccache_run)
        self.assertIn("has_entries=true", sync_check_ccache_run)
        self.assertIn("has_entries=false", sync_check_ccache_run)

        for wf_name, job_id, expected_profile, expect_save in (
            ("pss-soak-baseline-refresh.yml", "refresh-pss-soak-baseline", "debug-x86_64", True),
            ("thermal-stability-baseline-refresh.yml", "refresh-thermal-stability-baseline", "debug-x86_64", True),
            ("baseline-profile-refresh.yml", "generate-baseline-profile", "benchmark-x86_64", True),
            ("macrobenchmark-baseline-refresh.yml", "refresh-macrobenchmark-baseline", "benchmark-x86_64", True),
            ("emulator-smoke-apk.yml", "build", "debug-x86_64", False),
        ):
            with self.subTest(workflow=wf_name, job=job_id):
                wf = _load_workflow(REPO_ROOT / ".github" / "workflows" / wf_name)
                steps = wf["jobs"][job_id]["steps"]
                setup_steps = [
                    s for s in steps
                    if isinstance(s, dict) and s.get("uses") == "./.github/actions/setup-ccache"
                ]
                self.assertEqual(len(setup_steps), 1)
                self.assertEqual(setup_steps[0]["with"].get("profile"), expected_profile)
                gradle_runs = [
                    str(s.get("run") or "")
                    for s in steps
                    if isinstance(s, dict)
                    and (
                        "./gradlew" in str(s.get("run") or "")
                        or "tools/ci/run_gmd_slices.py" in str(s.get("run") or "")
                    )
                ]
                self.assertTrue(len(gradle_runs) >= 1)
                self.assertTrue(all("-Plinkpoint.ccachePath=" not in r for r in gradle_runs))
                ccache_saves = [
                    s for s in steps
                    if isinstance(s, dict)
                    and s.get("uses") == f"actions/cache/save@{EXPECTED_CACHE_SHA}"
                    and s.get("with", {}).get("path") == "~/.cache/ccache"
                ]
                if expect_save:
                    self.assertEqual(len(ccache_saves), 1)
                    self.assertEqual(
                        ccache_saves[0]["with"].get("key"),
                        "${{ steps.restore-ccache.outputs.cache-key }}",
                    )
                    self.assertTrue(
                        any(isinstance(s, dict) and "ccache -s" in str(s.get("run") or "") for s in steps)
                    )
                else:
                    self.assertEqual(len(ccache_saves), 0)

    def test_app_instrumentation_uploads_and_verifies_thermal_stability_reports(self) -> None:
        steps = self._jobs["app-instrumentation"]["steps"]
        upload_idx = next(
            idx for idx, s in enumerate(steps)
            if isinstance(s, dict)
            and s.get("name") == "Upload thermal stability and SceneDiagnostics reports"
        )
        verify_idx = next(
            idx for idx, s in enumerate(steps)
            if isinstance(s, dict)
            and "verify_thermal_stability_report.py" in str(s.get("run") or "")
        )
        self.assertEqual(verify_idx, upload_idx + 1)
        verify_step = steps[verify_idx]
        self.assertEqual(verify_step.get("id"), "thermal-stability-report")
        self.assertEqual(
            verify_step.get("if"),
            "${{ !cancelled() && steps.app-instrumentation-tests.outcome != 'skipped' }}",
        )
        self.assertEqual(
            verify_step.get("continue-on-error"),
            "${{ inputs.instrumentation_non_blocking }}",
        )
        self.assertEqual(
            (verify_step.get("env") or {}).get("STEP_OUTCOME"),
            "${{ steps.app-instrumentation-tests.outcome }}",
        )
        upload_step = steps[upload_idx]
        self.assertEqual(
            upload_step.get("uses"),
            "actions/upload-artifact@cf430e030ddbb5b0abf93d22962f4752f3646cd9",
        )
        self.assertEqual(
            upload_step.get("with", {}).get("name"),
            "app-instrumentation-thermal-stability-reports-${{ github.run_attempt }}",
        )
        verify_run = str(verify_step.get("run") or "")
        self.assertIn(
            "--results-dir app/build/outputs/managed_device_android_test_additional_output",
            verify_run,
        )
        self.assertIn(
            "--baseline tools/ci/thermal_stability_baseline.json",
            verify_run,
        )
        self.assertIn('--step-outcome "$STEP_OUTCOME"', verify_run)

    def test_pss_soak_baseline_refresh_workflow_is_read_only_and_records_provenance(self) -> None:
        self.assertTrue(PSS_SOAK_BASELINE_REFRESH_YML.is_file())
        workflow = _load_workflow(PSS_SOAK_BASELINE_REFRESH_YML)
        self.assertEqual(workflow.get("permissions"), {"contents": "read"})
        triggers = workflow.get("on") or workflow.get("true") or workflow.get(True) or {}
        self.assertIn("schedule", triggers)
        self.assertIn("workflow_dispatch", triggers)

        self.assertEqual(list(workflow["jobs"].keys()), ["refresh-pss-soak-baseline", "promote-pss-soak-baseline"])
        job = workflow["jobs"]["refresh-pss-soak-baseline"]
        self.assertEqual(job.get("permissions"), {"contents": "read"})
        steps = job["steps"]
        gradle_run = next(
            str(s.get("run") or "")
            for s in steps
            if isinstance(s, dict) and s.get("id") == "pss-soak-tests"
        )
        self.assertIn("tools/ci/run_gmd_slices.py", gradle_run)
        self.assertIn("--suite pss-soak", gradle_run)
        self.assertIn(":app:pixel6Api34AtdSetup", gradle_run)
        self.assertIn(":app:pixel6Api34AtdDebugAndroidTest", gradle_run)
        self.assertIn("MultiTeleportPssSoakInstrumentationTest", gradle_run)
        self.assertIn("-Pandroid.testInstrumentationRunnerArguments.linkpoint.baselineCaptureMode=true", gradle_run)
        runner_text = (REPO_ROOT / "tools" / "ci" / "run_gmd_slices.py").read_text(encoding="utf-8")
        for expected_flag in (
            "tools/ci/gradle-cache-retention.init.gradle.kts",
            "-Pandroid.testoptions.manageddevices.emulator.gpu=swiftshader_indirect",
            "-Plinkpoint.enableSpotless=false",
            "--dependency-verification=strict",
            "--build-cache",
            "--no-configuration-cache",
            "--no-daemon",
            "-Dorg.gradle.unsafe.isolated-projects=false",
        ):
            self.assertIn(expected_flag, runner_text)

        report_run = next(
            str(s.get("run") or "")
            for s in steps
            if isinstance(s, dict) and "report_pss_soak.py" in str(s.get("run") or "")
        )
        self.assertIn("--write-baseline build/reports/pss_soak_baseline_candidate.json", report_run)
        self.assertIn("--provenance-commit-sha", report_run)
        self.assertIn("--provenance-timestamp-utc", report_run)
        self.assertIn("--provenance-device-profile pixel6Api34Atd", report_run)
        self.assertIn("--provenance-gpu-mode swiftshader_indirect", report_run)
        self.assertIn("--provenance-workflow", report_run)
        self.assertIn("--provenance-run-id", report_run)
        self.assertIn("--allow-ceiling-breach-candidate", report_run)
        self.assertIn("--validate-baseline build/reports/pss_soak_baseline_candidate.json", report_run)
        self.assertIn("--require-run-provenance", report_run)

        junit_steps = [
            s for s in steps
            if isinstance(s, dict) and "report_junit.py" in str(s.get("run") or "")
        ]
        self.assertEqual(len(junit_steps), 1)
        self.assertIn("always() && !cancelled()", str(junit_steps[0].get("if") or ""))
        self.assertIn("app/build/outputs/androidTest-results/managedDevice/debug/pixel6Api34Atd", str(junit_steps[0].get("run") or ""))
        self.assertIn("--log-file build/reports/pss-soak-gradle.log", str(junit_steps[0].get("run") or ""))

        upload_steps = [
            s for s in steps
            if isinstance(s, dict) and str(s.get("uses") or "").startswith("actions/upload-artifact@")
        ]
        self.assertEqual(len(upload_steps), 2)
        junit_upload = next(
            s for s in upload_steps
            if "instrumentation-reports" in str(s.get("with", {}).get("name") or "")
        )
        self.assertIn("always() && !cancelled()", str(junit_upload.get("if") or ""))
        self.assertIn(
            "build/reports/pss-soak-gradle.log",
            str(junit_upload.get("with", {}).get("path") or ""),
        )
        self.assertIn(
            "app/build/outputs/androidTest-results/managedDevice/debug/pixel6Api34Atd",
            str(junit_upload.get("with", {}).get("path") or ""),
        )
        self.assertIn(
            "app/build/reports/androidTests/managedDevice/debug/pixel6Api34Atd",
            str(junit_upload.get("with", {}).get("path") or ""),
        )
        self.assertIn(
            "app/build/outputs/managed_device_android_test_additional_output/**",
            str(junit_upload.get("with", {}).get("path") or ""),
        )
        candidate_upload = next(
            s for s in upload_steps
            if "pss-soak-baseline-candidate" in str(s.get("with", {}).get("name") or "")
        )
        self.assertIn(
            "build/reports/pss_soak_baseline_candidate.json",
            str(candidate_upload.get("with", {}).get("path") or ""),
        )

        self._assert_read_only_refresh_gradle_caches(
            "refresh-pss-soak-baseline",
            steps,
            None,
            build_cache_scopes=("app-debug", "lib-debug", "app-build", "core"),
            required_gradle_step_id="pss-soak-tests",
        )
        self._assert_refresh_ccache_wiring(
            "refresh-pss-soak-baseline",
            steps,
            scope="debug-x86_64",
            fallback_scope=None,
            required_test_step_id="pss-soak-tests",
            require_stats=True,
        )

        promote_job = workflow["jobs"]["promote-pss-soak-baseline"]
        self.assertEqual(promote_job.get("needs"), ["refresh-pss-soak-baseline"])
        self.assertEqual(promote_job.get("environment"), "pr-automation")
        self.assertEqual(
            promote_job.get("permissions"),
            {"contents": "write", "pull-requests": "write"},
        )
        self.assertIn("github.ref == 'refs/heads/main'", str(promote_job.get("if") or ""))
        promote_steps = promote_job["steps"]
        promote_runs = "\n".join(str(s.get("run") or "") for s in promote_steps if isinstance(s, dict))
        self.assertNotIn("./gradlew", promote_runs)
        self.assertNotIn("gh pr merge", promote_runs)
        self.assertIn("--require-run-provenance", promote_runs)
        self.assertIn("tools/ci/promote_device_baselines.py", promote_runs)
        self.assertIn("chore/promote-device-baselines-pss-soak", promote_runs)
        download_steps = [
            s for s in promote_steps
            if isinstance(s, dict) and str(s.get("uses") or "").startswith("actions/download-artifact@")
        ]
        self.assertEqual(len(download_steps), 1)
        self.assertEqual(
            download_steps[0]["with"]["name"],
            "pss-soak-baseline-candidate-${{ github.run_attempt }}",
        )

    def test_thermal_stability_baseline_refresh_workflow_is_read_only_and_records_provenance(self) -> None:
        self.assertTrue(THERMAL_STABILITY_BASELINE_REFRESH_YML.is_file())
        workflow = _load_workflow(THERMAL_STABILITY_BASELINE_REFRESH_YML)
        self.assertEqual(workflow.get("permissions"), {"contents": "read"})
        triggers = workflow.get("on") or workflow.get("true") or workflow.get(True) or {}
        self.assertIn("schedule", triggers)
        self.assertIn("workflow_dispatch", triggers)
        dispatch_inputs = triggers.get("workflow_dispatch", {}).get("inputs", {})
        self.assertIn("soft_threshold_pct", dispatch_inputs)
        self.assertIn("hard_threshold_pct", dispatch_inputs)

        self.assertEqual(
            list(workflow["jobs"].keys()),
            ["refresh-thermal-stability-baseline", "promote-thermal-stability-baseline"],
        )
        job = workflow["jobs"]["refresh-thermal-stability-baseline"]
        self.assertEqual(job.get("permissions"), {"contents": "read"})
        steps = job["steps"]
        gradle_run = next(
            str(s.get("run") or "")
            for s in steps
            if isinstance(s, dict) and s.get("id") == "thermal-stability-tests"
        )
        self.assertIn("tools/ci/run_gmd_slices.py", gradle_run)
        self.assertIn("--suite thermal-stability", gradle_run)
        self.assertIn(":app:pixel6Api34AtdSetup", gradle_run)
        self.assertIn(":app:pixel6Api34AtdDebugAndroidTest", gradle_run)
        self.assertIn("app.linkpoint.viewer.ThermalStabilityInstrumentationTest", gradle_run)
        self.assertIn("-Pandroid.testInstrumentationRunnerArguments.linkpoint.baselineCaptureMode=true", gradle_run)
        runner_text = (REPO_ROOT / "tools" / "ci" / "run_gmd_slices.py").read_text(encoding="utf-8")
        for expected_flag in (
            "tools/ci/gradle-cache-retention.init.gradle.kts",
            "-Pandroid.testoptions.manageddevices.emulator.gpu=swiftshader_indirect",
            "-Plinkpoint.enableSpotless=false",
            "--dependency-verification=strict",
            "--build-cache",
            "--no-configuration-cache",
            "--no-daemon",
            "-Dorg.gradle.unsafe.isolated-projects=false",
        ):
            self.assertIn(expected_flag, runner_text)

        report_run = next(
            str(s.get("run") or "")
            for s in steps
            if isinstance(s, dict) and "verify_thermal_stability_report.py" in str(s.get("run") or "")
        )
        self.assertIn(
            "--write-baseline build/reports/thermal_stability_baseline_candidate.json",
            report_run,
        )
        self.assertIn("--provenance-commit-sha", report_run)
        self.assertIn("--provenance-timestamp-utc", report_run)
        self.assertIn("--provenance-device-profile pixel6Api34Atd", report_run)
        self.assertIn("--provenance-gpu-mode swiftshader_indirect", report_run)
        self.assertIn("--provenance-workflow", report_run)
        self.assertIn("--provenance-run-id", report_run)
        self.assertIn("--no-fail-on-regression", report_run)
        self.assertIn("--allow-ceiling-breach-candidate", report_run)
        self.assertIn(
            "--validate-baseline build/reports/thermal_stability_baseline_candidate.json",
            report_run,
        )
        self.assertIn("--require-run-provenance", report_run)

        junit_steps = [
            s for s in steps
            if isinstance(s, dict) and "report_junit.py" in str(s.get("run") or "")
        ]
        self.assertEqual(len(junit_steps), 1)
        self.assertIn("always() && !cancelled()", str(junit_steps[0].get("if") or ""))
        self.assertIn("app/build/outputs/androidTest-results/managedDevice/debug/pixel6Api34Atd", str(junit_steps[0].get("run") or ""))
        self.assertIn("--log-file build/reports/thermal-stability-gradle.log", str(junit_steps[0].get("run") or ""))

        upload_steps = [
            s for s in steps
            if isinstance(s, dict) and str(s.get("uses") or "").startswith("actions/upload-artifact@")
        ]
        self.assertEqual(len(upload_steps), 2)
        junit_upload = next(
            s for s in upload_steps
            if "instrumentation-reports" in str(s.get("with", {}).get("name") or "")
        )
        self.assertIn("always() && !cancelled()", str(junit_upload.get("if") or ""))
        self.assertIn(
            "build/reports/thermal-stability-gradle.log",
            str(junit_upload.get("with", {}).get("path") or ""),
        )
        self.assertIn(
            "app/build/outputs/androidTest-results/managedDevice/debug/pixel6Api34Atd",
            str(junit_upload.get("with", {}).get("path") or ""),
        )
        self.assertIn(
            "app/build/reports/androidTests/managedDevice/debug/pixel6Api34Atd",
            str(junit_upload.get("with", {}).get("path") or ""),
        )
        self.assertIn(
            "app/build/outputs/managed_device_android_test_additional_output/**",
            str(junit_upload.get("with", {}).get("path") or ""),
        )
        candidate_upload = next(
            s for s in upload_steps
            if "thermal-stability-baseline-candidate" in str(s.get("with", {}).get("name") or "")
        )
        self.assertEqual(
            candidate_upload.get("with", {}).get("name"),
            "thermal-stability-baseline-candidate-${{ github.run_attempt }}",
        )
        self.assertIn(
            "build/reports/thermal_stability_baseline_candidate.json",
            str(candidate_upload.get("with", {}).get("path") or ""),
        )

        self._assert_read_only_refresh_gradle_caches(
            "refresh-thermal-stability-baseline",
            steps,
            None,
            build_cache_scopes=("app-debug", "lib-debug", "app-build", "core"),
            required_gradle_step_id="thermal-stability-tests",
        )
        self._assert_refresh_ccache_wiring(
            "refresh-thermal-stability-baseline",
            steps,
            scope="debug-x86_64",
            fallback_scope=None,
            required_test_step_id="thermal-stability-tests",
            require_stats=True,
        )

        promote_job = workflow["jobs"]["promote-thermal-stability-baseline"]
        self.assertEqual(promote_job.get("needs"), ["refresh-thermal-stability-baseline"])
        self.assertEqual(promote_job.get("environment"), "pr-automation")
        self.assertEqual(
            promote_job.get("permissions"),
            {"contents": "write", "pull-requests": "write"},
        )
        self.assertIn("github.ref == 'refs/heads/main'", str(promote_job.get("if") or ""))
        promote_steps = promote_job["steps"]
        promote_runs = "\n".join(str(s.get("run") or "") for s in promote_steps if isinstance(s, dict))
        self.assertNotIn("./gradlew", promote_runs)
        self.assertNotIn("gh pr merge", promote_runs)
        self.assertIn("--require-run-provenance", promote_runs)
        self.assertIn("tools/ci/promote_device_baselines.py", promote_runs)
        self.assertIn("chore/promote-device-baselines-thermal-stability", promote_runs)
        download_steps = [
            s for s in promote_steps
            if isinstance(s, dict) and str(s.get("uses") or "").startswith("actions/download-artifact@")
        ]
        self.assertEqual(len(download_steps), 1)
        self.assertEqual(
            download_steps[0]["with"]["name"],
            "thermal-stability-baseline-candidate-${{ github.run_attempt }}",
        )

    def test_benchmark_baseline_refresh_omits_duplicate_gmd_jobs(self) -> None:
        wf = _load_workflow(BENCHMARK_BASELINE_REFRESH_YML)
        self.assertEqual(wf.get("permissions"), {"contents": "read"})
        jobs = wf["jobs"]
        self.assertIn("refresh-baseline", jobs)
        self.assertNotIn("refresh-macrobenchmark-baseline", jobs)
        self.assertNotIn("refresh-baseline-profile", jobs)

    def test_repo_guardrails_step_passes_base_shas_for_import_build_delta_gate(self) -> None:
        steps = self._jobs["detect-changes"]["steps"]
        guardrail_steps = [
            s
            for s in steps
            if isinstance(s, dict) and s.get("name") == "Verify repository guardrails"
        ]
        self.assertEqual(len(guardrail_steps), 1)
        env = guardrail_steps[0].get("env", {})
        self.assertEqual(env.get("PR_BASE_SHA"), "${{ github.event.pull_request.base.sha }}")
        self.assertEqual(
            env.get("MERGE_GROUP_BASE_SHA"),
            "${{ github.event.merge_group.base_sha }}",
        )

    def test_macrobenchmark_baseline_refresh_workflow_is_read_only_and_strict(self) -> None:
        wf_path = REPO_ROOT / ".github" / "workflows" / "macrobenchmark-baseline-refresh.yml"
        self.assertTrue(wf_path.is_file(), f"Missing {wf_path}")
        wf = _load_workflow(wf_path)
        self.assertEqual(wf.get("permissions"), {"contents": "read"})
        triggers = wf.get("on") or wf.get("true") or wf.get(True) or {}
        self.assertEqual(triggers["schedule"], [{"cron": "30 4 * * 0"}])
        inputs = triggers["workflow_dispatch"]["inputs"]
        self.assertEqual(inputs["hard_threshold_pct"]["default"], "75")
        self.assertEqual(inputs["p95_hard_threshold_pct"]["default"], "120")

        jobs = wf["jobs"]
        self.assertEqual(
            list(jobs.keys()),
            ["refresh-macrobenchmark-baseline", "promote-macrobenchmark-baseline"],
        )
        self.assertEqual(jobs["refresh-macrobenchmark-baseline"].get("permissions"), {"contents": "read"})
        steps = jobs["refresh-macrobenchmark-baseline"]["steps"]
        runs = "\n".join(str(s.get("run") or "") for s in steps if isinstance(s, dict))
        self.assertIn(":macrobenchmark:pixel6Api34AtdBenchmarkAndroidTest", runs)
        self.assertIn("linkpoint.benchmark.suiteTier=full", runs)
        self.assertIn("--dependency-verification=strict", runs)
        self.assertIn("--no-configuration-cache", runs)
        self.assertIn("-Dorg.gradle.unsafe.isolated-projects=false", runs)
        self.assertIn("--tier full", runs)
        self.assertIn("--write-baseline build/reports/macrobenchmark_baseline_candidate.json", runs)
        self.assertIn("--validate-baseline build/reports/macrobenchmark_baseline_candidate.json", runs)

        gen_step = next(
            s for s in steps
            if isinstance(s, dict) and "--validate-baseline" in str(s.get("run") or "")
        )
        self.assertEqual(gen_step["env"]["HARD_THRESHOLD_PCT"], "${{ inputs.hard_threshold_pct || '75' }}")
        self.assertEqual(gen_step["env"]["P95_HARD_THRESHOLD_PCT"], "${{ inputs.p95_hard_threshold_pct || '120' }}")

        self.assertIn("tee build/reports/macrobenchmark-gradle.log", runs)
        self.assertIn("python3 tools/ci/report_junit.py", runs)
        self.assertIn("--log-on-failure-only", runs)

        upload_steps = [
            s for s in steps
            if isinstance(s, dict) and str(s.get("uses") or "").startswith("actions/upload-artifact@")
        ]
        self.assertEqual(len(upload_steps), 2)
        self.assertEqual(
            [u["with"]["name"] for u in upload_steps],
            [
                "macrobenchmark-diagnostics-${{ github.run_attempt }}",
                "macrobenchmark-baseline-candidate-${{ github.run_attempt }}",
            ],
        )
        self.assertEqual(upload_steps[0].get("if"), "always() && !cancelled()")
        self.assertIn("build/reports/macrobenchmark-gradle.log", str(upload_steps[0]["with"].get("path") or ""))

        save_paths = {
            tuple(
                line.strip()
                for line in str(s.get("with", {}).get("path") or "").splitlines()
                if line.strip()
            )
            for s in steps
            if isinstance(s, dict) and s.get("uses") == f"actions/cache/save@{EXPECTED_CACHE_SHA}"
        }
        self.assertEqual(
            save_paths,
            {
                ("~/.cache/ccache",),
            },
        )
        self._assert_read_only_refresh_gradle_caches(
            "refresh-macrobenchmark-baseline",
            steps,
            None,
            build_cache_scopes=("app-build", "app-debug", "lib-debug", "core"),
            required_gradle_step_id="macrobenchmark-refresh-tests",
        )
        self._assert_refresh_ccache_wiring(
            "refresh-macrobenchmark-baseline",
            steps,
            scope="benchmark-x86_64",
            fallback_scope=None,
            required_test_step_id="macrobenchmark-refresh-tests",
            require_stats=False,
        )

        promote_job = jobs["promote-macrobenchmark-baseline"]
        self.assertEqual(promote_job.get("needs"), ["refresh-macrobenchmark-baseline"])
        self.assertEqual(promote_job.get("environment"), "pr-automation")
        self.assertEqual(
            promote_job.get("permissions"),
            {"contents": "write", "pull-requests": "write"},
        )
        self.assertIn("github.ref == 'refs/heads/main'", str(promote_job.get("if") or ""))
        promote_steps = promote_job["steps"]
        promote_runs = "\n".join(str(s.get("run") or "") for s in promote_steps if isinstance(s, dict))
        self.assertNotIn("./gradlew", promote_runs)
        self.assertNotIn("gh pr merge", promote_runs)
        self.assertIn("--require-run-provenance", promote_runs)
        self.assertIn("tools/ci/promote_device_baselines.py", promote_runs)
        self.assertIn("chore/promote-device-baselines-emulator-macrobenchmark", promote_runs)
        download_steps = [
            s for s in promote_steps
            if isinstance(s, dict) and str(s.get("uses") or "").startswith("actions/download-artifact@")
        ]
        self.assertEqual(len(download_steps), 1)
        self.assertEqual(
            download_steps[0]["with"]["name"],
            "macrobenchmark-baseline-candidate-${{ github.run_attempt }}",
        )

    def test_baseline_profile_refresh_workflow_is_read_only_and_targets_generator(self) -> None:
        wf_path = REPO_ROOT / ".github" / "workflows" / "baseline-profile-refresh.yml"
        self.assertTrue(wf_path.is_file(), f"Missing {wf_path}")
        wf = _load_workflow(wf_path)
        self.assertEqual(wf.get("permissions"), {"contents": "read"})
        triggers = wf.get("on") or wf.get("true") or wf.get(True) or {}
        self.assertEqual(triggers["schedule"], [{"cron": "0 6 * * 0"}])
        self.assertIn("workflow_dispatch", triggers)

        jobs = wf["jobs"]
        self.assertEqual(list(jobs.keys()), ["generate-baseline-profile", "promote-baseline-profile"])
        self.assertEqual(jobs["generate-baseline-profile"].get("permissions"), {"contents": "read"})
        steps = jobs["generate-baseline-profile"]["steps"]
        runs = "\n".join(str(s.get("run") or "") for s in steps if isinstance(s, dict))
        self.assertIn(":macrobenchmark:pixel6Api34AtdBenchmarkAndroidTest", runs)
        self.assertIn("class=app.linkpoint.macrobenchmark.BaselineProfileGenerator", runs)
        self.assertIn("--dependency-verification=strict", runs)
        self.assertIn("--no-configuration-cache", runs)
        self.assertIn("-Dorg.gradle.unsafe.isolated-projects=false", runs)
        self.assertIn('if [ "${RULE_COUNT}" -lt 10 ]; then', runs)
        self.assertIn("*generateBaselineProfile*baseline-prof.txt", runs)
        self.assertIn("*generateStartupProfile*startup-prof.txt", runs)
        self.assertIn("STARTUP_WILDCARD_COUNT", runs)
        self.assertIn("startup-prof.txt", runs)
        self.assertIn("GITHUB_STEP_SUMMARY", runs)

        self.assertIn("tee build/reports/baseline-profile-gradle.log", runs)
        self.assertIn("python3 tools/ci/report_junit.py", runs)
        self.assertIn("--log-on-failure-only", runs)

        upload_steps = [
            s for s in steps
            if isinstance(s, dict) and str(s.get("uses") or "").startswith("actions/upload-artifact@")
        ]
        self.assertEqual(len(upload_steps), 2)
        self.assertEqual(
            [u["with"]["name"] for u in upload_steps],
            [
                "baseline-profile-diagnostics-${{ github.run_attempt }}",
                "baseline-profile-candidate-${{ github.run_attempt }}",
            ],
        )
        self.assertEqual(upload_steps[0].get("if"), "always() && !cancelled()")
        self.assertIn("build/reports/baseline-profile-gradle.log", str(upload_steps[0]["with"].get("path") or ""))

        save_steps = [
            s for s in steps
            if isinstance(s, dict) and s.get("uses") == f"actions/cache/save@{EXPECTED_CACHE_SHA}"
        ]
        save_paths = {
            tuple(
                line.strip()
                for line in str(s.get("with", {}).get("path") or "").splitlines()
                if line.strip()
            )
            for s in save_steps
        }
        self.assertEqual(
            save_paths,
            {
                ("~/.cache/ccache",),
            },
        )
        save_keys_by_path = {
            tuple(
                line.strip()
                for line in str(s.get("with", {}).get("path") or "").splitlines()
                if line.strip()
            ): str(s.get("with", {}).get("key") or "")
            for s in save_steps
        }
        self.assertEqual(
            save_keys_by_path[("~/.cache/ccache",)],
            "${{ steps.restore-ccache.outputs.cache-key }}",
        )
        self._assert_read_only_refresh_gradle_caches(
            "generate-baseline-profile",
            steps,
            None,
            build_cache_scopes=("app-build", "app-debug", "lib-debug", "core"),
            required_gradle_step_id="baseline-profile-generate",
        )
        self._assert_refresh_ccache_wiring(
            "generate-baseline-profile",
            steps,
            scope="benchmark-x86_64",
            fallback_scope=None,
            required_test_step_id="baseline-profile-generate",
            require_stats=False,
        )

        promote_job = jobs["promote-baseline-profile"]
        self.assertEqual(promote_job.get("needs"), ["generate-baseline-profile"])
        self.assertEqual(promote_job.get("environment"), "pr-automation")
        self.assertEqual(
            promote_job.get("permissions"),
            {"contents": "write", "pull-requests": "write"},
        )
        self.assertIn("github.ref == 'refs/heads/main'", str(promote_job.get("if") or ""))
        promote_steps = promote_job["steps"]
        promote_runs = "\n".join(str(s.get("run") or "") for s in promote_steps if isinstance(s, dict))
        self.assertNotIn("./gradlew", promote_runs)
        self.assertNotIn("gh pr merge", promote_runs)
        self.assertIn("->**(**)**", promote_runs)
        self.assertIn("tools/ci/promote_device_baselines.py", promote_runs)
        self.assertIn("chore/promote-device-baselines-profile", promote_runs)
        download_steps = [
            s for s in promote_steps
            if isinstance(s, dict) and str(s.get("uses") or "").startswith("actions/download-artifact@")
        ]
        self.assertEqual(len(download_steps), 1)
        self.assertEqual(
            download_steps[0]["with"]["name"],
            "baseline-profile-candidate-${{ github.run_attempt }}",
        )

    def test_benchmarks_job_wires_targeted_p95_confirmation_rerun_and_stays_required(self) -> None:
        raw = REUSABLE_VERIFY_YML.read_text(encoding="utf-8")
        self.assertIn("--write-p95-rerun-suites", raw)
        self.assertIn("needs_confirm == 'true'", raw)
        self.assertIn("--tests \"*${suite}\"", raw)
        self.assertNotIn("--rerun-tasks", raw)
        self.assertIn("--confirm-results-dir build/reports/benchmarks-confirm", raw)
        self.assertIn('check_job "benchmarks" "${RUN_BENCHMARKS}" "${BENCHMARKS_RESULT}" || FAILED=1', raw)

        bench_steps = self._jobs["benchmarks"]["steps"]
        compare_step = next(
            s for s in bench_steps
            if isinstance(s, dict) and s.get("id") == "compare-benchmarks"
        )
        confirm_step = next(
            s for s in bench_steps
            if isinstance(s, dict) and s.get("name") == "Confirm regressed benchmark suites"
        )
        confirm_run = str(confirm_step.get("run") or "")
        self.assertIn("--fail-on-new", str(compare_step.get("run") or ""))
        self.assertIn("--fail-on-new", confirm_run)
        self.assertNotIn("--rerun-tasks", confirm_run)
        self.assertIn("--max-workers=1", confirm_run)
        for expected_fragment in (
            'GRADLE_ARGS+=(:core:benchmarkTest "${CORE_TESTS[@]}" --rerun)',
            'GRADLE_ARGS+=(:world:benchmarkTest "${WORLD_TESTS[@]}" --rerun)',
            'GRADLE_ARGS+=(:viewer-data:benchmarkTest "${VIEWER_DATA_TESTS[@]}" --rerun)',
            'GRADLE_ARGS+=(:media-audio:benchmarkTest "${MEDIA_AUDIO_TESTS[@]}" --rerun)',
            'GRADLE_ARGS+=(:app:benchmarkTest "${APP_TESTS[@]}" --rerun)',
            'GRADLE_ARGS+=("${native_task}" --rerun)',
        ):
            self.assertIn(expected_fragment, confirm_run)

    def test_confirm_regressed_benchmark_suites_clears_prior_json_and_copies_only_rerun_suites(self) -> None:
        bench_steps = self._jobs["benchmarks"]["steps"]
        confirm_step = next(
            s for s in bench_steps
            if isinstance(s, dict) and s.get("name") == "Confirm regressed benchmark suites"
        )
        confirm_run = str(confirm_step.get("run") or "")

        with tempfile.TemporaryDirectory() as tmp:
            tmp_path = Path(tmp)
            for mod in ("core", "world", "viewer-data", "media-audio", "app"):
                (tmp_path / mod / "build" / "reports" / "benchmarks").mkdir(parents=True)
                (tmp_path / mod / "src" / "benchmarkTest").mkdir(parents=True)
                (tmp_path / "build" / "reports" / "benchmarks-pass1" / mod).mkdir(parents=True)

            # Pre-existing pass-1 JSON reports in module build directories and pass1 archive
            stale_pass1 = '{"source": "pass1"}\n'
            (tmp_path / "core" / "build" / "reports" / "benchmarks" / "SuiteFresh.json").write_text(
                stale_pass1, encoding="utf-8"
            )
            (tmp_path / "build" / "reports" / "benchmarks-pass1" / "core" / "SuiteFresh.json").write_text(
                stale_pass1, encoding="utf-8"
            )
            (tmp_path / "core" / "build" / "reports" / "benchmarks" / "SuiteSkipped.json").write_text(
                stale_pass1, encoding="utf-8"
            )
            (tmp_path / "build" / "reports" / "benchmarks-pass1" / "core" / "SuiteSkipped.json").write_text(
                stale_pass1, encoding="utf-8"
            )
            (tmp_path / "core" / "build" / "reports" / "benchmarks" / "UnrelatedCoreSuite.json").write_text(
                stale_pass1, encoding="utf-8"
            )
            (tmp_path / "build" / "reports" / "benchmarks-pass1" / "core" / "UnrelatedCoreSuite.json").write_text(
                stale_pass1, encoding="utf-8"
            )

            # Fallback find-located suite with stale JSON in module dir but absent from benchmarks-pass1
            (tmp_path / "world" / "src" / "benchmarkTest" / "FallbackSkippedSuite.kt").write_text(
                "class FallbackSkippedSuite\n", encoding="utf-8"
            )
            (tmp_path / "world" / "build" / "reports" / "benchmarks" / "FallbackSkippedSuite.json").write_text(
                stale_pass1, encoding="utf-8"
            )

            # Native benchmark suites + unrelated app suite
            (tmp_path / "app" / "build" / "reports" / "benchmarks" / "NativeJ2kBenchmark.json").write_text(
                stale_pass1, encoding="utf-8"
            )
            (tmp_path / "app" / "build" / "reports" / "benchmarks" / "NativeVorbisBenchmark.json").write_text(
                stale_pass1, encoding="utf-8"
            )
            (tmp_path / "app" / "build" / "reports" / "benchmarks" / "UnrelatedAppSuite.json").write_text(
                stale_pass1, encoding="utf-8"
            )

            (tmp_path / "build" / "reports" / "p95_rerun_suites.txt").write_text(
                "\n".join([
                    "SuiteFresh",
                    "SuiteSkipped",
                    "FallbackSkippedSuite",
                    "NativeJ2kBenchmark",
                    "NativeVorbisBenchmark",
                ]) + "\n",
                encoding="utf-8",
            )

            # Stub ./gradlew: verify prior targeted JSONs were deleted before rerun,
            # unrelated JSONs remain intact, and only non-skipped suites write fresh JSON.
            gradlew = tmp_path / "gradlew"
            gradlew.write_text(
                "#!/usr/bin/env bash\n"
                "set -euo pipefail\n"
                "for deleted in \\\n"
                "  core/build/reports/benchmarks/SuiteFresh.json \\\n"
                "  core/build/reports/benchmarks/SuiteSkipped.json \\\n"
                "  world/build/reports/benchmarks/FallbackSkippedSuite.json \\\n"
                "  app/build/reports/benchmarks/NativeJ2kBenchmark.json \\\n"
                "  app/build/reports/benchmarks/NativeVorbisBenchmark.json; do\n"
                "  if [ -e \"$deleted\" ]; then\n"
                "    echo \"stale report was not deleted before rerun: $deleted\" >&2\n"
                "    exit 10\n"
                "  fi\n"
                "done\n"
                "for kept in \\\n"
                "  core/build/reports/benchmarks/UnrelatedCoreSuite.json \\\n"
                "  app/build/reports/benchmarks/UnrelatedAppSuite.json; do\n"
                "  if [ ! -f \"$kept\" ]; then\n"
                "    echo \"unrelated report was unexpectedly deleted: $kept\" >&2\n"
                "    exit 11\n"
                "  fi\n"
                "done\n"
                "printf '{\"source\": \"confirm\"}\\n' > core/build/reports/benchmarks/SuiteFresh.json\n"
                "printf '{\"source\": \"confirm\"}\\n' > app/build/reports/benchmarks/NativeJ2kBenchmark.json\n",
                encoding="utf-8",
            )
            gradlew.chmod(0o755)

            # Stub tools/ci/report_benchmarks.py to record args and succeed
            (tmp_path / "tools" / "ci").mkdir(parents=True)
            (tmp_path / "tools" / "ci" / "report_benchmarks.py").write_text(
                "import sys\n"
                "from pathlib import Path\n"
                "Path('build/reports/report_args.txt').write_text('\\n'.join(sys.argv[1:]) + '\\n', encoding='utf-8')\n",
                encoding="utf-8",
            )

            proc = subprocess.run(
                ["bash", "-c", confirm_run],
                cwd=tmp_path,
                capture_output=True,
                text=True,
                check=False,
            )
            self.assertEqual(
                proc.returncode,
                0,
                f"confirm rerun script failed:\nstdout:\n{proc.stdout}\nstderr:\n{proc.stderr}",
            )

            confirm_dir = tmp_path / "build" / "reports" / "benchmarks-confirm"
            confirm_files = sorted(p.name for p in confirm_dir.glob("*.json"))
            self.assertEqual(
                confirm_files,
                ["NativeJ2kBenchmark.json", "SuiteFresh.json"],
            )
            self.assertEqual(
                (confirm_dir / "SuiteFresh.json").read_text(encoding="utf-8"),
                '{"source": "confirm"}\n',
            )
            self.assertEqual(
                (confirm_dir / "NativeJ2kBenchmark.json").read_text(encoding="utf-8"),
                '{"source": "confirm"}\n',
            )
            self.assertFalse((confirm_dir / "SuiteSkipped.json").exists())
            self.assertFalse((confirm_dir / "FallbackSkippedSuite.json").exists())
            self.assertFalse((confirm_dir / "NativeVorbisBenchmark.json").exists())
            self.assertFalse((confirm_dir / "UnrelatedCoreSuite.json").exists())
            self.assertFalse((confirm_dir / "UnrelatedAppSuite.json").exists())
            self.assertTrue((tmp_path / "core" / "build" / "reports" / "benchmarks" / "UnrelatedCoreSuite.json").exists())
            self.assertTrue((tmp_path / "app" / "build" / "reports" / "benchmarks" / "UnrelatedAppSuite.json").exists())

    def test_benchmark_baseline_refresh_validates_jvm_candidate_and_owns_opensim_refresh(self) -> None:
        refresh_wf = _load_workflow(BENCHMARK_BASELINE_REFRESH_YML)
        opensim_refresh_wf = _load_workflow(OPENSIM_WORKLOAD_BASELINE_REFRESH_YML)
        opensim_latency_wf = _load_workflow(OPENSIM_LIVE_LATENCY_BASELINE_REFRESH_YML)
        opensim_wf_path = REPO_ROOT / ".github" / "workflows" / "opensim-live.yml"
        opensim_wf = _load_workflow(opensim_wf_path)

        self.assertEqual(refresh_wf.get("permissions"), {"contents": "read"})
        self.assertEqual(opensim_refresh_wf.get("permissions"), {"contents": "read"})

        refresh_triggers = refresh_wf.get("on") or refresh_wf.get("true") or refresh_wf.get(True) or {}
        opensim_refresh_triggers = (
            opensim_refresh_wf.get("on")
            or opensim_refresh_wf.get("true")
            or opensim_refresh_wf.get(True)
            or {}
        )
        opensim_latency_triggers = (
            opensim_latency_wf.get("on")
            or opensim_latency_wf.get("true")
            or opensim_latency_wf.get(True)
            or {}
        )
        opensim_triggers = opensim_wf.get("on") or opensim_wf.get("true") or opensim_wf.get(True) or {}
        refresh_crons = {item["cron"] for item in refresh_triggers.get("schedule", [])}
        opensim_refresh_crons = {item["cron"] for item in opensim_refresh_triggers.get("schedule", [])}
        opensim_latency_crons = {item["cron"] for item in opensim_latency_triggers.get("schedule", [])}
        opensim_crons = {item["cron"] for item in opensim_triggers.get("schedule", [])}
        self.assertTrue(refresh_crons, "benchmark-baseline-refresh.yml must define a cron schedule")
        self.assertTrue(
            opensim_refresh_crons,
            "opensim-workload-baseline-refresh.yml must define a cron schedule",
        )
        self.assertEqual(
            refresh_crons & opensim_crons,
            set(),
            f"benchmark-baseline-refresh.yml schedule {refresh_crons} collides with opensim-live.yml {opensim_crons}",
        )
        self.assertEqual(
            opensim_refresh_crons & (opensim_crons | opensim_latency_crons | refresh_crons),
            set(),
            f"opensim-workload-baseline-refresh.yml schedule {opensim_refresh_crons} collides with existing OpenSim/JVM schedules",
        )

        dispatch_inputs = refresh_triggers["workflow_dispatch"]["inputs"]
        self.assertEqual(dispatch_inputs["soft_threshold_pct"]["default"], "35")
        self.assertEqual(dispatch_inputs["hard_threshold_pct"]["default"], "50")
        self.assertEqual(dispatch_inputs["p95_hard_threshold_pct"]["default"], "75")
        self.assertEqual(dispatch_inputs["min_samples"]["default"], "30")
        self.assertNotIn("opensim_samples", dispatch_inputs)
        self.assertEqual(list(refresh_wf["jobs"].keys()), ["refresh-baseline"])
        self.assertEqual(refresh_wf["jobs"]["refresh-baseline"]["timeout-minutes"], 75)

        jvm_steps = refresh_wf["jobs"]["refresh-baseline"]["steps"]
        jvm_runs = "\n".join(str(s.get("run") or "") for s in jvm_steps if isinstance(s, dict))
        self.assertIn(":world:benchmarkTest", jvm_runs)
        self.assertIn("--results-dir world/build/reports/benchmarks", jvm_runs)
        self.assertIn("-Plinkpoint.enableSpotless=false", jvm_runs)
        self.assertIn("--rerun", jvm_runs)
        self.assertNotIn("--rerun-tasks", jvm_runs)
        self.assertIn("MAX_SPREAD_RERUN_SECONDS=", jvm_runs)
        self.assertIn("--dependency-verification=strict", jvm_runs)
        self.assertIn("--write-baseline build/reports/benchmark_baseline_candidate.json", jvm_runs)
        self.assertIn("--validate-baseline build/reports/benchmark_baseline_candidate.json", jvm_runs)

        opensim_dispatch_refresh_inputs = opensim_refresh_triggers["workflow_dispatch"]["inputs"]
        self.assertEqual(opensim_dispatch_refresh_inputs["opensim_samples"]["default"], "5")
        self.assertEqual(
            list(opensim_refresh_wf["jobs"].keys()),
            ["resolve-workload-profiles", "capture-opensim-profile", "refresh-opensim-baseline"],
        )

        opensim_capture_steps = opensim_refresh_wf["jobs"]["capture-opensim-profile"]["steps"]
        opensim_capture_runs = "\n".join(
            str(s.get("run") or "") for s in opensim_capture_steps if isinstance(s, dict)
        )
        self.assertIn("python3 tools/opensim/live.py", opensim_capture_runs)
        self.assertIn("--strict-budgets", opensim_capture_runs)

        opensim_refresh_steps = opensim_refresh_wf["jobs"]["refresh-opensim-baseline"]["steps"]
        opensim_refresh_runs = "\n".join(
            str(s.get("run") or "") for s in opensim_refresh_steps if isinstance(s, dict)
        )
        self.assertIn("--write-baseline build/reports/opensim_workload_baseline_candidate.json", opensim_refresh_runs)
        self.assertIn("--validate-baseline build/reports/opensim_workload_baseline_candidate.json", opensim_refresh_runs)
        self.assertIn(
            "--check-refresh-workflow .github/workflows/opensim-workload-baseline-refresh.yml",
            opensim_refresh_runs,
        )

        # opensim-live.yml must not duplicate baseline refresh or PR opt-in workload jobs.
        opensim_dispatch_inputs = opensim_triggers.get("workflow_dispatch", {}).get("inputs", {})
        self.assertNotIn("refresh_baseline", opensim_dispatch_inputs)
        reusable_opensim_wf = _load_workflow(REUSABLE_OPENSIM_LIVE_YML)
        opensim_jobs = reusable_opensim_wf["jobs"]
        self.assertNotIn("opensim-workload-baseline-refresh", opensim_jobs)
        self.assertNotIn("opensim-workload-pr", opensim_jobs)
        opensim_raw = opensim_wf_path.read_text(encoding="utf-8") + REUSABLE_OPENSIM_LIVE_YML.read_text(encoding="utf-8")
        self.assertNotIn("run-opensim-workload", opensim_raw)
        self.assertIn("run-opensim-benchmarks", str(opensim_jobs["opensim-workload-benchmarks"].get("if") or ""))

    def test_verification_jobs_have_gradle_task_to_report_parity(self) -> None:
        checked_jobs = (
            "core-and-mockgrid",
            "lib-unit-tests",
            "app-unit-tests",
            "app-lint-debug",
            "lib-lint-debug",
            "app-lint-release",
            "lib-lint-release",
            "wear-test-and-lint",
        )
        for job_id in checked_jobs:
            with self.subTest(job=job_id):
                job = self._jobs[job_id]
                unit_test_tasks, lint_tasks = _extract_job_gradle_tasks(job)
                self.assertTrue(
                    unit_test_tasks or lint_tasks,
                    f"{job_id}: expected at least one Gradle unit test or Android Lint task",
                )
                gaps = _find_task_to_report_parity_gaps(job_id, job)
                self.assertEqual(gaps, [], "\n".join(gaps))

        # Explicit module coverage guards for :app and :world across split jobs and app-lint-release.
        app_unit_dirs = _extract_junit_results_dirs(self._jobs["app-unit-tests"])
        self.assertIn("app/build/test-results/testDebugUnitTest", app_unit_dirs)
        lib_unit_dirs = _extract_junit_results_dirs(self._jobs["lib-unit-tests"])
        self.assertIn("world/build/test-results/testDebugUnitTest", lib_unit_dirs)

        release_lint_job = self._jobs["app-lint-release"]
        release_upload_steps = [
            s
            for s in release_lint_job["steps"]
            if isinstance(s, dict) and str(s.get("uses") or "").startswith("actions/upload-artifact@")
        ]
        self.assertEqual(len(release_upload_steps), 1)
        self.assertEqual(release_upload_steps[0].get("if"), "failure() || cancelled()")
        release_lint_paths = _extract_failure_upload_paths(release_lint_job)
        self.assertIn("app/build/reports/lint-results-*.*", release_lint_paths)

        lib_release_lint_job = self._jobs["lib-lint-release"]
        lib_release_upload_steps = [
            s
            for s in lib_release_lint_job["steps"]
            if isinstance(s, dict) and str(s.get("uses") or "").startswith("actions/upload-artifact@")
        ]
        self.assertEqual(len(lib_release_upload_steps), 1)
        self.assertEqual(lib_release_upload_steps[0].get("if"), "failure() || cancelled()")
        lib_release_lint_paths = _extract_failure_upload_paths(lib_release_lint_job)
        self.assertIn("world/build/reports/lint-results-*.*", lib_release_lint_paths)

    def test_task_to_report_parity_detects_missing_app_or_world_reports(self) -> None:
        for job_id, removed_dir in (
            ("app-unit-tests", "app/build/test-results/testDebugUnitTest"),
            ("lib-unit-tests", "world/build/test-results/testDebugUnitTest"),
        ):
            with self.subTest(job=job_id, removed_junit_dir=removed_dir):
                mutated_job = copy.deepcopy(self._jobs[job_id])
                for step in mutated_job["steps"]:
                    if isinstance(step, dict) and "report_junit.py" in str(step.get("run") or ""):
                        step["run"] = step["run"].replace(f"--results-dir {removed_dir}", "")
                gaps = _find_task_to_report_parity_gaps(job_id, mutated_job)
                self.assertTrue(
                    any(removed_dir in gap for gap in gaps),
                    f"Expected parity check to flag missing {removed_dir}, got {gaps}",
                )

        for job_id, removed_lint_path in (
            ("app-lint-release", "app/build/reports/lint-results-*.*"),
            ("lib-lint-release", "world/build/reports/lint-results-*.*"),
        ):
            with self.subTest(job=job_id, removed_release_lint_path=removed_lint_path):
                mutated_job = copy.deepcopy(self._jobs[job_id])
                for step in mutated_job["steps"]:
                    if isinstance(step, dict) and str(step.get("uses") or "").startswith("actions/upload-artifact@"):
                        step["with"]["path"] = step["with"]["path"].replace(removed_lint_path, "")
                gaps = _find_task_to_report_parity_gaps(job_id, mutated_job)
                self.assertTrue(
                    any(removed_lint_path in gap for gap in gaps),
                    f"Expected parity check to flag missing {removed_lint_path}, got {gaps}",
                )

    def test_all_workflows_enforce_read_only_setup_gradle_except_canonical_writer(self) -> None:
        workflows_dir = REPO_ROOT / ".github" / "workflows"
        workflow_paths = sorted(
            list(workflows_dir.glob("*.yml")) + list(workflows_dir.glob("*.yaml"))
        )
        self.assertTrue(workflow_paths, f"Expected workflow files in {workflows_dir}")

        canonical_writers = {
            ("reusable-verify.yml", job_id) for job_id in CANONICAL_SETUP_GRADLE_WRITERS
        }
        seen_canonical_writers: set[tuple[str, str]] = set()
        setup_gradle_count = 0

        for wf_path in workflow_paths:
            wf = _load_workflow(wf_path)
            jobs = wf.get("jobs") or {}
            if not isinstance(jobs, dict):
                continue
            for job_id, job in jobs.items():
                if not isinstance(job, dict):
                    continue
                steps = job.get("steps") or []
                if not isinstance(steps, list):
                    continue
                for step_idx, step in enumerate(steps):
                    if not isinstance(step, dict):
                        continue
                    uses = str(step.get("uses") or "")
                    if not uses.startswith("gradle/actions/setup-gradle@"):
                        continue
                    setup_gradle_count += 1
                    setup_gradle_with = step.get("with") or {}
                    cache_ro = setup_gradle_with.get("cache-read-only")
                    location = f"{wf_path.name}:{job_id}[step {step_idx}]"
                    with self.subTest(location=location):
                        raw_excludes = str(setup_gradle_with.get("gradle-home-cache-excludes") or "")
                        exclude_entries = [
                            line.strip() for line in raw_excludes.splitlines() if line.strip()
                        ]
                        self.assertIn(
                            "caches/build-cache-1",
                            exclude_entries,
                            f"{location}: every setup-gradle step must exclude caches/build-cache-1",
                        )
                        if wf_path.name == "reusable-verify.yml" and job_id in {
                            "core-and-mockgrid",
                            "android-spotless",
                            "benchmarks",
                        }:
                            self.assertIn(
                                "caches/*/transforms",
                                exclude_entries,
                                f"{location}: non-Android job must exclude caches/*/transforms",
                            )
                            self.assertIn(
                                "caches/transforms-*",
                                exclude_entries,
                                f"{location}: non-Android job must exclude caches/transforms-*",
                            )
                        elif wf_path.name == "reusable-verify.yml" and job_id == "app-checks":
                            self.assertNotIn(
                                "caches/*/transforms",
                                exclude_entries,
                                f"{location}: canonical writer must not exclude caches/*/transforms",
                            )
                            self.assertNotIn(
                                "caches/transforms-*",
                                exclude_entries,
                                f"{location}: canonical writer must not exclude caches/transforms-*",
                            )
                        if (wf_path.name, job_id) in canonical_writers:
                            seen_canonical_writers.add((wf_path.name, job_id))
                            self.assertEqual(
                                cache_ro,
                                "${{ github.event_name == 'pull_request' || github.ref != 'refs/heads/main' }}",
                                f"{location}: canonical setup-gradle writer must only allow main non-PR cache writes",
                            )
                            self.assertEqual(
                                setup_gradle_with.get("cache-cleanup"),
                                "never",
                                f"{location}: canonical setup-gradle writer must set cache-cleanup: never",
                            )
                        else:
                            self.assertIs(
                                cache_ro,
                                True,
                                f"{location}: non-canonical setup-gradle step must set cache-read-only: true",
                            )

        self.assertGreater(
            setup_gradle_count,
            0,
            "Expected at least one gradle/actions/setup-gradle step across workflows",
        )
        self.assertEqual(
            seen_canonical_writers,
            canonical_writers,
            "Canonical setup-gradle writer(s) not found in expected workflow(s)",
        )

    def test_canonical_setup_gradle_writers_include_ungated_writer_and_are_strictly_ordered(self) -> None:
        def _normalize_needs(raw_needs: object) -> list[str]:
            if isinstance(raw_needs, str):
                return [raw_needs]
            if isinstance(raw_needs, list):
                return [str(item) for item in raw_needs if item is not None]
            return []

        def _is_gradle_job(job: object) -> bool:
            if not isinstance(job, dict):
                return False
            for step in job.get("steps") or []:
                if not isinstance(step, dict):
                    continue
                uses = str(step.get("uses") or "")
                run_script = str(step.get("run") or "")
                if uses.startswith("gradle/actions/setup-gradle@") or "./gradlew" in run_script:
                    return True
            return False

        def _compute_ancestors(jobs: dict[str, dict]) -> dict[str, set[str]]:
            direct = {
                job_id: _normalize_needs(job.get("needs"))
                for job_id, job in jobs.items()
                if isinstance(job, dict)
            }
            memo: dict[str, set[str]] = {}

            def resolve(job_id: str, visiting: set[str]) -> set[str]:
                if job_id in memo:
                    return memo[job_id]
                if job_id in visiting:
                    return set()
                visiting.add(job_id)
                found: set[str] = set()
                for parent in direct.get(job_id, []):
                    found.add(parent)
                    if parent in direct:
                        found.update(resolve(parent, visiting))
                visiting.remove(job_id)
                memo[job_id] = found
                return found

            for job_id in direct:
                resolve(job_id, set())
            return memo

        def _find_canonical_writer_contract_violations(
            jobs: dict[str, dict],
            writers: set[str],
        ) -> list[str]:
            violations: list[str] = []
            if not writers:
                return ["Expected at least one canonical setup-gradle writer"]
            missing = sorted(w for w in writers if w not in jobs)
            if missing:
                return [f"Canonical setup-gradle writer(s) missing from workflow: {missing}"]

            ancestors = _compute_ancestors(jobs)

            for writer in sorted(writers):
                setup_steps = [
                    step
                    for step in jobs[writer].get("steps") or []
                    if isinstance(step, dict)
                    and str(step.get("uses") or "").startswith("gradle/actions/setup-gradle@")
                ]
                if not setup_steps:
                    violations.append(
                        f"Canonical setup-gradle writer '{writer}' is missing a setup-gradle step"
                    )
                    continue
                for step in setup_steps:
                    if (step.get("with") or {}).get("cache-cleanup") != "never":
                        violations.append(
                            f"Canonical setup-gradle writer '{writer}' must set cache-cleanup: never "
                            "so post-job cleanup never removes plugin POMs"
                        )

            ordered_writers = sorted(writers)
            for idx, writer_a in enumerate(ordered_writers):
                for writer_b in ordered_writers[idx + 1 :]:
                    a_before_b = writer_a in ancestors.get(writer_b, set())
                    b_before_a = writer_b in ancestors.get(writer_a, set())
                    if a_before_b == b_before_a:
                        violations.append(
                            f"Canonical setup-gradle writers '{writer_a}' and '{writer_b}' must "
                            "be strictly ordered by needs: so they never write caches in parallel"
                        )
            return violations

        self.assertEqual(
            CANONICAL_SETUP_GRADLE_WRITERS,
            {"app-checks"},
            "Expected app-checks to be the sole canonical setup-gradle writer",
        )
        violations = _find_canonical_writer_contract_violations(
            self._jobs,
            CANONICAL_SETUP_GRADLE_WRITERS,
        )
        self.assertEqual(violations, [], "\n".join(violations))

        # Negative regression: fail if the canonical writer omits cache-cleanup: never.
        mutated_cleanup = copy.deepcopy(self._jobs)
        for step in mutated_cleanup["app-checks"]["steps"]:
            if isinstance(step, dict) and str(step.get("uses") or "").startswith(
                "gradle/actions/setup-gradle@"
            ):
                step["with"]["cache-cleanup"] = "on-success"
        cleanup_violations = _find_canonical_writer_contract_violations(
            mutated_cleanup,
            CANONICAL_SETUP_GRADLE_WRITERS,
        )
        self.assertTrue(
            any("cache-cleanup: never" in err for err in cleanup_violations),
            f"Expected contract check to flag missing cache-cleanup: never, got {cleanup_violations}",
        )

        # Negative regression: fail if two canonical writers can run in parallel.
        mutated_parallel = copy.deepcopy(self._jobs)
        mutated_parallel["app-build"]["needs"] = ["detect-changes"]
        for step in mutated_parallel["app-build"]["steps"]:
            if isinstance(step, dict) and str(step.get("uses") or "").startswith(
                "gradle/actions/setup-gradle@"
            ):
                step["with"]["cache-cleanup"] = "never"
        parallel_violations = _find_canonical_writer_contract_violations(
            mutated_parallel,
            {"app-checks", "app-build"},
        )
        self.assertTrue(
            any("strictly ordered by needs:" in err for err in parallel_violations),
            f"Expected contract check to flag parallel canonical writers, got {parallel_violations}",
        )


    def test_config_cache_restore_steps_have_reachable_non_pr_writers_and_publish_signing_has_none(self) -> None:
        workflows_dir = REPO_ROOT / ".github" / "workflows"
        all_workflow_jobs: dict[str, dict] = {}
        for wf_path in sorted(workflows_dir.glob("*.yml")):
            wf = _load_workflow(wf_path)
            for job_id, job in sorted((wf.get("jobs") or {}).items()):
                if isinstance(job, dict):
                    all_workflow_jobs[f"{wf_path.name}:{job_id}"] = job

        self.assertIn("emulator-smoke-apk.yml:build", all_workflow_jobs)
        violations = _find_unwritable_config_cache_restores(all_workflow_jobs)
        self.assertEqual(violations, [], "\n".join(violations))

        # Regression check: verify the cross-workflow contract catches unwritable restores in non-verify workflows.
        mutated_non_verify = copy.deepcopy(all_workflow_jobs)
        mutated_non_verify["emulator-smoke-apk.yml:build"]["steps"].append(
            {
                "name": "Restore Gradle configuration cache (emulator-smoke-apk, read-only)",
                "id": "restore-config-cache",
                "uses": "./.github/actions/setup-gradle-config-cache",
                "with": {
                    "scope": "emulator-smoke-apk",
                    "key-version": "v4",
                    "key-suffix": "${{ github.run_id }}-${{ github.run_attempt }}",
                    "task-signature": ":app:assembleDebug -Plinkpoint.enableSpotless=false -Plinkpoint.debugAbis=x86_64",
                    "path": ".gradle/configuration-cache\nbuild-logic/build\n~/.gradle/caches/*/dependencies-accessors\n",
                },
            }
        )
        non_verify_errors = _find_unwritable_config_cache_restores(mutated_non_verify)
        self.assertTrue(
            any("emulator-smoke-apk.yml:build" in err for err in non_verify_errors),
            f"Expected contract check to flag unwritable non-verify restore, got {non_verify_errors}",
        )

        # Regression checks: verify the contract catches unwritable PR-only restores and PR-branched scopes.
        mutated_pr_only = copy.deepcopy(self._jobs)
        mutated_pr_only["app-lint-debug"]["steps"] = [
            step
            for step in mutated_pr_only["app-lint-debug"]["steps"]
            if not (
                isinstance(step, dict)
                and str(step.get("uses") or "").startswith("actions/cache/save@")
                and _is_config_cache_path(step.get("with", {}).get("path"))
            )
        ]
        pr_only_errors = _find_unwritable_config_cache_restores(mutated_pr_only)
        self.assertTrue(
            any("app-lint-debug" in err for err in pr_only_errors),
            f"Expected contract check to flag unwritable app-lint-debug restore, got {pr_only_errors}",
        )

        mutated_pr_branch = copy.deepcopy(self._jobs)
        for step in mutated_pr_branch["core-and-mockgrid"]["steps"]:
            if isinstance(step, dict) and step.get("id") == "restore-config-cache":
                step["with"]["scope"] = (
                    "core-and-mockgrid-"
                    "${{ github.event_name == 'pull_request' && 'pr' || 'full' }}"
                )
        pr_branch_errors = _find_unwritable_config_cache_restores(mutated_pr_branch)
        self.assertTrue(
            any("core-and-mockgrid" in err for err in pr_branch_errors),
            f"Expected contract check to flag PR-branched scope on core-and-mockgrid, got {pr_branch_errors}",
        )

        # Security guardrail: release signing jobs in publish.yml must never restore or save configuration caches.
        publish_wf = _load_workflow(PUBLISH_YML)
        publish_jobs = publish_wf["jobs"]
        signing_jobs = [
            job_id
            for job_id, job in publish_jobs.items()
            if isinstance(job, dict)
            and any(
                "RELEASE_KEYSTORE_BASE64" in str(step.get("env") or "")
                or "requireReleaseSigning=true" in str(step.get("run") or "")
                for step in job.get("steps", [])
                if isinstance(step, dict)
            )
        ]
        self.assertEqual(set(signing_jobs), {"build", "build-wear"})
        for job_id in signing_jobs:
            with self.subTest(publish_signing_job=job_id):
                steps = publish_jobs[job_id].get("steps", [])
                config_cache_steps = [
                    step
                    for step in steps
                    if isinstance(step, dict)
                    and (
                        str(step.get("uses") or "") == "./.github/actions/setup-gradle-config-cache"
                        or (
                            (
                                str(step.get("uses") or "").startswith("actions/cache/restore@")
                                or str(step.get("uses") or "").startswith("actions/cache/save@")
                                or str(step.get("uses") or "").startswith("actions/cache@")
                            )
                            and _is_config_cache_path(step.get("with", {}).get("path"))
                        )
                    )
                ]
                self.assertEqual(
                    config_cache_steps,
                    [],
                    f"publish.yml signing job {job_id} must not restore or save Gradle configuration caches",
                )

    def test_non_spotless_jobs_disable_spotless_while_core_and_mockgrid_enforces_spotless(self) -> None:
        non_spotless_jobs = (
            "app-compile-debug",
            "app-checks",
            "lib-unit-tests",
            "app-benchmark-dex-check",
            "app-unit-tests",
            "app-roborazzi",
            "app-lint-debug",
            "lib-lint-debug",
            "app-lint-release",
            "lib-lint-release",
            "app-build",
            "app-instrumentation",
            "app-macrobenchmark",
            "wear-test-and-lint",
            "benchmarks",
        )
        for job_id in non_spotless_jobs:
            with self.subTest(job=job_id):
                gradle_steps = [
                    step
                    for step in self._jobs[job_id]["steps"]
                    if isinstance(step, dict) and "./gradlew" in str(step.get("run") or "")
                ]
                self.assertTrue(gradle_steps, f"{job_id}: expected at least one ./gradlew step")
                job_invocations = []
                for step in gradle_steps:
                    run_script = str(step.get("run") or "")
                    unfolded = re.sub(r"\\\r?\n", " ", run_script)
                    invocations = [
                        line.strip()
                        for line in unfolded.splitlines()
                        if "./gradlew" in line
                        and "./gradlew --stop" not in line
                        and not line.strip().startswith("#")
                    ]
                    job_invocations.extend(invocations)
                self.assertTrue(job_invocations, f"{job_id}: expected ./gradlew invocation")
                for invocation in job_invocations:
                    self.assertIn(
                        "-Plinkpoint.enableSpotless=false",
                        invocation,
                        f"{job_id}: non-Spotless Gradle invocation must pass -Plinkpoint.enableSpotless=false: {invocation}",
                    )

        self.assertFalse(
            any(
                isinstance(step, dict) and step.get("name") == "Verify Gradle Project Isolation"
                for step in self._jobs["app-checks"]["steps"]
            ),
            "app-checks must verify Project Isolation in its primary Gradle invocation",
        )
        isolation_step = next(
            step
            for step in self._jobs["app-checks"]["steps"]
            if isinstance(step, dict) and step.get("id") == "app-checks"
        )
        isolation_run = str(isolation_step.get("run") or "")
        for task in (
            ":app:compileDebugKotlin",
            ":core:compileKotlin",
        ):
            self.assertIn(task, isolation_run)
        self.assertNotIn("spotlessCheck", isolation_run)
        self.assertNotIn("--dry-run", isolation_run)
        self.assertNotIn("--project-cache-dir", isolation_run)
        self.assertIn("-Plinkpoint.enableSpotless=false", isolation_run)
        self.assertIn("-Plinkpoint.skipNativeBuild=true", isolation_run)
        self.assertIn("-Plinkpoint.maxConcurrentTestModules=2", isolation_run)
        self.assertIn("-Dorg.gradle.unsafe.isolated-projects=true", isolation_run)

        wear_job = self._jobs["wear-test-and-lint"]
        self.assertEqual(wear_job.get("needs"), ["detect-changes"])
        wear_step = next(
            step
            for step in wear_job["steps"]
            if isinstance(step, dict) and step.get("id") == "wear-tests"
        )
        wear_run = str(wear_step.get("run") or "")
        self.assertNotIn(":wear:spotlessCheck", wear_run)
        self.assertIn("-Plinkpoint.enableSpotless=false", wear_run)

        android_spotless_job = self._jobs["android-spotless"]
        self.assertEqual(android_spotless_job.get("needs"), ["detect-changes"])
        self.assertEqual(
            android_spotless_job.get("if"),
            "needs.detect-changes.outputs.android_spotless == 'true'",
        )
        android_spotless_steps = android_spotless_job["steps"]
        sdk_step = next(
            step
            for step in android_spotless_steps
            if isinstance(step, dict) and step.get("uses") == "./.github/actions/setup-android-sdk"
        )
        self.assertIs((sdk_step.get("with") or {}).get("include-ndk"), False)
        android_spotless_step = next(
            step
            for step in android_spotless_steps
            if isinstance(step, dict) and step.get("id") == "android-spotless"
        )
        android_spotless_run = str(android_spotless_step.get("run") or "")
        for task in (
            ":viewer-contracts:spotlessCheck",
            ":world:spotlessCheck",
            ":viewer-data:spotlessCheck",
            ":media-audio:spotlessCheck",
            ":viewer-host:spotlessCheck",
            ":viewer-theme:spotlessCheck",
            ":viewer-ui-state:spotlessCheck",
            ":app:spotlessCheck",
            ":wear:spotlessCheck",
            ":macrobenchmark:spotlessCheck",
        ):
            self.assertIn(task, android_spotless_run)
        self.assertIn('"-PspotlessRatchetFrom=${RATCHET_FROM}"', android_spotless_run)
        self.assertIn("-Dorg.gradle.unsafe.isolated-projects=true", android_spotless_run)
        self.assertIn("-Plinkpoint.skipNativeBuild=true", android_spotless_run)
        self.assertIn("--dependency-verification=strict", android_spotless_run)
        self.assertNotIn("-Plinkpoint.enableSpotless=false", android_spotless_run)
        self.assertNotIn("ISOLATED_CACHE_DIR", android_spotless_run)
        self.assertNotIn("--project-cache-dir", android_spotless_run)
        self.assertIn('[ "${RATCHET_FROM}" = "none" ]', android_spotless_run)
        self.assertIn("save_config_cache=true", android_spotless_run)

        verify_gate = self._jobs["verify-gate"]
        self.assertIn("android-spotless", verify_gate.get("needs") or [])
        verify_gate_step = verify_gate["steps"][0]
        verify_gate_env = verify_gate_step.get("env") or {}
        self.assertEqual(
            verify_gate_env.get("RUN_ANDROID_SPOTLESS"),
            "${{ needs.detect-changes.outputs.android_spotless == 'true' }}",
        )
        self.assertEqual(
            verify_gate_env.get("ANDROID_SPOTLESS_RESULT"),
            "${{ needs.android-spotless.result }}",
        )
        self.assertIn(
            'check_job "android-spotless" "${RUN_ANDROID_SPOTLESS}" "${ANDROID_SPOTLESS_RESULT}" || FAILED=1',
            str(verify_gate_step.get("run") or ""),
        )

        core_step = next(
            step
            for step in self._jobs["core-and-mockgrid"]["steps"]
            if isinstance(step, dict) and step.get("id") == "core-mockgrid-tests"
        )
        core_run = str(core_step.get("run") or "")
        self.assertIn('GRADLE_ARGS+=(spotlessCheck "-PspotlessRatchetFrom=${RATCHET_FROM}")', core_run)
        self.assertIn("GRADLE_ARGS+=(-Plinkpoint.enableSpotless=false)", core_run)

    def test_late_wave_fail_fast_gating_skips_on_early_failure_and_allows_skipped_pr_jobs(self) -> None:
        def _eval_gh_bool_expr(
            raw_expr: str,
            *,
            cancelled: bool = False,
            event_name: str = "push",
            ref: str = "refs/heads/main",
            assemble_apks: bool = True,
            needs_results: dict[str, str] | None = None,
            detect_outputs: dict[str, str] | None = None,
        ) -> bool:
            expr = raw_expr.strip()
            if expr.startswith("${{") and expr.endswith("}}"):
                expr = expr[3:-2].strip()
            needs_results = needs_results or {}
            detect_outputs = detect_outputs or {}

            def _replace_token(match: re.Match[str]) -> str:
                token = match.group(0)
                if token == "cancelled()":
                    return "True" if cancelled else "False"
                if token == "github.event_name":
                    return repr(event_name)
                if token == "github.ref":
                    return repr(ref)
                if token == "inputs.assemble_apks":
                    return "True" if assemble_apks else "False"
                m_res = re.fullmatch(r"needs\.([A-Za-z0-9_-]+)\.result", token)
                if m_res:
                    return repr(needs_results[m_res.group(1)])
                m_out = re.fullmatch(r"needs\.detect-changes\.outputs\.([A-Za-z0-9_]+)", token)
                if m_out:
                    return repr(detect_outputs.get(m_out.group(1), "false"))
                raise AssertionError(f"Unexpected token in expression: {token}")

            py_expr = re.sub(
                r"cancelled\(\)|github\.event_name|github\.ref|inputs\.assemble_apks|"
                r"needs\.[A-Za-z0-9_-]+\.result|needs\.detect-changes\.outputs\.[A-Za-z0-9_]+",
                _replace_token,
                expr,
            )
            py_expr = py_expr.replace("&&", " and ").replace("||", " or ")
            py_expr = re.sub(r"!(?!=)", " not ", py_expr)
            return bool(eval(py_expr, {"__builtins__": {}}, {}))

        fast_wave_jobs = (
            "ci-helper-tests",
            "core-and-mockgrid",
            "android-spotless",
            "lib-compile-debug",
            "app-compile-debug",
            "app-checks",
            "lib-unit-tests",
            "app-benchmark-dex-check",
            "app-unit-tests",
            "app-roborazzi",
            "app-lint-debug",
            "lib-lint-debug",
        )
        stage1b_release_jobs = (
            "app-build",
            "app-lint-release",
            "lib-lint-release",
        )
        late_wave_jobs = (
            "app-instrumentation",
            "app-macrobenchmark",
            "import-build-compile",
            "benchmarks",
        )
        all_true_outputs = {
            "app": "true",
            "app_build": "true",
            "app_instrumentation": "true",
            "import_build": "true",
            "benchmarks": "true",
        }
        all_success = {
            "detect-changes": "success",
            "ci-helper-tests": "success",
            "core-and-mockgrid": "success",
            "android-spotless": "success",
            "lib-compile-debug": "success",
            "app-compile-debug": "success",
            "app-compile-release": "success",
            "app-checks": "success",
            "lib-unit-tests": "success",
            "app-benchmark-dex-check": "success",
            "app-unit-tests": "success",
            "app-roborazzi": "success",
            "app-lint-debug": "success",
            "lib-lint-debug": "success",
            "app-build": "success",
        }

        # 1. Green main push runs Stage-1b release jobs and all 4 late-wave jobs.
        for job_id in (*stage1b_release_jobs, *late_wave_jobs):
            self.assertTrue(
                _eval_gh_bool_expr(
                    str(self._jobs[job_id]["if"]),
                    event_name="push",
                    needs_results=all_success,
                    detect_outputs=all_true_outputs,
                ),
                f"{job_id}: expected to run when upstream jobs succeed",
            )

        # 2. Any single fast-wave failure skips all 4 late-wave jobs, while verify-gate still runs.
        # Stage-1b release jobs (app-build, app-lint-release, lib-lint-release) only gate on
        # detect-changes so they overlap with debug warm-up and Stage-2 jobs and populate release
        # caches even when an unrelated debug check fails.
        for failed_fast_job in fast_wave_jobs:
            failed_results = dict(all_success)
            failed_results[failed_fast_job] = "failure"
            for late_job_id in late_wave_jobs:
                with self.subTest(failed_fast_job=failed_fast_job, late_job=late_job_id):
                    self.assertFalse(
                        _eval_gh_bool_expr(
                            str(self._jobs[late_job_id]["if"]),
                            event_name="push",
                            needs_results=failed_results,
                            detect_outputs=all_true_outputs,
                        ),
                        f"{late_job_id}: must be skipped when {failed_fast_job} fails",
                    )
            for rel_job_id in stage1b_release_jobs:
                with self.subTest(failed_fast_job=failed_fast_job, stage1b_release_job=rel_job_id):
                    self.assertTrue(
                        _eval_gh_bool_expr(
                            str(self._jobs[rel_job_id]["if"]),
                            event_name="push",
                            needs_results=failed_results,
                            detect_outputs=all_true_outputs,
                        ),
                        f"{rel_job_id}: expected decoupled release job to run when {failed_fast_job} fails",
                    )
            self.assertTrue(
                _eval_gh_bool_expr(
                    str(self._jobs["verify-gate"]["if"]),
                    cancelled=False,
                ),
                "verify-gate must still run on non-cancelled failure",
            )

        # 2b. Pull requests keep app-compile-release, app-build (assemble_apks=False), and app-lint-release disabled.
        self.assertFalse(
            _eval_gh_bool_expr(
                str(self._jobs["app-compile-release"]["if"]),
                event_name="pull_request",
                assemble_apks=False,
                needs_results=all_success,
                detect_outputs=all_true_outputs,
            ),
            "app-compile-release must stay disabled on pull_request",
        )
        self.assertFalse(
            _eval_gh_bool_expr(
                str(self._jobs["app-build"]["if"]),
                event_name="pull_request",
                assemble_apks=False,
                needs_results=all_success,
                detect_outputs=all_true_outputs,
            ),
            "app-build must stay disabled on pull_request when assemble_apks is false",
        )
        self.assertFalse(
            _eval_gh_bool_expr(
                str(self._jobs["app-lint-release"]["if"]),
                event_name="pull_request",
                assemble_apks=False,
                needs_results=all_success,
                detect_outputs=all_true_outputs,
            ),
            "app-lint-release must stay disabled on pull_request",
        )

        # 2c. Failed detect-changes (including guardrail failure) skips all Stage-1b and late-wave jobs while verify-gate still runs.
        failed_detect_results = dict(all_success)
        failed_detect_results["detect-changes"] = "failure"
        for job_id in (*stage1b_release_jobs, *late_wave_jobs):
            with self.subTest(failed_detect_job=job_id):
                self.assertFalse(
                    _eval_gh_bool_expr(
                        str(self._jobs[job_id]["if"]),
                        event_name="push",
                        needs_results=failed_detect_results,
                        detect_outputs=all_true_outputs,
                    ),
                    f"{job_id}: must be skipped when detect-changes fails",
                )
        self.assertTrue(
            _eval_gh_bool_expr(
                str(self._jobs["verify-gate"]["if"]),
                cancelled=False,
            ),
            "verify-gate must still run when detect-changes fails",
        )

        # 3. Selective PR with unrelated fast-wave jobs skipped does not block path-filtered downstream jobs.
        pr_skipped_results = {
            "detect-changes": "success",
            "ci-helper-tests": "skipped",
            "core-and-mockgrid": "success",
            "android-spotless": "skipped",
            "lib-compile-debug": "skipped",
            "app-compile-debug": "skipped",
            "app-checks": "skipped",
            "lib-unit-tests": "skipped",
            "app-benchmark-dex-check": "skipped",
            "app-unit-tests": "skipped",
            "app-roborazzi": "skipped",
            "app-lint-debug": "skipped",
            "lib-lint-debug": "skipped",
            "app-build": "skipped",
        }
        self.assertTrue(
            _eval_gh_bool_expr(
                str(self._jobs["benchmarks"]["if"]),
                event_name="pull_request",
                assemble_apks=False,
                needs_results=pr_skipped_results,
                detect_outputs={"benchmarks": "true"},
            ),
            "benchmarks must still run on a core-only PR where Android fast-wave jobs are skipped",
        )
        self.assertTrue(
            _eval_gh_bool_expr(
                str(self._jobs["import-build-compile"]["if"]),
                event_name="pull_request",
                assemble_apks=False,
                needs_results=pr_skipped_results,
                detect_outputs={"import_build": "true"},
            ),
            "import-build-compile must still run when unrelated fast-wave jobs are skipped",
        )

        # 4. ci.yml verify job cancel-in-progress cancels superseded PR and merge-group
        # runs; main pushes and manual workflow_dispatch finish without cancellation,
        # while main-static-guardrails runs in its own ref-scoped concurrency group.
        ci_wf = _load_workflow(CI_YML)
        self.assertNotIn("concurrency", ci_wf)
        ci_cancel_expr = str((ci_wf["jobs"]["verify"].get("concurrency") or {}).get("cancel-in-progress") or "")
        self.assertTrue(_eval_gh_bool_expr(ci_cancel_expr, event_name="pull_request", ref="refs/pull/42/merge"))
        self.assertFalse(_eval_gh_bool_expr(ci_cancel_expr, event_name="push", ref="refs/heads/main"))
        self.assertTrue(_eval_gh_bool_expr(ci_cancel_expr, event_name="merge_group", ref="refs/heads/gh-readonly-queue/main/pr-42"))
        self.assertFalse(_eval_gh_bool_expr(ci_cancel_expr, event_name="workflow_dispatch", ref="refs/heads/main"))

    def test_app_build_guards_arm64_instrumentation_and_benchmark_task_graphs_dry_run(
        self,
    ) -> None:
        app_build_steps = self._jobs["app-build"]["steps"]
        dry_run_steps = [
            step
            for step in app_build_steps
            if isinstance(step, dict)
            and "--dry-run" in str(step.get("run") or "")
            and "arm64-v8a" in str(step.get("run") or "")
        ]
        self.assertEqual(
            len(dry_run_steps),
            1,
            "Expected app-build to include a dedicated ARM64 instrumentation/benchmark --dry-run guard step",
        )
        run_script = str(dry_run_steps[0]["run"])
        for expected in (
            "--init-script tools/ci/gradle-cache-retention.init.gradle.kts",
            ":app:assembleDebug",
            ":app:assembleDebugAndroidTest",
            "-Plinkpoint.debugAbis=arm64-v8a",
            ":app:assembleBenchmark",
            ":macrobenchmark:assembleBenchmark",
            "-Plinkpoint.benchmarkAbis=arm64-v8a",
            "--dependency-verification=strict",
            "-Dorg.gradle.unsafe.isolated-projects=false",
            "--no-configuration-cache",
            "--dry-run",
        ):
            self.assertIn(expected, run_script)
        self.assertNotIn("-Plinkpoint.ccachePath=", run_script)

    def test_macrobenchmark_ratchet_and_guardrails_visibility_wiring(self) -> None:
        guardrails_steps = self._jobs["detect-changes"]["steps"]
        guardrails_run = "\n".join(str(step.get("run") or "") for step in guardrails_steps)
        self.assertIn("./tools/ci/check_repo_guardrails.sh", guardrails_run)

        macro_steps = self._jobs["app-macrobenchmark"]["steps"]
        report_steps = [s for s in macro_steps if s.get("id") == "macrobenchmark-report"]
        self.assertEqual(len(report_steps), 1)
        report_run = str(report_steps[0].get("run") or "")
        self.assertIn("tools/ci/device_baseline_ratchet.py", report_run)
        self.assertIn("tools/ci/device_baseline_ratchet.json", report_run)
        self.assertIn("emulatorMacrobenchmarkFailOnNew", report_run)
        self.assertIn("FAIL_ON_NEW_ARGS+=(--fail-on-new)", report_run)
        self.assertNotIn("EMULATOR_MACROBENCHMARK_FAIL_ON_NEW: '0'", report_run)

    def test_setup_android_gmd_defaults_fresh_install_and_nightly_soak_workflows_isolate_backends(
        self,
    ) -> None:
        gmd_action = _load_workflow(
            REPO_ROOT / ".github" / "actions" / "setup-android-gmd" / "action.yml"
        )
        use_cache_input = (gmd_action.get("inputs") or {}).get("use-cache") or {}
        self.assertEqual(str(use_cache_input.get("default") or ""), "false")

        gmd_steps = gmd_action["runs"]["steps"]
        restore_step = next(s for s in gmd_steps if s.get("id") == "restore-android-gmd")
        save_step = next(s for s in gmd_steps if s.get("id") == "save-android-gmd")
        self.assertIn("inputs.use-cache == 'true'", str(restore_step.get("if") or ""))
        self.assertIn("inputs.use-cache == 'true'", str(save_step.get("if") or ""))

        for (
            workflow_path,
            step_id,
            slice_dir,
            log_path,
            filament_method,
            gles_method,
            filament_crossing_method,
            gles_crossing_method,
        ) in (
            (
                PSS_SOAK_BASELINE_REFRESH_YML,
                "pss-soak-tests",
                "build/reports/pss-soak-slices",
                "build/reports/pss-soak-gradle.log",
                "filamentMultiTeleportPssSoakAndTrimReclamation",
                "glesMultiTeleportPssSoakAndTrimReclamation",
                "filamentRegionCrossingPssSoakAndTrimReclamation",
                "glesRegionCrossingPssSoakAndTrimReclamation",
            ),
            (
                THERMAL_STABILITY_BASELINE_REFRESH_YML,
                "thermal-stability-tests",
                "build/reports/thermal-stability-slices",
                "build/reports/thermal-stability-gradle.log",
                "filamentThermalStabilityAndDiagnosticsExport",
                "glesThermalStabilityAndDiagnosticsExport",
                "filamentRegionCrossingThermalStabilityAndDiagnosticsExport",
                "glesRegionCrossingThermalStabilityAndDiagnosticsExport",
            ),
        ):
            wf = _load_workflow(workflow_path)
            steps = next(iter(wf["jobs"].values()))["steps"]
            test_step = next(s for s in steps if isinstance(s, dict) and s.get("id") == step_id)
            run_script = str(test_step.get("run") or "")
            self.assertIn("tools/ci/run_gmd_slices.py", run_script)
            self.assertIn(":app:pixel6Api34AtdSetup", run_script)
            self.assertIn(":app:pixel6Api34AtdDebugAndroidTest", run_script)
            self.assertIn(filament_method, run_script)
            self.assertIn(gles_method, run_script)
            self.assertIn(filament_crossing_method, run_script)
            self.assertIn(gles_crossing_method, run_script)

            junit_step = next(
                s
                for s in steps
                if isinstance(s, dict) and "tools/ci/report_junit.py" in str(s.get("run") or "")
            )
            self.assertIn(f"--slices-dir {slice_dir}", str(junit_step.get("run") or ""))

            stub_gradlew = (
                "#!/usr/bin/env bash\n"
                "set -euo pipefail\n"
                'if [[ "$*" == *":app:pixel6Api34AtdSetup"* ]]; then\n'
                '  echo "STUB_GMD_SETUP_OK"\n'
                "  exit 0\n"
                "fi\n"
                'slice="unit"\n'
                'if [[ "$*" == *"' + filament_method + '"* ]]; then\n'
                '  slice="filament"\n'
                'elif [[ "$*" == *"' + gles_method + '"* ]]; then\n'
                '  slice="gles"\n'
                'elif [[ "$*" == *"' + filament_crossing_method + '"* ]]; then\n'
                '  slice="filament-region-crossing"\n'
                'elif [[ "$*" == *"' + gles_crossing_method + '"* ]]; then\n'
                '  slice="gles-region-crossing"\n'
                "fi\n"
                'junit_dir="app/build/outputs/androidTest-results/managedDevice/debug/pixel6Api34Atd"\n'
                'html_dir="app/build/reports/androidTests/managedDevice/debug/pixel6Api34Atd"\n'
                'addl_dir="app/build/outputs/managed_device_android_test_additional_output"\n'
                'rm -rf "$junit_dir" "$html_dir" "$addl_dir"\n'
                'mkdir -p "$junit_dir" "$html_dir" "$addl_dir"\n'
                'printf "<testsuite name=\\"%s\\"/>\\n" "$slice" > "${junit_dir}/TEST-${slice}.xml"\n'
                'printf "<html>%s</html>\\n" "$slice" > "${html_dir}/${slice}.html"\n'
                'printf "{\\"slice\\":\\"%s\\"}\\n" "$slice" > "${addl_dir}/${slice}.json"\n'
                'slice_env="${slice//-/_}"\n'
                'rc_var="STUB_${slice_env^^}_RC"\n'
                'rc="${!rc_var:-0}"\n'
                'echo "STUB_SLICE=${slice} RC=${rc}"\n'
                'exit "$rc"\n'
            )

            scenarios = (
                (
                    "all_pass",
                    {
                        "STUB_UNIT_RC": "0",
                        "STUB_FILAMENT_RC": "0",
                        "STUB_GLES_RC": "0",
                        "STUB_FILAMENT_REGION_CROSSING_RC": "0",
                        "STUB_GLES_REGION_CROSSING_RC": "0",
                    },
                    0,
                ),
                (
                    "unit_fails",
                    {
                        "STUB_UNIT_RC": "1",
                        "STUB_FILAMENT_RC": "0",
                        "STUB_GLES_RC": "0",
                        "STUB_FILAMENT_REGION_CROSSING_RC": "0",
                        "STUB_GLES_REGION_CROSSING_RC": "0",
                    },
                    1,
                ),
                (
                    "filament_fails",
                    {
                        "STUB_UNIT_RC": "0",
                        "STUB_FILAMENT_RC": "137",
                        "STUB_GLES_RC": "0",
                        "STUB_FILAMENT_REGION_CROSSING_RC": "0",
                        "STUB_GLES_REGION_CROSSING_RC": "0",
                    },
                    137,
                ),
                (
                    "gles_fails",
                    {
                        "STUB_UNIT_RC": "0",
                        "STUB_FILAMENT_RC": "0",
                        "STUB_GLES_RC": "2",
                        "STUB_FILAMENT_REGION_CROSSING_RC": "0",
                        "STUB_GLES_REGION_CROSSING_RC": "0",
                    },
                    2,
                ),
                (
                    "filament_region_crossing_fails",
                    {
                        "STUB_UNIT_RC": "0",
                        "STUB_FILAMENT_RC": "0",
                        "STUB_GLES_RC": "0",
                        "STUB_FILAMENT_REGION_CROSSING_RC": "3",
                        "STUB_GLES_REGION_CROSSING_RC": "0",
                    },
                    3,
                ),
                (
                    "all_fail",
                    {
                        "STUB_UNIT_RC": "1",
                        "STUB_FILAMENT_RC": "2",
                        "STUB_GLES_RC": "3",
                        "STUB_FILAMENT_REGION_CROSSING_RC": "4",
                        "STUB_GLES_REGION_CROSSING_RC": "137",
                    },
                    137,
                ),
            )
            for scenario_name, slice_rcs, expected_rc in scenarios:
                with self.subTest(workflow=workflow_path.name, scenario=scenario_name):
                    with tempfile.TemporaryDirectory() as tmp:
                        tmp_path = Path(tmp)
                        (tmp_path / "tools").mkdir(parents=True, exist_ok=True)
                        (tmp_path / "tools" / "ci").symlink_to(REPO_ROOT / "tools" / "ci")
                        gradlew_path = tmp_path / "gradlew"
                        gradlew_path.write_text(stub_gradlew, encoding="utf-8")
                        gradlew_path.chmod(0o755)

                        env = os.environ.copy()
                        env.update(slice_rcs)
                        proc = subprocess.run(
                            ["bash", "-c", run_script],
                            cwd=tmp_path,
                            env=env,
                            capture_output=True,
                            text=True,
                            check=False,
                        )
                        self.assertEqual(
                            proc.returncode,
                            expected_rc,
                            msg=(
                                f"{workflow_path.name} ({scenario_name}) returned {proc.returncode}, "
                                f"expected {expected_rc}.\nstdout:\n{proc.stdout}\nstderr:\n{proc.stderr}"
                            ),
                        )

                        gradle_log = tmp_path / log_path
                        self.assertTrue(gradle_log.is_file(), msg=f"Missing Gradle log {log_path}")
                        log_text = gradle_log.read_text(encoding="utf-8")
                        self.assertIn("STUB_GMD_SETUP_OK", log_text)
                        for slice_name, rc_env_key in (
                            ("unit", "STUB_UNIT_RC"),
                            ("filament", "STUB_FILAMENT_RC"),
                            ("gles", "STUB_GLES_RC"),
                            ("filament-region-crossing", "STUB_FILAMENT_REGION_CROSSING_RC"),
                            ("gles-region-crossing", "STUB_GLES_REGION_CROSSING_RC"),
                        ):
                            expected_slice_rc = slice_rcs[rc_env_key]
                            self.assertIn(f"STUB_SLICE={slice_name} RC={expected_slice_rc}", log_text)
                            self.assertIn(f"Finished slice: {slice_name} (rc={expected_slice_rc})", log_text)
                            slice_root = tmp_path / slice_dir / slice_name
                            self.assertTrue(
                                (slice_root / "diagnostics").is_dir(),
                                msg=f"Missing diagnostics directory for slice {slice_name}",
                            )
                            self.assertTrue(
                                (slice_root / "gradle.log").is_file(),
                                msg=f"Missing per-slice gradle.log for slice {slice_name}",
                            )
                            self.assertIn(
                                f"STUB_SLICE={slice_name} RC={expected_slice_rc}",
                                (slice_root / "gradle.log").read_text(encoding="utf-8"),
                            )
                            self.assertTrue(
                                (
                                    tmp_path
                                    / "app/build/outputs/androidTest-results/managedDevice/debug/pixel6Api34Atd"
                                    / slice_name
                                    / f"TEST-{slice_name}.xml"
                                ).is_file(),
                                msg=f"Missing rehydrated JUnit XML for slice {slice_name}",
                            )
                            self.assertTrue(
                                (
                                    tmp_path
                                    / "app/build/reports/androidTests/managedDevice/debug/pixel6Api34Atd"
                                    / slice_name
                                    / f"{slice_name}.html"
                                ).is_file(),
                                msg=f"Missing rehydrated HTML report for slice {slice_name}",
                            )
                            self.assertTrue(
                                (
                                    tmp_path
                                    / "app/build/outputs/managed_device_android_test_additional_output"
                                    / slice_name
                                    / f"{slice_name}.json"
                                ).is_file(),
                                msg=f"Missing rehydrated additional output for slice {slice_name}",
                            )

    def test_detect_changes_outputs_declare_fail_closed_fallbacks(self) -> None:
        outputs = self._jobs["detect-changes"].get("outputs")
        self.assertIsInstance(outputs, dict)
        assert isinstance(outputs, dict)
        self.assertIn("duplicate_pr", outputs)
        self.assertGreater(len(outputs), 2)

        for key, raw_value in outputs.items():
            value = str(raw_value).strip()
            with self.subTest(output=key):
                self.assertTrue(
                    value.startswith("${{") and value.endswith("}}"),
                    f"detect-changes output {key!r} must be a GitHub Actions expression: {value!r}",
                )
                inner = value[3:-2].strip()
                if key == "duplicate_pr":
                    self.assertTrue(
                        inner.endswith("|| 'false'"),
                        f"detect-changes output 'duplicate_pr' must default to 'false': {value!r}",
                    )
                    self.assertEqual(
                        value,
                        "${{ steps.duplicate-guard.outputs.duplicate_pr || 'false' }}",
                    )
                else:
                    self.assertEqual(
                        value,
                        f"${{{{ steps.changes.outputs.{key} || 'false' }}}}",
                    )

    def test_cache_restore_and_save_pairs_use_identical_paths(self) -> None:
        def _normalize_cache_paths(step: dict) -> list[str]:
            return [
                line.strip()
                for line in str((step.get("with") or {}).get("path") or "").splitlines()
                if line.strip()
            ]

        checked_pairs = 0
        checked_jobs: set[str] = set()
        for job_id, job in sorted(self._jobs.items()):
            if not isinstance(job, dict):
                continue
            steps = job.get("steps") or []
            if not isinstance(steps, list):
                continue
            restores_by_key: dict[str, list[dict]] = {}
            for step in steps:
                if not isinstance(step, dict):
                    continue
                uses = str(step.get("uses") or "")
                if not uses.startswith("actions/cache/restore@"):
                    continue
                key = str((step.get("with") or {}).get("key") or "").strip()
                if key:
                    restores_by_key.setdefault(key, []).append(step)

            for step in steps:
                if not isinstance(step, dict):
                    continue
                uses = str(step.get("uses") or "")
                if not uses.startswith("actions/cache/save@"):
                    continue
                key = str((step.get("with") or {}).get("key") or "").strip()
                matching_restores = restores_by_key.get(key)
                if not matching_restores:
                    continue
                save_paths = _normalize_cache_paths(step)
                save_name = str(step.get("name") or step.get("id") or "<unnamed save>")
                for restore_step in matching_restores:
                    restore_paths = _normalize_cache_paths(restore_step)
                    restore_name = str(
                        restore_step.get("name") or restore_step.get("id") or "<unnamed restore>"
                    )
                    with self.subTest(job=job_id, key=key, restore=restore_name, save=save_name):
                        self.assertEqual(
                            save_paths,
                            restore_paths,
                            (
                                f"{job_id}: actions/cache/save step {save_name!r} and "
                                f"actions/cache/restore step {restore_name!r} share key {key!r} "
                                "but use different path inputs"
                            ),
                        )
                    checked_pairs += 1
                    checked_jobs.add(job_id)

        self.assertGreater(checked_pairs, 0, "Expected at least one restore/save cache pair")
        for job_id in DEDICATED_LINT_BUILD_CACHE_WRITERS:
            self.assertIn(
                job_id,
                checked_jobs,
                f"{job_id}: expected dedicated lint build-cache restore/save pair to be verified",
            )

    def test_all_workflow_and_action_cache_save_steps_set_continue_on_error_true(self) -> None:
        workflow_files = sorted((REPO_ROOT / ".github" / "workflows").glob("*.yml"))
        action_files = sorted((REPO_ROOT / ".github" / "actions").glob("*/action.yml"))
        all_files = workflow_files + action_files
        self.assertTrue(all_files, "Expected workflow and composite action YAML files")

        save_step_count = 0
        unprotected: list[str] = []
        for path in all_files:
            rel_path = path.relative_to(REPO_ROOT).as_posix()
            doc = _load_workflow(path)
            if not isinstance(doc, dict):
                continue
            step_groups: list[tuple[str, list]] = []
            jobs = doc.get("jobs")
            if isinstance(jobs, dict):
                for job_id, job in jobs.items():
                    if isinstance(job, dict) and isinstance(job.get("steps"), list):
                        step_groups.append((f"job {job_id}", job["steps"]))
            runs = doc.get("runs")
            if isinstance(runs, dict) and isinstance(runs.get("steps"), list):
                step_groups.append(("composite", runs["steps"]))

            for group_label, steps in step_groups:
                for idx, step in enumerate(steps):
                    if not isinstance(step, dict):
                        continue
                    uses = str(step.get("uses") or "").strip()
                    if not uses.startswith("actions/cache/save@"):
                        continue
                    save_step_count += 1
                    self.assertEqual(
                        uses,
                        f"actions/cache/save@{EXPECTED_CACHE_SHA}",
                        f"{rel_path} ({group_label}, step #{idx + 1}): expected pinned actions/cache/save SHA",
                    )
                    if step.get("continue-on-error") is not True:
                        step_name = step.get("name") or f"step #{idx + 1}"
                        unprotected.append(f"{rel_path} ({group_label}, {step_name!r})")

        self.assertGreaterEqual(save_step_count, 49)
        self.assertEqual(
            unprotected,
            [],
            f"All actions/cache/save steps must set continue-on-error: true; unprotected: {unprotected}",
        )

    def test_all_late_wave_jobs_gate_on_core_and_mockgrid(self) -> None:
        expected_gate = (
            "(needs.core-and-mockgrid.result == 'success' || "
            "needs.core-and-mockgrid.result == 'skipped')"
        )
        for job_id in (
            "app-instrumentation",
            "app-macrobenchmark",
            "import-build-compile",
            "benchmarks",
        ):
            with self.subTest(late_wave_job=job_id):
                job = self._jobs[job_id]
                needs = job.get("needs") or []
                job_if = str(job.get("if") or "")
                self.assertIn("core-and-mockgrid", needs)
                self.assertIn(expected_gate, job_if)
                self.assertNotIn("repo-guardrails", needs)
                self.assertNotIn("needs.repo-guardrails", job_if)
        for job_id, expected_needs in (
            ("app-compile-release", ["detect-changes"]),
            ("app-lint-release", ["detect-changes", "app-compile-release"]),
            ("lib-lint-release", ["detect-changes", "app-compile-release"]),
            ("app-build", ["detect-changes"]),
        ):
            with self.subTest(stage1b_release_job=job_id):
                job = self._jobs[job_id]
                needs = job.get("needs") or []
                job_if = str(job.get("if") or "")
                self.assertEqual(needs, expected_needs)
                self.assertNotIn("core-and-mockgrid", needs)
                self.assertNotIn("repo-guardrails", needs)
                self.assertNotIn("needs.repo-guardrails", job_if)

    def test_warm_lint_caches_workflow_and_retention_contracts(self) -> None:
        warm_wf_path = REPO_ROOT / ".github" / "workflows" / "warm-lint-caches.yml"
        self.assertTrue(warm_wf_path.is_file(), "Expected .github/workflows/warm-lint-caches.yml")
        warm_wf = _load_workflow(warm_wf_path)
        on_cfg = warm_wf.get("on") or warm_wf.get("true") or {}
        self.assertIn("schedule", on_cfg)
        self.assertIn("workflow_dispatch", on_cfg)
        concurrency = warm_wf.get("concurrency") or {}
        self.assertIs(concurrency.get("cancel-in-progress"), False)

        jobs = warm_wf.get("jobs") or {}
        sched_crons = [str(entry.get("cron") or "").strip() for entry in (on_cfg.get("schedule") or []) if isinstance(entry, dict)]
        self.assertTrue(
            any("/4 * * *" in cron for cron in sched_crons),
            f"warm-lint-caches.yml must run on a 4-hour schedule (got {sched_crons!r})",
        )

        expected_build_force_guard = (
            "(steps.restore-build-cache.outputs.cache-hit != 'true' || "
            "inputs.force_refresh == true)"
        )
        expected_library_modules = (
            ":viewer-contracts",
            ":world",
            ":viewer-data",
            ":media-audio",
            ":viewer-host",
            ":viewer-theme",
            ":viewer-ui-state",
            ":viewer-ui-components",
            ":viewer-host-ui",
            ":feature-build-studio",
            ":feature-settings",
            ":feature-inventory",
            ":feature-social",
            ":feature-world-tools",
        )
        for job_id, expected_scope, expected_build_fallbacks in (
            (
                "warm-app-debug",
                "app-debug",
                ["app-debug-", "lib-debug-", "app-build-", "core-"],
            ),
            (
                "warm-lib-debug",
                "lib-debug",
                ["lib-debug-", "app-debug-", "app-build-", "core-"],
            ),
        ):
            with self.subTest(warm_build_job=job_id):
                self.assertIn(job_id, jobs)
                job = jobs[job_id]
                self.assertEqual(job.get("if"), "github.ref == 'refs/heads/main'")
                steps = job.get("steps") or []
                restore_build_step = next(
                    (
                        s
                        for s in steps
                        if isinstance(s, dict) and s.get("id") == "restore-build-cache"
                    ),
                    None,
                )
                self.assertIsNotNone(restore_build_step)
                assert restore_build_step is not None
                self.assertEqual(
                    restore_build_step["with"]["key"],
                    f"gradle-build-cache-v2-${{{{ runner.os }}}}-{expected_scope}-${{{{ github.sha }}}}-${{{{ github.run_attempt }}}}",
                )
                self.assertEqual(
                    [
                        line.strip()
                        for line in str(restore_build_step["with"].get("restore-keys") or "").splitlines()
                        if line.strip()
                    ],
                    [
                        f"gradle-build-cache-v2-${{{{ runner.os }}}}-{prefix}"
                        for prefix in expected_build_fallbacks
                    ],
                )
                setup_gradle_steps = [
                    s
                    for s in steps
                    if isinstance(s, dict)
                    and str(s.get("uses") or "").startswith("gradle/actions/setup-gradle@")
                ]
                self.assertEqual(len(setup_gradle_steps), 1)
                self.assertIs(setup_gradle_steps[0]["with"].get("cache-read-only"), True)
                self.assertEqual(
                    setup_gradle_steps[0]["with"].get("gradle-home-cache-excludes"),
                    "caches/build-cache-1",
                )

                gradle_steps = [
                    s for s in steps if isinstance(s, dict) and "./gradlew" in str(s.get("run") or "")
                ]
                self.assertEqual(len(gradle_steps), 1)
                gradle_run = str(gradle_steps[0].get("run") or "")
                self.assertIn("--dependency-verification=strict", gradle_run)
                self.assertIn("-Plinkpoint.enableSpotless=false", gradle_run)
                self.assertIn("-Plinkpoint.skipNativeBuild=true", gradle_run)
                if job_id == "warm-lib-debug":
                    for module in expected_library_modules:
                        self.assertIn(f"{module}:compileDebugKotlin", gradle_run)
                        self.assertIn(f"{module}:compileDebugUnitTestKotlin", gradle_run)

                prune_steps = [
                    s
                    for s in steps
                    if isinstance(s, dict)
                    and "tools/ci/prune_gradle_build_cache.py" in str(s.get("run") or "")
                ]
                self.assertEqual(len(prune_steps), 1)
                prune_if = str(prune_steps[0].get("if") or "")
                self.assertIn(expected_build_force_guard, prune_if)
                self.assertIn("always()", prune_if)
                self.assertIn("!cancelled()", prune_if)
                self.assertIn("github.ref == 'refs/heads/main'", prune_if)

                save_steps = [
                    s
                    for s in steps
                    if isinstance(s, dict)
                    and s.get("uses") == f"actions/cache/save@{EXPECTED_CACHE_SHA}"
                ]
                self.assertEqual(len(save_steps), 1)
                self.assertIs(save_steps[0].get("continue-on-error"), True)
                save_if = str(save_steps[0].get("if") or "")
                self.assertIn(expected_build_force_guard, save_if)
                self.assertIn("always()", save_if)
                self.assertIn("!cancelled()", save_if)
                self.assertIn("github.ref == 'refs/heads/main'", save_if)
                self.assertEqual(
                    save_steps[0]["with"]["key"],
                    (
                        f"gradle-build-cache-v2-${{{{ runner.os }}}}-{expected_scope}-"
                        "${{ github.sha }}-${{ github.run_attempt }}"
                        "${{ inputs.force_refresh == true && format('-{0}', github.run_id) || '' }}"
                    ),
                )

        expected_force_guard = (
            "(steps.restore-lint-build-cache.outputs.cache-hit != 'true' || "
            "inputs.force_refresh == true)"
        )
        for job_id, expected_scope, expected_build_scope, expected_build_fallbacks in (
            (
                "warm-app-lint-debug",
                "app-lint-debug",
                "app-debug",
                ["app-debug-", "lib-debug-", "app-build-", "core-"],
            ),
            (
                "warm-lib-lint-debug",
                "lib-lint-debug",
                "lib-debug",
                ["lib-debug-", "app-debug-", "app-build-", "core-"],
            ),
        ):
            with self.subTest(warm_job=job_id):
                self.assertIn(job_id, jobs)
                job = jobs[job_id]
                self.assertEqual(job.get("needs"), ["warm-app-debug"])
                self.assertEqual(job.get("if"), "${{ !cancelled() && github.ref == 'refs/heads/main' }}")
                steps = job.get("steps") or []
                restore_build_step = next(
                    s for s in steps if isinstance(s, dict) and s.get("id") == "restore-build-cache"
                )
                self.assertEqual(
                    restore_build_step["with"]["key"],
                    f"gradle-build-cache-v2-${{{{ runner.os }}}}-{expected_build_scope}-${{{{ github.sha }}}}-${{{{ github.run_attempt }}}}",
                )
                self.assertEqual(
                    [
                        line.strip()
                        for line in str(restore_build_step["with"].get("restore-keys") or "").splitlines()
                        if line.strip()
                    ],
                    [
                        f"gradle-build-cache-v2-${{{{ runner.os }}}}-{prefix}"
                        for prefix in expected_build_fallbacks
                    ],
                )
                gradle_steps = [
                    s for s in steps if isinstance(s, dict) and "./gradlew" in str(s.get("run") or "")
                ]
                self.assertEqual(len(gradle_steps), 1)
                gradle_run = str(gradle_steps[0].get("run") or "")
                self.assertIn("--dependency-verification=strict", gradle_run)
                self.assertIn("-Plinkpoint.enableSpotless=false", gradle_run)

                package_steps = [
                    s for s in steps if isinstance(s, dict) and s.get("id") == "package-lint-build-cache-delta"
                ]
                self.assertEqual(len(package_steps), 1)
                package_if = str(package_steps[0].get("if") or "")
                self.assertIn(expected_force_guard, package_if)
                self.assertIn("always()", package_if)
                self.assertIn("!cancelled()", package_if)
                self.assertIn("github.ref == 'refs/heads/main'", package_if)
                self.assertIn("steps.restore-lint-build-cache.outcome == 'success'", package_if)
                self.assertIn(f"steps.{job_id}-gradle.outcome != 'skipped'", package_if)

                prune_steps = [
                    s
                    for s in steps
                    if isinstance(s, dict)
                    and "tools/ci/prune_gradle_build_cache.py" in str(s.get("run") or "")
                ]
                self.assertEqual(len(prune_steps), 1)
                prune_if = str(prune_steps[0].get("if") or "")
                self.assertIn(expected_force_guard, prune_if)
                self.assertIn("always()", prune_if)
                self.assertIn("!cancelled()", prune_if)
                self.assertIn("github.ref == 'refs/heads/main'", prune_if)
                self.assertIn("steps.restore-lint-build-cache.outcome == 'success'", prune_if)
                self.assertIn("steps.package-lint-build-cache-delta.outputs.has_entries == 'true'", prune_if)

                save_steps = [
                    s
                    for s in steps
                    if isinstance(s, dict)
                    and s.get("uses") == f"actions/cache/save@{EXPECTED_CACHE_SHA}"
                ]
                self.assertEqual(len(save_steps), 1)
                self.assertIs(save_steps[0].get("continue-on-error"), True)
                save_if = str(save_steps[0].get("if") or "")
                self.assertIn(expected_force_guard, save_if)
                self.assertIn("always()", save_if)
                self.assertIn("!cancelled()", save_if)
                self.assertIn("github.ref == 'refs/heads/main'", save_if)
                self.assertIn("steps.restore-lint-build-cache.outcome == 'success'", save_if)
                self.assertIn("steps.package-lint-build-cache-delta.outputs.has_entries == 'true'", save_if)
                save_key = str(save_steps[0]["with"]["key"])
                self.assertTrue(
                    save_key.startswith(f"gradle-build-cache-v2-${{{{ runner.os }}}}-{expected_scope}-"),
                    f"{job_id}: save key must keep canonical prefix, got {save_key!r}",
                )
                self.assertEqual(
                    save_key,
                    (
                        f"gradle-build-cache-v2-${{{{ runner.os }}}}-{expected_scope}-"
                        "${{ github.sha }}-${{ github.run_attempt }}"
                        "${{ inputs.force_refresh == true && format('-{0}', github.run_id) || '' }}"
                    ),
                )

        for job_id in DEDICATED_LINT_BUILD_CACHE_WRITERS:
            with self.subTest(dedicated_lint_retention=job_id):
                steps = self._jobs[job_id]["steps"]
                prune_steps = [
                    s
                    for s in steps
                    if isinstance(s, dict)
                    and "tools/ci/prune_gradle_build_cache.py" in str(s.get("run") or "")
                ]
                self.assertEqual(len(prune_steps), 1)
                self.assertIn("--max-age-days 7", str(prune_steps[0].get("run") or ""))
                gradle_steps = [
                    s for s in steps if isinstance(s, dict) and "./gradlew" in str(s.get("run") or "")
                ]
                self.assertEqual(len(gradle_steps), 1)
                self.assertIn("RESTORED_LINT_CACHE_KEY", gradle_steps[0].get("env") or {})
                self.assertIn("RESTORED_LINT_CACHE_KEY", str(gradle_steps[0].get("run") or ""))

    def test_app_macrobenchmark_emulator_coverage_notice_detects_numeric_fallback(self) -> None:
        steps = self._jobs["app-macrobenchmark"]["steps"]
        notice_steps = [
            s
            for s in steps
            if isinstance(s, dict) and s.get("name") == "Publish emulator hardware coverage notice"
        ]
        self.assertEqual(len(notice_steps), 1)
        run_script = str(notice_steps[0].get("run") or "")
        self.assertIn("is_macrobenchmark_cpu_fallback", run_script)

        def _run_notice_script(
            benchmark_files: dict[str, str | dict | list],
            junit_files: dict[str, str] | None = None,
        ) -> tuple[subprocess.CompletedProcess[str], str]:
            with tempfile.TemporaryDirectory() as tmp:
                tmp_path = Path(tmp)
                (tmp_path / "tools").mkdir(parents=True, exist_ok=True)
                os.symlink(REPO_ROOT / "tools" / "ci", tmp_path / "tools" / "ci")

                out_root = (
                    tmp_path
                    / "macrobenchmark"
                    / "build"
                    / "outputs"
                    / "managed_device_android_test_additional_output"
                    / "pixel6Api34Atd"
                )
                out_root.mkdir(parents=True, exist_ok=True)
                for rel_name, content in benchmark_files.items():
                    file_path = out_root / rel_name
                    file_path.parent.mkdir(parents=True, exist_ok=True)
                    if isinstance(content, str):
                        file_path.write_text(content, encoding="utf-8")
                    else:
                        file_path.write_text(json.dumps(content), encoding="utf-8")

                if junit_files:
                    xml_root = (
                        tmp_path
                        / "macrobenchmark"
                        / "build"
                        / "outputs"
                        / "androidTest-results"
                        / "managedDevice"
                        / "benchmark"
                        / "pixel6Api34Atd"
                    )
                    xml_root.mkdir(parents=True, exist_ok=True)
                    for rel_name, xml_content in junit_files.items():
                        xml_path = xml_root / rel_name
                        xml_path.parent.mkdir(parents=True, exist_ok=True)
                        xml_path.write_text(xml_content, encoding="utf-8")

                summary_file = tmp_path / "step_summary.md"
                env = os.environ.copy()
                env["GITHUB_STEP_SUMMARY"] = str(summary_file)
                proc = subprocess.run(
                    ["bash", "-euo", "pipefail", "-c", run_script],
                    cwd=str(tmp_path),
                    env=env,
                    capture_output=True,
                    text=True,
                    check=False,
                )
                summary_text = (
                    summary_file.read_text(encoding="utf-8") if summary_file.exists() else ""
                )
                return proc, summary_text

        # 1) CPU-only fallback with synthetic frameOverrunMs present -> notice published
        proc, summary = _run_notice_script(
            {
                "cpu_fallback-benchmarkData.json": {
                    "benchmarks": [
                        {
                            "name": "viewportFilamentLocalFrameTiming",
                            "metrics": {
                                "frameTimingCpuFallback": {
                                    "minimum": 1.0,
                                    "median": 1.0,
                                    "maximum": 1.0,
                                    "runs": [1.0, 1.0, 1.0],
                                },
                                "frameTimingGpuBacked": {
                                    "minimum": 0.0,
                                    "median": 0.0,
                                    "maximum": 0.0,
                                    "runs": [0.0, 0.0, 0.0],
                                },
                            },
                            "sampledMetrics": {
                                "frameDurationCpuMs": {"P50": 22.0, "P95": 31.0, "P99": 40.0},
                                "frameOverrunMs": {"P50": 5.3, "P95": 14.3, "P99": 23.3},
                            },
                        }
                    ]
                }
            }
        )
        self.assertEqual(proc.returncode, 0, msg=proc.stderr)
        self.assertIn("> [!WARNING]", summary)
        self.assertIn(
            "`ResilientFrameTimingMetric` used `TimingSource.CPU_ONLY_FALLBACK` "
            "(GPU and presentation latency excluded) for **1** benchmark case(s).",
            summary,
        )

        # 2) GPU-backed SurfaceFlinger run -> no notice published
        proc, summary = _run_notice_script(
            {
                "gpu_backed-benchmarkData.json": {
                    "benchmarks": [
                        {
                            "name": "viewportFilamentLocalFrameTiming",
                            "metrics": {
                                "frameTimingCpuFallback": {
                                    "minimum": 0.0,
                                    "median": 0.0,
                                    "maximum": 0.0,
                                    "runs": [0.0, 0.0, 0.0],
                                },
                                "frameTimingGpuBacked": {
                                    "minimum": 1.0,
                                    "median": 1.0,
                                    "maximum": 1.0,
                                    "runs": [1.0, 1.0, 1.0],
                                },
                            },
                            "sampledMetrics": {
                                "frameDurationCpuMs": {"P50": 11.0, "P95": 14.0, "P99": 16.0},
                                "frameOverrunMs": {"P50": -5.6, "P95": -2.6, "P99": -0.6},
                            },
                        }
                    ]
                }
            }
        )
        self.assertEqual(proc.returncode, 0, msg=proc.stderr)
        self.assertEqual(summary, "")

        # 3) Partial-iteration fallback + invalid/malformed JSON + skipped Vulkan XML
        proc, summary = _run_notice_script(
            {
                "broken-benchmarkData.json": "{not valid json",
                "non_object-benchmarkData.json": ["unexpected", "list"],
                "partial_fallback-benchmarkData.json": {
                    "benchmarks": [
                        "non-dict-entry",
                        {
                            "name": "viewportFilamentDensePbrFrameTiming",
                            "metrics": {
                                "frameTimingCpuFallback": {
                                    "minimum": 0.0,
                                    "median": 0.0,
                                    "maximum": 1.0,
                                    "runs": [0.0, 0.0, 1.0, 0.0, 0.0],
                                },
                                "frameTimingGpuBacked": {
                                    "minimum": 0.0,
                                    "median": 1.0,
                                    "maximum": 1.0,
                                    "runs": [1.0, 1.0, 0.0, 1.0, 1.0],
                                },
                            },
                            "sampledMetrics": {
                                "frameDurationCpuMs": {"P50": 18.0, "P95": 26.0, "P99": 32.0},
                                "frameOverrunMs": {"P50": 1.3, "P95": 9.3, "P99": 15.3},
                            },
                        },
                        {
                            "name": "startupColdBenchmark",
                            "metrics": {
                                "timeToInitialDisplayMs": {"median": 420.0},
                                "frameTimingCpuFallback": {"median": 1.0},
                            },
                        },
                    ]
                },
            },
            junit_files={
                "TEST-vulkan.xml": (
                    '<testsuite name="VulkanSuite">'
                    '<testcase classname="app.linkpoint.macrobenchmark.VulkanBenchmark" '
                    'name="vulkanHardwareFrameTiming">'
                    '<skipped message="Vulkan hardware required"/>'
                    "</testcase>"
                    "</testsuite>"
                )
            },
        )
        self.assertEqual(proc.returncode, 0, msg=proc.stderr)
        self.assertIn(
            "`ResilientFrameTimingMetric` used `TimingSource.CPU_ONLY_FALLBACK` "
            "(GPU and presentation latency excluded) for **1** benchmark case(s).",
            summary,
        )
        self.assertIn(
            "Hardware Vulkan benchmarks skipped via `assumeTrue`: **1** case(s).",
            summary,
        )


if __name__ == "__main__":
    unittest.main()
