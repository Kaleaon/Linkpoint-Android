#!/usr/bin/env python3
"""Repository-wide static workflow contract tests for GitHub Actions cache safety.

Verifies across all files in ``.github/workflows/`` that:
1. Parallel jobs (jobs with no transitive ``needs:`` ordering between them) do
   not save the same effective ``actions/cache/save`` primary key unless all
   colliding save steps set ``continue-on-error: true``.
2. Multi-leg ``strategy.matrix`` jobs do not race on a shared
   ``actions/cache/save`` primary key without ``continue-on-error: true``, a
   matrix-scoped key, or a single-leg ``if:`` guard.
3. Every ``always()`` ccache ``actions/cache/save`` step is preceded by a
   ``check-ccache`` step and gated on
   ``steps.check-ccache.outputs.has_entries == 'true'``.
4. Every non-Spotless ``./gradlew`` invocation that runs with Gradle
   configuration cache enabled passes ``-Plinkpoint.enableSpotless=false``
   (excluding intentional exemptions: ``spotlessCheck``, ``spotlessApply``,
   ``--no-configuration-cache``, ``--stop``, and ``import-build``).
5. Every ``actions/cache/save`` step targeting ``opensim-big-oar-*`` requires
   ``github.ref == 'refs/heads/main'`` in its ``if:`` guard.
6. Every ``actions/cache/save`` step in a repository workflow (including
   ``workflow_call``, ``push``, ``schedule``, and ``workflow_dispatch``
   workflows) requires ``github.ref == 'refs/heads/main'`` as a top-level
   ``&&`` clause in either the job ``if:`` or step ``if:`` guard.
7. Every ``actions/cache/restore`` step targeting
   ``~/.gradle/caches/build-cache-1`` whose ``restore-keys`` include
   ``app-debug-`` also includes ``lib-debug-`` in ``restore-keys``.
"""

from __future__ import annotations

from collections import defaultdict
import json
from pathlib import Path
import re
import shlex
import subprocess
import tempfile
import unittest

REPO_ROOT = Path(__file__).resolve().parents[2]
WORKFLOWS_DIR = REPO_ROOT / ".github" / "workflows"
ACTIONS_DIR = REPO_ROOT / ".github" / "actions"

_STEP_CACHE_KEY_REF_RE = re.compile(
    r"^\$\{\{\s*steps\.([A-Za-z0-9_-]+)\.outputs\.cache-key\s*\}\}$"
)
_MATRIX_PIN_CLAUSE_RE = re.compile(
    r"^matrix\.([A-Za-z0-9_-]+)\s*==\s*(?:'[^']+'|\"[^\"]+\")$"
)
_MAIN_REF_CLAUSE_RE = re.compile(
    r"^github\.ref\s*==\s*(?:'refs/heads/main'|\"refs/heads/main\")$"
)
_NON_PR_EVENT_CLAUSE_RE = re.compile(
    r"^github\.event_name\s*!=\s*(?:'pull_request'|\"pull_request\")$"
)
_GRADLEW_CMD_RE = re.compile(r"(?:^|[\s'\"(&|;])\./gradlew(?=$|[\s'\"])")
_ARRAY_EXPANSION_RE = re.compile(r"\$\{([A-Za-z_][A-Za-z0-9_]*)\[@\]\}")
_SPOTLESS_TASK_RE = re.compile(r"(?:^|[\s'\"(=:])spotless(?:Check|Apply)(?=$|[\s'\")])")
_STOP_FLAG_RE = re.compile(r"(?:^|[\s'\"])--stop(?=$|[\s'\"|;&])")
_NO_CONFIG_CACHE_RE = re.compile(r"(?:^|[\s'\"])--no-configuration-cache(?=$|[\s'\"|;&])")
_DRY_RUN_FLAG_RE = re.compile(r"(?:^|[\s'\"])(?:--dry-run|-m)(?=$|[\s'\"|;&])")
_PROJECT_CACHE_DIR_RE = re.compile(r"(?:^|[\s'\"])--project-cache-dir(?=$|[\s'\"=])")

_GRADLE_FLAGS_WITH_ARG = {
    "-I",
    "--init-script",
    "-x",
    "--exclude-task",
    "--project-cache-dir",
    "-g",
    "--gradle-user-home",
    "-p",
    "--project-dir",
    "-b",
    "--build-file",
    "-c",
    "--settings-file",
    "--args",
    "--tests",
    "--console",
    "--warning-mode",
    "--dependency-verification",
}
_SHELL_CONTROL_TOKENS = {"|", "||", "&&", ";", "&", ">", ">>", "<", "2>&1", "1>&2"}
_ISOLATED_PROJECTS_FALSE_RE = re.compile(
    r"(?:^|[\s'\"])-Dorg\.gradle\.unsafe\.isolated-projects=false(?=$|[\s'\"|;&])"
)
_ISOLATED_PROJECTS_PROP_RE = re.compile(
    r"^\s*org\.gradle\.unsafe\.isolated-projects\s*=\s*true\s*$"
)


def _strip_gh_expr(expr: str) -> str:
    stripped = expr.strip()
    if stripped.startswith("${{") and stripped.endswith("}}"):
        return stripped[3:-2].strip()
    return stripped


def _split_top_level_and_clauses(step_if: str) -> list[str]:
    expr = _strip_gh_expr(step_if)
    if not expr:
        return []
    clauses: list[str] = []
    depth = 0
    in_quote: str | None = None
    start = 0
    idx = 0
    while idx < len(expr):
        ch = expr[idx]
        if in_quote:
            if ch == in_quote:
                in_quote = None
        elif ch in {"'", '"'}:
            in_quote = ch
        elif ch == "(":
            depth += 1
        elif ch == ")":
            depth = max(0, depth - 1)
        elif depth == 0 and expr[idx : idx + 2] == "&&":
            clauses.append(expr[start:idx].strip())
            start = idx + 2
            idx += 2
            continue
        idx += 1
    clauses.append(expr[start:].strip())
    normalized: list[str] = []
    for clause in clauses:
        while clause.startswith("(") and clause.endswith(")"):
            clause = clause[1:-1].strip()
        if clause:
            normalized.append(clause)
    return normalized


def _pinned_matrix_dimensions(step_if: str) -> set[str]:
    pinned: set[str] = set()
    for clause in _split_top_level_and_clauses(step_if):
        match = _MATRIX_PIN_CLAUSE_RE.match(clause)
        if match:
            pinned.add(match.group(1))
    return pinned


def _requires_main_ref_guard(step_if: str) -> bool:
    return any(
        _MAIN_REF_CLAUSE_RE.match(clause)
        for clause in _split_top_level_and_clauses(step_if)
    )


def _requires_non_pr_main_ref_guard(step_if: str) -> bool:
    clauses = _split_top_level_and_clauses(step_if)
    has_non_pr = any(_NON_PR_EVENT_CLAUSE_RE.match(clause) for clause in clauses)
    has_main_ref = any(_MAIN_REF_CLAUSE_RE.match(clause) for clause in clauses)
    return has_non_pr and has_main_ref


def _is_monolithic_cache_step(step: object) -> bool:
    if not isinstance(step, dict):
        return False
    uses = str(step.get("uses") or "").strip()
    return uses == "actions/cache" or uses.startswith("actions/cache@")


def find_unguarded_tool_cache_writers(
    label: str,
    steps: list[dict],
    *,
    expected_save_count: int = 1,
) -> list[str]:
    errors: list[str] = []
    save_steps: list[dict] = []
    for step in steps:
        if not isinstance(step, dict):
            continue
        if _is_monolithic_cache_step(step):
            step_name = str(step.get("name") or "<unnamed>")
            errors.append(
                f"{label} (step '{step_name}'): must split monolithic actions/cache "
                f"into actions/cache/restore and main-only actions/cache/save"
            )
        elif _is_cache_save_step(step):
            save_steps.append(step)

    if len(save_steps) != expected_save_count:
        errors.append(
            f"{label}: expected {expected_save_count} actions/cache/save step(s), "
            f"found {len(save_steps)}"
        )

    for step in save_steps:
        step_name = str(step.get("name") or "<unnamed>")
        step_if = str(step.get("if") or "")
        if not _requires_non_pr_main_ref_guard(step_if):
            errors.append(
                f"{label} (step '{step_name}'): tool cache save must require "
                f"github.event_name != 'pull_request' && github.ref == 'refs/heads/main' "
                f"as top-level && clauses in its if: guard"
            )
        if step.get("continue-on-error") is not True:
            errors.append(
                f"{label} (step '{step_name}'): tool cache save must set continue-on-error: true"
            )
    return errors


def _load_workflows(paths: list[Path]) -> dict[str, dict]:
    if not paths:
        return {}
    ruby_script = (
        'require "yaml"; require "json"; '
        'out = {}; '
        'ARGV.each { |p| '
        '  out[p] = YAML.safe_load(File.read(p, encoding: "UTF-8"), permitted_classes: [Symbol], aliases: true) '
        '}; '
        'puts JSON.generate(out)'
    )
    proc = subprocess.run(
        ["ruby", "-e", ruby_script, *(str(p) for p in paths)],
        capture_output=True,
        text=True,
        check=True,
    )
    raw = json.loads(proc.stdout)
    return {Path(k).name: v for k, v in raw.items() if isinstance(v, dict)}


def _normalize_needs(raw_needs: object) -> list[str]:
    if isinstance(raw_needs, str):
        return [raw_needs]
    if isinstance(raw_needs, list):
        return [str(item) for item in raw_needs if item is not None]
    return []


def _compute_transitive_ancestors(jobs: dict[str, dict]) -> dict[str, set[str]]:
    direct_needs: dict[str, list[str]] = {
        job_id: _normalize_needs(job.get("needs"))
        for job_id, job in jobs.items()
        if isinstance(job, dict)
    }
    ancestors: dict[str, set[str]] = {}

    def resolve(job_id: str, visiting: set[str]) -> set[str]:
        if job_id in ancestors:
            return ancestors[job_id]
        if job_id in visiting:
            return set()
        visiting.add(job_id)
        found: set[str] = set()
        for parent in direct_needs.get(job_id, []):
            found.add(parent)
            if parent in direct_needs:
                found.update(resolve(parent, visiting))
        visiting.remove(job_id)
        ancestors[job_id] = found
        return found

    for job_id in direct_needs:
        resolve(job_id, set())
    return ancestors


def _resolve_effective_cache_key(job: dict, step: dict) -> str:
    raw_key = str((step.get("with") or {}).get("key") or "").strip()
    match = _STEP_CACHE_KEY_REF_RE.match(raw_key)
    if not match:
        return raw_key

    ref_step_id = match.group(1)
    for candidate in job.get("steps") or []:
        if not isinstance(candidate, dict) or candidate.get("id") != ref_step_id:
            continue
        uses = str(candidate.get("uses") or "")
        if uses == "./.github/actions/setup-gradle-config-cache":
            with_cfg = candidate.get("with") or {}
            scope = str(with_cfg.get("scope") or "").strip()
            key_version = str(with_cfg.get("key-version") or "v5").strip()
            key_suffix = str(with_cfg.get("key-suffix") or "").strip()
            include_import = str(
                with_cfg.get("include-import-build-scripts") or "false"
            ).strip()
            include_shard_timings = str(
                with_cfg.get("include-shard-timings") or "false"
            ).strip()
            task_signature = str(with_cfg.get("task-signature") or "").strip()
            extra_key_hash = str(with_cfg.get("extra-key-hash") or "").strip()
            suffix_part = f"-{key_suffix}" if key_suffix else ""
            tasks_part = f"-tasks:{task_signature}" if task_signature else ""
            extra_hash_part = f"-extra:{extra_key_hash}" if extra_key_hash else ""
            return (
                f"gradle-config-cache-{key_version}-${{{{ runner.os }}}}-"
                f"{scope}-import:{include_import}-shard_timings:{include_shard_timings}"
                f"{tasks_part}{extra_hash_part}{suffix_part}"
            )
        if uses == "./.github/actions/setup-ccache":
            with_cfg = candidate.get("with") or {}
            profile = str(with_cfg.get("profile") or "").strip()
            ndk_version = str(with_cfg.get("ndk_version") or "28.2.13676358").strip()
            native_hash = str(with_cfg.get("native_hash") or "${{ hashFiles('app/src/main/cpp/**') }}").strip()
            return f"ccache-v2-${{{{ runner.os }}}}-{profile}-ndk-{ndk_version}-{native_hash}"
    return raw_key


def _is_cache_save_step(step: object) -> bool:
    if not isinstance(step, dict):
        return False
    uses = str(step.get("uses") or "").strip()
    return uses == "actions/cache/save" or uses.startswith("actions/cache/save@")


def _is_ccache_save_step(step: dict, effective_key: str) -> bool:
    raw_path = str((step.get("with") or {}).get("path") or "").lower()
    return "ccache" in raw_path or effective_key.startswith("ccache-")


def _multi_value_matrix_dimensions(job: dict) -> list[str]:
    strategy = job.get("strategy")
    if not isinstance(strategy, dict):
        return []
    matrix = strategy.get("matrix")
    if not isinstance(matrix, dict):
        return []

    dims: list[str] = []
    for key, value in matrix.items():
        if key in {"include", "exclude"}:
            continue
        if isinstance(value, list) and len(value) > 1:
            dims.append(str(key))

    if not dims:
        include = matrix.get("include")
        if isinstance(include, list) and len(include) > 1:
            varying_keys: list[str] = []
            all_keys = {
                str(k)
                for entry in include
                if isinstance(entry, dict)
                for k in entry.keys()
            }
            for k in sorted(all_keys):
                values = {
                    json.dumps(entry.get(k), sort_keys=True)
                    for entry in include
                    if isinstance(entry, dict)
                }
                if len(values) > 1:
                    varying_keys.append(k)
            if varying_keys:
                dims.extend(varying_keys)
    return dims


def find_parallel_cache_save_collisions(workflow_name: str, workflow: dict) -> list[str]:
    jobs = workflow.get("jobs")
    if not isinstance(jobs, dict):
        return []

    ancestors = _compute_transitive_ancestors(jobs)
    saves_by_key: dict[str, list[tuple[str, str, bool]]] = defaultdict(list)

    for job_id, job in jobs.items():
        if not isinstance(job, dict):
            continue
        for step in job.get("steps") or []:
            if not _is_cache_save_step(step):
                continue
            effective_key = _resolve_effective_cache_key(job, step)
            if not effective_key:
                continue
            step_name = str(step.get("name") or "<unnamed>")
            continue_on_error = step.get("continue-on-error") is True
            saves_by_key[effective_key].append((job_id, step_name, continue_on_error))

    errors: list[str] = []
    for effective_key, entries in sorted(saves_by_key.items()):
        for idx in range(len(entries)):
            job_a, step_a, coe_a = entries[idx]
            for jdx in range(idx + 1, len(entries)):
                job_b, step_b, coe_b = entries[jdx]
                if job_a == job_b:
                    continue
                if job_a in ancestors.get(job_b, set()) or job_b in ancestors.get(job_a, set()):
                    continue
                if coe_a and coe_b:
                    continue
                errors.append(
                    f"{workflow_name}: parallel jobs '{job_a}' ({step_a}) and "
                    f"'{job_b}' ({step_b}) save identical cache key "
                    f"'{effective_key}' without continue-on-error: true"
                )
    return errors


def find_matrix_cache_save_races(workflow_name: str, workflow: dict) -> list[str]:
    jobs = workflow.get("jobs")
    if not isinstance(jobs, dict):
        return []

    errors: list[str] = []
    for job_id, job in jobs.items():
        if not isinstance(job, dict):
            continue
        multi_dims = _multi_value_matrix_dimensions(job)
        if not multi_dims:
            continue

        for step in job.get("steps") or []:
            if not _is_cache_save_step(step):
                continue
            if step.get("continue-on-error") is True:
                continue
            effective_key = _resolve_effective_cache_key(job, step)
            if not effective_key:
                continue
            step_if = str(step.get("if") or "")
            pinned_dims = _pinned_matrix_dimensions(step_if)
            unscoped_dims = [
                dim
                for dim in multi_dims
                if f"matrix.{dim}" not in effective_key and dim not in pinned_dims
            ]
            if unscoped_dims:
                step_name = str(step.get("name") or "<unnamed>")
                errors.append(
                    f"{workflow_name} (job '{job_id}', step '{step_name}'): "
                    f"matrix legs varying on {unscoped_dims} share cache save key "
                    f"'{effective_key}' without matrix-scoped key, single-leg if guard, "
                    f"or continue-on-error: true"
                )
    return errors


def find_unguarded_always_ccache_saves(workflow_name: str, workflow: dict) -> list[str]:
    jobs = workflow.get("jobs")
    if not isinstance(jobs, dict):
        return []

    errors: list[str] = []
    for job_id, job in jobs.items():
        if not isinstance(job, dict):
            continue
        steps = job.get("steps") or []
        for idx, step in enumerate(steps):
            if not _is_cache_save_step(step):
                continue
            effective_key = _resolve_effective_cache_key(job, step)
            if not _is_ccache_save_step(step, effective_key):
                continue
            step_if = str(step.get("if") or "")
            if "always()" not in step_if:
                continue
            step_name = str(step.get("name") or "<unnamed>")
            has_check_step = any(
                isinstance(prev, dict) and prev.get("id") == "check-ccache"
                for prev in steps[:idx]
            )
            has_guard_expr = "steps.check-ccache.outputs.has_entries == 'true'" in step_if
            if not has_check_step or not has_guard_expr:
                errors.append(
                    f"{workflow_name} (job '{job_id}', step '{step_name}'): "
                    f"always() ccache save must be preceded by id: check-ccache and "
                    f"gated on steps.check-ccache.outputs.has_entries == 'true'"
                )
    return errors


def _extract_gradlew_invocations(run_script: str) -> list[str]:
    unfolded = re.sub(r"\\\r?\n", " ", run_script)
    invocations: list[str] = []
    for raw_line in unfolded.splitlines():
        stripped = raw_line.strip()
        if not stripped or stripped.startswith("#"):
            continue
        if _GRADLEW_CMD_RE.search(stripped):
            invocations.append(" ".join(stripped.split()))
    return invocations


def _array_handles_spotless(run_script: str, array_name: str) -> bool:
    opt_out_re = re.compile(
        rf"\b{re.escape(array_name)}\+=\([^)]*-Plinkpoint\.enableSpotless=false"
    )
    return bool(opt_out_re.search(run_script))


def find_missing_spotless_opt_outs(workflow_name: str, workflow: dict) -> list[str]:
    jobs = workflow.get("jobs")
    if not isinstance(jobs, dict):
        return []

    errors: list[str] = []
    for job_id, job in jobs.items():
        if not isinstance(job, dict):
            continue
        for step in job.get("steps") or []:
            if not isinstance(step, dict):
                continue
            run_script = str(step.get("run") or "")
            if "./gradlew" not in run_script:
                continue
            working_dir = str(step.get("working-directory") or "")
            step_targets_import_build = (
                "import-build" in working_dir or "import-build" in run_script
            )
            step_name = str(step.get("name") or "<unnamed>")
            for invocation in _extract_gradlew_invocations(run_script):
                if (
                    _SPOTLESS_TASK_RE.search(invocation)
                    or _NO_CONFIG_CACHE_RE.search(invocation)
                    or _STOP_FLAG_RE.search(invocation)
                    or step_targets_import_build
                ):
                    continue
                if "-Plinkpoint.enableSpotless=false" in invocation:
                    continue
                array_vars = _ARRAY_EXPANSION_RE.findall(invocation)
                if any(_array_handles_spotless(run_script, var) for var in array_vars):
                    continue
                errors.append(
                    f"{workflow_name} (job '{job_id}', step '{step_name}'): "
                    f"non-Spotless ./gradlew invocation must pass "
                    f"-Plinkpoint.enableSpotless=false (or --no-configuration-cache): "
                    f"{invocation}"
                )
    return errors


def find_unguarded_opensim_big_oar_saves(workflow_name: str, workflow: dict) -> list[str]:
    jobs = workflow.get("jobs")
    if not isinstance(jobs, dict):
        return []

    errors: list[str] = []
    for job_id, job in jobs.items():
        if not isinstance(job, dict):
            continue
        for step in job.get("steps") or []:
            if not _is_cache_save_step(step):
                continue
            effective_key = _resolve_effective_cache_key(job, step)
            if not effective_key.startswith("opensim-big-oar-"):
                continue
            step_if = str(step.get("if") or "")
            if not _requires_main_ref_guard(step_if):
                step_name = str(step.get("name") or "<unnamed>")
                errors.append(
                    f"{workflow_name} (job '{job_id}', step '{step_name}'): "
                    f"opensim-big-oar-* cache save key '{effective_key}' must "
                    f"require github.ref == 'refs/heads/main' in its if: guard"
                )
    return errors


def _extract_gradlew_task_tokens(invocation: str) -> list[str]:
    """Return literal Gradle task tokens invoked by a config-cached ``./gradlew`` command."""
    if (
        _NO_CONFIG_CACHE_RE.search(invocation)
        or _STOP_FLAG_RE.search(invocation)
        or _DRY_RUN_FLAG_RE.search(invocation)
        or _PROJECT_CACHE_DIR_RE.search(invocation)
    ):
        return []

    try:
        tokens = shlex.split(invocation, posix=True)
    except ValueError:
        tokens = invocation.split()

    gradlew_idx: int | None = None
    for idx, tok in enumerate(tokens):
        if tok == "./gradlew" or tok.endswith("/gradlew"):
            gradlew_idx = idx
            break
    if gradlew_idx is None:
        return []

    tasks: list[str] = []
    skip_next = False
    for tok in tokens[gradlew_idx + 1 :]:
        if skip_next:
            skip_next = False
            continue
        if (
            tok in _SHELL_CONTROL_TOKENS
            or tok.startswith(("|", "&", ";", ">", "<"))
            or re.fullmatch(r"\d*>&\d+", tok)
        ):
            break
        if tok in _GRADLE_FLAGS_WITH_ARG:
            skip_next = True
            continue
        if tok.startswith("-"):
            continue
        if "$" in tok or "{{" in tok:
            continue
        tasks.append(tok)
    return tasks


def find_config_cache_task_signature_mismatches(
    workflow_name: str, workflow: dict
) -> list[str]:
    jobs = workflow.get("jobs")
    if not isinstance(jobs, dict):
        return []

    errors: list[str] = []
    for job_id, job in jobs.items():
        if not isinstance(job, dict):
            continue
        steps = job.get("steps") or []
        config_cache_steps = [
            step
            for step in steps
            if isinstance(step, dict)
            and str(step.get("uses") or "") == "./.github/actions/setup-gradle-config-cache"
        ]
        if not config_cache_steps:
            continue

        signature_tokens: set[str] = set()
        for cc_step in config_cache_steps:
            with_cfg = cc_step.get("with") or {}
            raw_sig = str(with_cfg.get("task-signature") or "").strip()
            signature_tokens.update(raw_sig.split())

        for step in steps:
            if not isinstance(step, dict):
                continue
            run_script = str(step.get("run") or "")
            if "./gradlew" not in run_script:
                continue
            step_name = str(step.get("name") or "<unnamed>")
            for invocation in _extract_gradlew_invocations(run_script):
                invoked_tasks = _extract_gradlew_task_tokens(invocation)
                missing_tasks = [
                    task for task in invoked_tasks if task not in signature_tokens
                ]
                if missing_tasks:
                    errors.append(
                        f"{workflow_name} (job '{job_id}', step '{step_name}'): "
                        f"setup-gradle-config-cache task-signature omits invoked "
                        f"Gradle task(s): {', '.join(missing_tasks)}"
                    )
    return errors


def _isolated_projects_enabled(gradle_properties_path: Path | None = None) -> bool:
    props_path = gradle_properties_path or (REPO_ROOT / "gradle.properties")
    if not props_path.is_file():
        return False
    for raw_line in props_path.read_text(encoding="utf-8").splitlines():
        stripped = raw_line.strip()
        if not stripped or stripped.startswith(("#", "!")):
            continue
        if _ISOLATED_PROJECTS_PROP_RE.match(stripped):
            return True
    return False


def _array_disables_isolated_projects(run_script: str, array_name: str) -> bool:
    override_re = re.compile(
        rf"\b{re.escape(array_name)}\+=\([^)]*-Dorg\.gradle\.unsafe\.isolated-projects=false"
    )
    return bool(override_re.search(run_script))


def find_unpaired_no_configuration_cache(
    workflow_name: str,
    workflow: dict,
    *,
    isolated_projects_enabled: bool | None = None,
) -> list[str]:
    if isolated_projects_enabled is None:
        isolated_projects_enabled = _isolated_projects_enabled()
    if not isolated_projects_enabled:
        return []

    jobs = workflow.get("jobs")
    if not isinstance(jobs, dict):
        return []

    errors: list[str] = []
    for job_id, job in jobs.items():
        if not isinstance(job, dict):
            continue
        for step in job.get("steps") or []:
            if not isinstance(step, dict):
                continue
            step_name = str(step.get("name") or "<unnamed>")
            run_script = str(step.get("run") or "")
            if "./gradlew" in run_script:
                for invocation in _extract_gradlew_invocations(run_script):
                    if not _NO_CONFIG_CACHE_RE.search(invocation):
                        continue
                    if _ISOLATED_PROJECTS_FALSE_RE.search(invocation):
                        continue
                    array_vars = _ARRAY_EXPANSION_RE.findall(invocation)
                    if any(
                        _array_disables_isolated_projects(run_script, var)
                        for var in array_vars
                    ):
                        continue
                    errors.append(
                        f"{workflow_name} (job '{job_id}', step '{step_name}'): "
                        f"./gradlew invocation passes --no-configuration-cache without "
                        f"-Dorg.gradle.unsafe.isolated-projects=false while gradle.properties "
                        f"enables org.gradle.unsafe.isolated-projects=true: {invocation}"
                    )
            uses = str(step.get("uses") or "").strip()
            if uses.startswith("gradle/actions/"):
                with_cfg = step.get("with")
                if isinstance(with_cfg, dict):
                    for arg_key, raw_val in with_cfg.items():
                        val = str(raw_val or "")
                        if _NO_CONFIG_CACHE_RE.search(val) and not _ISOLATED_PROJECTS_FALSE_RE.search(val):
                            errors.append(
                                f"{workflow_name} (job '{job_id}', step '{step_name}'): "
                                f"Gradle action {uses} ({arg_key}) passes --no-configuration-cache "
                                f"without -Dorg.gradle.unsafe.isolated-projects=false while "
                                f"gradle.properties enables org.gradle.unsafe.isolated-projects=true"
                            )
    return errors


def _workflow_triggers(workflow: dict) -> set[str]:
    raw_on = workflow.get("on")
    if raw_on is None:
        raw_on = workflow.get("true")
    if raw_on is None:
        raw_on = workflow.get(True)
    if isinstance(raw_on, str):
        return {raw_on}
    if isinstance(raw_on, list):
        return {str(item) for item in raw_on if item is not None}
    if isinstance(raw_on, dict):
        return {str(key) for key in raw_on.keys() if key is not None}
    return set()


def find_unguarded_scheduled_dispatch_cache_saves(
    workflow_name: str, workflow: dict
) -> list[str]:
    triggers = _workflow_triggers(workflow)
    if not triggers:
        return []

    jobs = workflow.get("jobs")
    if not isinstance(jobs, dict):
        return []

    errors: list[str] = []
    for job_id, job in jobs.items():
        if not isinstance(job, dict):
            continue
        job_if = str(job.get("if") or "")
        job_guarded = _requires_main_ref_guard(job_if)
        for step in job.get("steps") or []:
            if not _is_cache_save_step(step):
                continue
            step_if = str(step.get("if") or "")
            if job_guarded or _requires_main_ref_guard(step_if):
                continue
            step_name = str(step.get("name") or "<unnamed>")
            errors.append(
                f"{workflow_name} (job '{job_id}', step '{step_name}'): "
                f"workflow cache save must require "
                f"github.ref == 'refs/heads/main' as a top-level && clause "
                f"in either the job if: or step if: guard"
            )
    return errors


_CCACHE_BUILD_TYPE_GROUPS = {
    "debug": "debug",
    "release": "release",
    "benchmark": "release",
    "host": "host",
}

_CCACHE_ABI_SETS = {
    "arm": {"arm64", "armeabi-v7a"},
    "arm64": {"arm64"},
    "armeabi-v7a": {"armeabi-v7a"},
    "x86_64": {"x86_64"},
    "x86": {"x86"},
}


_CCACHE_ABI_NAMES_BY_LENGTH = tuple(
    sorted(_CCACHE_ABI_SETS, key=len, reverse=True)
)


def _parse_ccache_profile(profile: str) -> list[tuple[str, set[str]]] | None:
    cleaned = profile.strip()
    if not cleaned:
        return None
    targets: list[tuple[str, set[str]]] = []
    remaining = cleaned
    while remaining:
        if "-" not in remaining:
            return None
        build_type, rest = remaining.split("-", 1)
        flag_group = _CCACHE_BUILD_TYPE_GROUPS.get(build_type)
        if flag_group is None:
            return None
        matched_abi: str | None = None
        next_remaining = ""
        for abi_name in _CCACHE_ABI_NAMES_BY_LENGTH:
            if rest == abi_name:
                matched_abi = abi_name
                next_remaining = ""
                break
            prefix = f"{abi_name}-"
            if rest.startswith(prefix):
                matched_abi = abi_name
                next_remaining = rest[len(prefix) :]
                if not next_remaining:
                    return None
                break
        if matched_abi is None:
            return None
        targets.append((flag_group, _CCACHE_ABI_SETS[matched_abi]))
        remaining = next_remaining
    return targets or None


def find_incompatible_ccache_fallback_profiles(
    workflow_name: str, workflow: dict
) -> list[str]:
    jobs = workflow.get("jobs")
    if not isinstance(jobs, dict):
        return []

    errors: list[str] = []
    for job_id, job in jobs.items():
        if not isinstance(job, dict):
            continue
        for step in job.get("steps") or []:
            if not isinstance(step, dict):
                continue
            if str(step.get("uses") or "").strip() != "./.github/actions/setup-ccache":
                continue
            with_cfg = step.get("with") or {}
            primary = str(with_cfg.get("profile") or "").strip()
            raw_fallbacks = str(with_cfg.get("fallback_profiles") or "")
            fallbacks = [
                entry.strip()
                for entry in raw_fallbacks.replace(",", "\n").splitlines()
                if entry.strip()
            ]
            if not fallbacks:
                continue
            step_name = str(step.get("name") or step.get("id") or "<unnamed>")
            primary_parsed = _parse_ccache_profile(primary)
            for fb in fallbacks:
                if fb == primary:
                    errors.append(
                        f"{workflow_name} (job '{job_id}', step '{step_name}'): "
                        f"redundant self fallback_profile '{fb}' for profile '{primary}'"
                    )
                    continue
                fb_parsed = _parse_ccache_profile(fb)
                if primary_parsed is None or fb_parsed is None:
                    errors.append(
                        f"{workflow_name} (job '{job_id}', step '{step_name}'): "
                        f"unrecognized ccache profile pairing '{primary}' -> '{fb}'"
                    )
                    continue
                has_compatible_target = any(
                    primary_group == fb_group and bool(primary_abis & fb_abis)
                    for primary_group, primary_abis in primary_parsed
                    for fb_group, fb_abis in fb_parsed
                )
                if not has_compatible_target:
                    primary_targets = [
                        (group, sorted(abis)) for group, abis in primary_parsed
                    ]
                    fb_targets = [(group, sorted(abis)) for group, abis in fb_parsed]
                    errors.append(
                        f"{workflow_name} (job '{job_id}', step '{step_name}'): "
                        f"incompatible ccache fallback_profile '{fb}' for profile '{primary}' "
                        f"(targets {primary_targets!r} vs {fb_targets!r})"
                    )
    return errors


def find_missing_lib_debug_fallback_keys(
    workflow_name: str, workflow: dict
) -> list[str]:
    """Flag actions/cache/restore steps targeting ~/.gradle/caches/build-cache-1
    that list app-debug- in restore-keys without also listing lib-debug-."""
    jobs = workflow.get("jobs")
    if not isinstance(jobs, dict):
        return []

    errors: list[str] = []
    for job_id, job in jobs.items():
        if not isinstance(job, dict):
            continue
        for step in job.get("steps") or []:
            if not isinstance(step, dict):
                continue
            uses = str(step.get("uses") or "")
            if not (
                uses == "actions/cache/restore"
                or uses.startswith("actions/cache/restore@")
            ):
                continue
            with_cfg = step.get("with") or {}
            paths = [
                line.strip()
                for line in str(with_cfg.get("path") or "").splitlines()
                if line.strip()
            ]
            if "~/.gradle/caches/build-cache-1" not in paths:
                continue
            restore_keys = [
                line.strip()
                for line in str(with_cfg.get("restore-keys") or "").splitlines()
                if line.strip()
            ]
            has_app_debug = any("app-debug-" in key for key in restore_keys)
            has_lib_debug = any("lib-debug-" in key for key in restore_keys)
            if has_app_debug and not has_lib_debug:
                step_label = str(step.get("name") or step.get("id") or "<unnamed>")
                errors.append(
                    f"{workflow_name} (job '{job_id}', step '{step_label}'): "
                    f"actions/cache/restore targeting ~/.gradle/caches/build-cache-1 "
                    f"lists 'app-debug-' in restore-keys without 'lib-debug-' "
                    f"(restore-keys={restore_keys!r})"
                )
    return errors


def audit_workflow(workflow_name: str, workflow: dict) -> list[str]:
    return (
        find_parallel_cache_save_collisions(workflow_name, workflow)
        + find_matrix_cache_save_races(workflow_name, workflow)
        + find_unguarded_always_ccache_saves(workflow_name, workflow)
        + find_missing_spotless_opt_outs(workflow_name, workflow)
        + find_unguarded_opensim_big_oar_saves(workflow_name, workflow)
        + find_config_cache_task_signature_mismatches(workflow_name, workflow)
        + find_unpaired_no_configuration_cache(workflow_name, workflow)
        + find_unguarded_scheduled_dispatch_cache_saves(workflow_name, workflow)
        + find_incompatible_ccache_fallback_profiles(workflow_name, workflow)
        + find_missing_lib_debug_fallback_keys(workflow_name, workflow)
    )


def audit_workflow_dir(workflows_dir: Path) -> list[str]:
    paths = sorted(
        list(workflows_dir.glob("*.yml")) + list(workflows_dir.glob("*.yaml"))
    )
    workflows = _load_workflows(paths)
    errors: list[str] = []
    for workflow_name, workflow in sorted(workflows.items()):
        errors.extend(audit_workflow(workflow_name, workflow))
    return errors


class WorkflowCacheContractsTest(unittest.TestCase):
    def test_all_repository_workflows_satisfy_cache_safety_contracts(self) -> None:
        errors = audit_workflow_dir(WORKFLOWS_DIR)
        self.assertEqual(
            errors,
            [],
            msg="Workflow cache safety contract violations:\n" + "\n".join(errors),
        )

    def test_all_config_cache_restores_are_content_addressed_and_single_setup_gradle_writer_disables_cleanup(
        self,
    ) -> None:
        paths = sorted(
            list(WORKFLOWS_DIR.glob("*.yml")) + list(WORKFLOWS_DIR.glob("*.yaml"))
        )
        workflows = _load_workflows(paths)
        config_cache_count = 0
        non_readonly_setup_gradle: list[tuple[str, str, dict]] = []

        for wf_name, wf in sorted(workflows.items()):
            jobs = wf.get("jobs")
            if not isinstance(jobs, dict):
                continue
            for job_id, job in jobs.items():
                if not isinstance(job, dict):
                    continue
                for step in job.get("steps") or []:
                    if not isinstance(step, dict):
                        continue
                    uses = str(step.get("uses") or "")
                    with_cfg = step.get("with") or {}
                    if uses == "./.github/actions/setup-gradle-config-cache":
                        config_cache_count += 1
                        with self.subTest(workflow=wf_name, job=job_id):
                            self.assertEqual(
                                str(with_cfg.get("key-version") or "v5").strip(),
                                "v5",
                            )
                            self.assertEqual(
                                str(with_cfg.get("key-suffix") or "").strip(),
                                "",
                                f"{wf_name}:{job_id} must omit key-suffix for content-addressed v5 config-cache keys",
                            )
                            task_signature = str(with_cfg.get("task-signature") or "").strip()
                            self.assertTrue(
                                task_signature,
                                f"{wf_name}:{job_id} must set a non-empty task-signature for v5 config-cache hashing",
                            )
                            sig_tokens = set(task_signature.split())
                            for job_step in job.get("steps") or []:
                                if not isinstance(job_step, dict):
                                    continue
                                step_run = str(job_step.get("run") or "")
                                if "./gradlew" not in step_run:
                                    continue
                                for invocation in _extract_gradlew_invocations(step_run):
                                    missing_tasks = [
                                        task
                                        for task in _extract_gradlew_task_tokens(invocation)
                                        if task not in sig_tokens
                                    ]
                                    self.assertEqual(
                                        missing_tasks,
                                        [],
                                        f"{wf_name}:{job_id} task-signature omits invoked Gradle task(s): {missing_tasks}",
                                    )
                            raw_path = str(with_cfg.get("path") or "").strip()
                            if raw_path:
                                path_entries = [
                                    line.strip() for line in raw_path.splitlines() if line.strip()
                                ]
                                self.assertTrue(
                                    any(
                                        p == "build-logic/.gradle" or p.endswith("/build-logic/.gradle")
                                        for p in path_entries
                                    ),
                                    f"{wf_name}:{job_id} config-cache restore path must include build-logic/.gradle",
                                )
                                self.assertTrue(
                                    any(
                                        p == "build-logic/build" or p.endswith("/build-logic/build")
                                        for p in path_entries
                                    ),
                                    f"{wf_name}:{job_id} config-cache restore path must include build-logic/build",
                                )
                    elif uses.startswith("gradle/actions/setup-gradle@"):
                        raw_excludes = str(with_cfg.get("gradle-home-cache-excludes") or "")
                        exclude_entries = [
                            line.strip() for line in raw_excludes.splitlines() if line.strip()
                        ]
                        with self.subTest(workflow=wf_name, job=job_id, check="gradle-home-cache-excludes"):
                            self.assertIn(
                                "caches/build-cache-1",
                                exclude_entries,
                                f"{wf_name}:{job_id} setup-gradle must exclude caches/build-cache-1",
                            )
                            if wf_name == "reusable-verify.yml" and job_id in {
                                "core-and-mockgrid",
                                "android-spotless",
                                "benchmarks",
                            }:
                                self.assertIn(
                                    "caches/*/transforms",
                                    exclude_entries,
                                    f"{wf_name}:{job_id} non-Android job must exclude caches/*/transforms",
                                )
                                self.assertIn(
                                    "caches/transforms-*",
                                    exclude_entries,
                                    f"{wf_name}:{job_id} non-Android job must exclude caches/transforms-*",
                                )
                            elif wf_name == "reusable-verify.yml" and job_id == "app-checks":
                                self.assertNotIn(
                                    "caches/*/transforms",
                                    exclude_entries,
                                    f"{wf_name}:{job_id} canonical writer must not exclude caches/*/transforms",
                                )
                                self.assertNotIn(
                                    "caches/transforms-*",
                                    exclude_entries,
                                    f"{wf_name}:{job_id} canonical writer must not exclude caches/transforms-*",
                                )
                        if with_cfg.get("cache-read-only") is not True:
                            non_readonly_setup_gradle.append((wf_name, job_id, with_cfg))

        self.assertGreater(config_cache_count, 0)
        self.assertEqual(
            sorted((wf, job) for wf, job, _ in non_readonly_setup_gradle),
            [
                ("reusable-verify.yml", "app-checks"),
            ],
            "Expected reusable-verify.yml:app-checks to be the sole writable setup-gradle job",
        )
        for wf, job, writer_with in non_readonly_setup_gradle:
            with self.subTest(workflow=wf, job=job):
                self.assertEqual(
                    writer_with.get("cache-read-only"),
                    "${{ github.event_name == 'pull_request' || github.ref != 'refs/heads/main' }}",
                )
                self.assertEqual(writer_with.get("cache-cleanup"), "never")

        app_checks_steps = workflows["reusable-verify.yml"]["jobs"]["app-checks"]["steps"]
        warmup_idx = next(
            idx
            for idx, s in enumerate(app_checks_steps)
            if isinstance(s, dict) and s.get("id") == "warmup-verification-dependencies"
        )
        prune_steps = [
            (idx, s)
            for idx, s in enumerate(app_checks_steps)
            if isinstance(s, dict) and s.get("id") == "prune-gradle-transforms-cache"
        ]
        self.assertEqual(
            len(prune_steps),
            1,
            "reusable-verify.yml:app-checks must define a prune-gradle-transforms-cache step",
        )
        prune_idx, prune_step = prune_steps[0]
        self.assertGreater(
            prune_idx,
            warmup_idx,
            "reusable-verify.yml:app-checks must prune transforms after warmup-verification-dependencies",
        )
        prune_if = str(prune_step.get("if") or "")
        self.assertIn("github.event_name != 'pull_request'", prune_if)
        self.assertIn("github.ref == 'refs/heads/main'", prune_if)
        prune_run = str(prune_step.get("run") or "")
        self.assertIn("tools/ci/prune_gradle_transforms_cache.py", prune_run)

    def test_physical_device_lab_isolates_debug_and_benchmark_arm64_ccache_keys(self) -> None:
        wf = _load_workflows([WORKFLOWS_DIR / "physical-device-lab.yml"])["physical-device-lab.yml"]
        jobs = wf["jobs"]
        expected = {
            "build-instrumentation-apks": "debug-arm64",
            "build-benchmark-apks": "benchmark-arm64",
        }
        for job_id, expected_profile in expected.items():
            with self.subTest(job=job_id):
                steps = jobs[job_id]["steps"]
                restore_steps = [
                    s for s in steps
                    if isinstance(s, dict) and s.get("uses") == "./.github/actions/setup-ccache"
                ]
                save_steps = [
                    s for s in steps
                    if _is_cache_save_step(s)
                    and (s.get("with") or {}).get("path") == "~/.cache/ccache"
                ]
                self.assertEqual(len(restore_steps), 1)
                self.assertEqual(len(save_steps), 1)
                self.assertEqual(restore_steps[0]["with"]["profile"], expected_profile)
                expected_fallback = "release-arm" if job_id == "build-benchmark-apks" else None
                self.assertEqual(
                    restore_steps[0]["with"].get("fallback_profiles"),
                    expected_fallback,
                )
                self.assertEqual(
                    save_steps[0]["with"]["key"],
                    "${{ steps.restore-ccache.outputs.cache-key }}",
                )

    def test_physical_device_lab_restores_reachable_gradle_build_cache_keys(self) -> None:
        wf = _load_workflows([WORKFLOWS_DIR / "physical-device-lab.yml"])["physical-device-lab.yml"]
        jobs = wf["jobs"]
        expected = {
            "build-instrumentation-apks": (
                "gradle-build-cache-v2-${{ runner.os }}-app-debug-${{ needs.ftl-preflight.outputs.target_sha || github.sha }}-${{ github.run_attempt }}",
                [
                    "gradle-build-cache-v2-${{ runner.os }}-app-debug-",
                    "gradle-build-cache-v2-${{ runner.os }}-lib-debug-",
                    "gradle-build-cache-v2-${{ runner.os }}-app-build-",
                    "gradle-build-cache-v2-${{ runner.os }}-core-",
                ],
            ),
            "build-benchmark-apks": (
                "gradle-build-cache-v2-${{ runner.os }}-app-build-${{ needs.ftl-preflight.outputs.target_sha || github.sha }}-${{ github.run_attempt }}",
                [
                    "gradle-build-cache-v2-${{ runner.os }}-app-build-",
                    "gradle-build-cache-v2-${{ runner.os }}-app-debug-",
                    "gradle-build-cache-v2-${{ runner.os }}-lib-debug-",
                    "gradle-build-cache-v2-${{ runner.os }}-core-",
                ],
            ),
        }
        for job_id, (expected_key, expected_restore_keys) in expected.items():
            with self.subTest(job=job_id):
                steps = jobs[job_id]["steps"]
                restore_steps = [
                    s
                    for s in steps
                    if isinstance(s, dict)
                    and str(s.get("uses") or "").startswith("actions/cache/restore@")
                    and (s.get("with") or {}).get("path") == "~/.gradle/caches/build-cache-1"
                ]
                self.assertEqual(len(restore_steps), 1)
                with_cfg = restore_steps[0]["with"]
                self.assertEqual(with_cfg["key"], expected_key)
                actual_restore_keys = [
                    line.strip()
                    for line in str(with_cfg.get("restore-keys") or "").splitlines()
                    if line.strip()
                ]
                self.assertEqual(actual_restore_keys, expected_restore_keys)
                for key_str in [with_cfg["key"], *actual_restore_keys]:
                    self.assertNotIn("arm64", key_str)

    def test_emulator_smoke_apk_restores_debug_x86_64_ccache_read_only(self) -> None:
        wf = _load_workflows([WORKFLOWS_DIR / "emulator-smoke-apk.yml"])["emulator-smoke-apk.yml"]
        build_job = wf["jobs"]["build"]
        self.assertEqual(build_job.get("timeout-minutes"), 45)
        steps = build_job["steps"]
        restore_steps = [
            s for s in steps
            if isinstance(s, dict) and s.get("uses") == "./.github/actions/setup-ccache"
        ]
        save_steps = [
            s for s in steps
            if _is_cache_save_step(s)
        ]
        self.assertEqual(len(restore_steps), 1)
        self.assertEqual(restore_steps[0]["with"]["profile"], "debug-x86_64")
        self.assertEqual(len(save_steps), 0)

        build_cache_restores = [
            s for s in steps
            if isinstance(s, dict)
            and str(s.get("uses") or "").startswith("actions/cache/restore@")
            and (s.get("with") or {}).get("path") == "~/.gradle/caches/build-cache-1"
        ]
        self.assertEqual(len(build_cache_restores), 1)
        restore_keys = [
            line.strip()
            for line in str(build_cache_restores[0]["with"].get("restore-keys") or "").splitlines()
            if line.strip()
        ]
        self.assertIn("gradle-build-cache-v2-${{ runner.os }}-app-debug-", restore_keys)

        config_cache_restores = [
            s for s in steps
            if isinstance(s, dict) and s.get("uses") == "./.github/actions/setup-gradle-config-cache"
        ]
        self.assertEqual(len(config_cache_restores), 0)

        gradle_steps = [
            str(s.get("run") or "")
            for s in steps
            if isinstance(s, dict) and "./gradlew" in str(s.get("run") or "")
        ]
        self.assertEqual(len(gradle_steps), 1)
        gradle_run = gradle_steps[0]
        self.assertIn("--build-cache", gradle_run)
        self.assertIn("--init-script tools/ci/gradle-cache-retention.init.gradle.kts", gradle_run)
        self.assertNotIn("--no-build-cache", gradle_run)
        self.assertNotIn("--no-configuration-cache", gradle_run)

    def test_app_compile_debug_warms_host_native_compile_tasks_and_benchmark_record_reuses_cache(
        self,
    ) -> None:
        host_native_tasks = (
            ":app:compileNativeOpenJpegHost",
            ":app:compileNativeVorbisHost",
        )
        removed_benchmark_compile_tasks = (
            ":app:compileNativeOpenJpegHostBenchmark",
            ":app:compileNativeVorbisHostBenchmark",
        )
        loaded = _load_workflows(
            [
                WORKFLOWS_DIR / "reusable-verify.yml",
                WORKFLOWS_DIR / "benchmark-record.yml",
            ]
        )

        compile_job = loaded["reusable-verify.yml"]["jobs"]["app-compile-debug"]
        compile_steps = compile_job["steps"]
        config_cache_step = next(
            s
            for s in compile_steps
            if isinstance(s, dict)
            and s.get("uses") == "./.github/actions/setup-gradle-config-cache"
        )
        task_signature = str((config_cache_step.get("with") or {}).get("task-signature") or "")
        compile_step = next(
            s
            for s in compile_steps
            if isinstance(s, dict) and s.get("id") == "app-compile-debug"
        )
        compile_run = str(compile_step.get("run") or "")
        for task in host_native_tasks:
            self.assertIn(task, task_signature)
            self.assertIn(task, compile_run)
        for removed_task in removed_benchmark_compile_tasks:
            self.assertNotIn(removed_task, task_signature)
            self.assertNotIn(removed_task, compile_run)

        benchmark_record_steps = loaded["benchmark-record.yml"]["jobs"]["record-benchmark"]["steps"]
        build_cache_restores = [
            s
            for s in benchmark_record_steps
            if isinstance(s, dict)
            and str(s.get("uses") or "").startswith("actions/cache/restore@")
            and (s.get("with") or {}).get("path") == "~/.gradle/caches/build-cache-1"
        ]
        self.assertEqual(len(build_cache_restores), 1)
        restore_with = build_cache_restores[0]["with"]
        self.assertEqual(
            restore_with["key"],
            "gradle-build-cache-v2-${{ runner.os }}-app-debug-${{ github.sha }}-${{ github.run_attempt }}",
        )
        restore_keys = [
            line.strip()
            for line in str(restore_with.get("restore-keys") or "").splitlines()
            if line.strip()
        ]
        self.assertEqual(
            restore_keys,
            [
                "gradle-build-cache-v2-${{ runner.os }}-app-debug-",
                "gradle-build-cache-v2-${{ runner.os }}-lib-debug-",
                "gradle-build-cache-v2-${{ runner.os }}-app-build-",
                "gradle-build-cache-v2-${{ runner.os }}-core-",
            ],
        )
        self.assertEqual(
            [s for s in benchmark_record_steps if _is_cache_save_step(s)],
            [],
            "benchmark-record.yml is diagnostic read-only and must not save caches",
        )
        benchmark_step = next(
            s
            for s in benchmark_record_steps
            if isinstance(s, dict) and s.get("id") == "benchmark"
        )
        benchmark_run = str(benchmark_step.get("run") or "")
        self.assertIn("--build-cache", benchmark_run)
        self.assertNotIn("--no-build-cache", benchmark_run)

    def test_synthetic_parallel_job_cache_collision_fails_and_safe_variants_pass(self) -> None:
        colliding_wf = {
            "jobs": {
                "job-a": {
                    "needs": ["setup"],
                    "steps": [
                        {
                            "name": "Save ccache A",
                            "uses": "actions/cache/save@55cc8345863c7cc4c66a329aec7e433d2d1c52a9",
                            "with": {"path": "~/.cache/ccache", "key": "ccache-v2-shared"},
                        }
                    ],
                },
                "job-b": {
                    "needs": ["setup"],
                    "steps": [
                        {
                            "name": "Save ccache B",
                            "uses": "actions/cache/save@55cc8345863c7cc4c66a329aec7e433d2d1c52a9",
                            "with": {"path": "~/.cache/ccache", "key": "ccache-v2-shared"},
                        }
                    ],
                },
            }
        }
        errors = audit_workflow("synthetic-collision.yml", colliding_wf)
        self.assertEqual(len(errors), 1)
        self.assertIn("parallel jobs 'job-a'", errors[0])
        self.assertIn("ccache-v2-shared", errors[0])

        # Sequential via needs: is safe.
        sequential_wf = json.loads(json.dumps(colliding_wf))
        sequential_wf["jobs"]["job-b"]["needs"] = ["job-a"]
        self.assertEqual(audit_workflow("synthetic-sequential.yml", sequential_wf), [])

        # Explicit continue-on-error: true on both colliding saves is safe.
        coe_wf = json.loads(json.dumps(colliding_wf))
        coe_wf["jobs"]["job-a"]["steps"][0]["continue-on-error"] = True
        coe_wf["jobs"]["job-b"]["steps"][0]["continue-on-error"] = True
        self.assertEqual(audit_workflow("synthetic-coe.yml", coe_wf), [])

    def test_synthetic_config_cache_scope_collision_fails(self) -> None:
        wf = {
            "jobs": {
                "job-a": {
                    "steps": [
                        {
                            "id": "restore-config-cache",
                            "uses": "./.github/actions/setup-gradle-config-cache",
                            "with": {"scope": "dup-scope", "key-version": "v4"},
                        },
                        {
                            "name": "Save config A",
                            "uses": "actions/cache/save@55cc8345863c7cc4c66a329aec7e433d2d1c52a9",
                            "with": {
                                "path": ".gradle/configuration-cache",
                                "key": "${{ steps.restore-config-cache.outputs.cache-key }}",
                            },
                        },
                    ]
                },
                "job-b": {
                    "steps": [
                        {
                            "id": "restore-config-cache",
                            "uses": "./.github/actions/setup-gradle-config-cache",
                            "with": {"scope": "dup-scope", "key-version": "v4"},
                        },
                        {
                            "name": "Save config B",
                            "uses": "actions/cache/save@55cc8345863c7cc4c66a329aec7e433d2d1c52a9",
                            "with": {
                                "path": ".gradle/configuration-cache",
                                "key": "${{ steps.restore-config-cache.outputs.cache-key }}",
                            },
                        },
                    ]
                },
            }
        }
        errors = audit_workflow("synthetic-config-collision.yml", wf)
        self.assertEqual(len(errors), 1)
        self.assertIn("dup-scope", errors[0])

    def test_synthetic_matrix_cache_save_race_fails_and_safe_variants_pass(self) -> None:
        racing_wf = {
            "jobs": {
                "bench": {
                    "strategy": {"matrix": {"profile": ["a", "b", "c"]}},
                    "steps": [
                        {
                            "name": "Save dist",
                            "if": "success() && github.ref == 'refs/heads/main'",
                            "uses": "actions/cache/save@55cc8345863c7cc4c66a329aec7e433d2d1c52a9",
                            "with": {
                                "path": "~/.cache/dist.zip",
                                "key": "opensim-dist-static",
                            },
                        }
                    ],
                }
            }
        }
        errors = audit_workflow("synthetic-matrix-race.yml", racing_wf)
        self.assertEqual(len(errors), 1)
        self.assertIn("matrix legs varying on ['profile']", errors[0])

        # Single-leg if guard is safe.
        pinned_wf = json.loads(json.dumps(racing_wf))
        pinned_wf["jobs"]["bench"]["steps"][0]["if"] += " && matrix.profile == 'a'"
        self.assertEqual(audit_workflow("synthetic-matrix-pinned.yml", pinned_wf), [])

        # Multi-leg OR guard still races and must fail.
        or_wf = json.loads(json.dumps(racing_wf))
        or_wf["jobs"]["bench"]["steps"][0]["if"] += " && (matrix.profile == 'a' || matrix.profile == 'b')"
        self.assertEqual(len(audit_workflow("synthetic-matrix-or.yml", or_wf)), 1)

        # Matrix-scoped key is safe.
        scoped_wf = json.loads(json.dumps(racing_wf))
        scoped_wf["jobs"]["bench"]["steps"][0]["with"]["key"] = (
            "opensim-dist-${{ matrix.profile }}"
        )
        self.assertEqual(audit_workflow("synthetic-matrix-scoped.yml", scoped_wf), [])

        # continue-on-error: true is safe.
        coe_wf = json.loads(json.dumps(racing_wf))
        coe_wf["jobs"]["bench"]["steps"][0]["continue-on-error"] = True
        self.assertEqual(audit_workflow("synthetic-matrix-coe.yml", coe_wf), [])

    def test_synthetic_unguarded_always_ccache_save_fails_and_guarded_passes(self) -> None:
        unguarded_wf = {
            "jobs": {
                "build": {
                    "steps": [
                        {
                            "name": "Save ccache",
                            "if": "always() && !cancelled()",
                            "uses": "actions/cache/save@55cc8345863c7cc4c66a329aec7e433d2d1c52a9",
                            "with": {
                                "path": "~/.cache/ccache",
                                "key": "ccache-v2-Linux-build-abc",
                            },
                        }
                    ]
                }
            }
        }
        errors = audit_workflow("synthetic-unguarded.yml", unguarded_wf)
        self.assertEqual(len(errors), 1)
        self.assertIn("always() ccache save", errors[0])

        # Adding check-ccache step + guard expression passes.
        guarded_wf = {
            "jobs": {
                "build": {
                    "steps": [
                        {
                            "name": "Check local ccache",
                            "id": "check-ccache",
                            "if": "always() && !cancelled()",
                            "run": "echo has_entries=true >> \"$GITHUB_OUTPUT\"",
                        },
                        {
                            "name": "Save ccache",
                            "if": "always() && !cancelled() && steps.check-ccache.outputs.has_entries == 'true'",
                            "uses": "actions/cache/save@55cc8345863c7cc4c66a329aec7e433d2d1c52a9",
                            "with": {
                                "path": "~/.cache/ccache",
                                "key": "ccache-v2-Linux-build-abc",
                            },
                        },
                    ]
                }
            }
        }
        self.assertEqual(audit_workflow("synthetic-guarded.yml", guarded_wf), [])

    def test_audit_workflow_dir_loads_yaml_from_disk(self) -> None:
        with tempfile.TemporaryDirectory() as tmpdir:
            wf_path = Path(tmpdir) / "bad.yml"
            wf_path.write_text(
                "name: Bad\n"
                "on: workflow_dispatch\n"
                "jobs:\n"
                "  a:\n"
                "    runs-on: ubuntu-latest\n"
                "    steps:\n"
                "      - name: Save ccache\n"
                "        if: always() && github.ref == 'refs/heads/main'\n"
                "        uses: actions/cache/save@55cc8345863c7cc4c66a329aec7e433d2d1c52a9\n"
                "        with:\n"
                "          path: ~/.cache/ccache\n"
                "          key: ccache-v2-Linux-a\n",
                encoding="utf-8",
            )
            errors = audit_workflow_dir(Path(tmpdir))
            self.assertEqual(len(errors), 1)
            self.assertIn("bad.yml", errors[0])

    def test_synthetic_missing_spotless_opt_out_fails_and_exemptions_pass(self) -> None:
        missing_multiline_wf = {
            "jobs": {
                "refresh": {
                    "steps": [
                        {
                            "name": "Run instrumentation",
                            "run": (
                                "set -euo pipefail\n"
                                "./gradlew \\\n"
                                "  :app:pixel6Api34AtdDebugAndroidTest \\\n"
                                "  --dependency-verification=strict \\\n"
                                "  --build-cache\n"
                            ),
                        }
                    ]
                }
            }
        }
        errors = find_missing_spotless_opt_outs("synthetic-missing.yml", missing_multiline_wf)
        self.assertEqual(len(errors), 1)
        self.assertIn("synthetic-missing.yml", errors[0])
        self.assertIn("-Plinkpoint.enableSpotless=false", errors[0])

        # Multi-invocation step: spotlessCheck is exempt, but a second non-Spotless
        # invocation in the same step must still opt out.
        mixed_step_wf = {
            "jobs": {
                "verify": {
                    "steps": [
                        {
                            "name": "Mixed Gradle invocations",
                            "run": (
                                "./gradlew spotlessCheck --no-configuration-cache\n"
                                "./gradlew :core:test --dependency-verification=strict\n"
                            ),
                        }
                    ]
                }
            }
        }
        mixed_errors = find_missing_spotless_opt_outs("synthetic-mixed.yml", mixed_step_wf)
        self.assertEqual(len(mixed_errors), 1)
        self.assertIn(":core:test", mixed_errors[0])

        # Array-based invocation without -Plinkpoint.enableSpotless=false in the array must fail.
        missing_array_wf = {
            "jobs": {
                "array-job": {
                    "steps": [
                        {
                            "name": "Array Gradle",
                            "run": (
                                "GRADLE_ARGS=(:core:test)\n"
                                './gradlew "${GRADLE_ARGS[@]}" --build-cache\n'
                            ),
                        }
                    ]
                }
            }
        }
        self.assertEqual(
            len(find_missing_spotless_opt_outs("synthetic-array-bad.yml", missing_array_wf)),
            1,
        )

        # Safe variants and intentional exemptions must all pass.
        safe_wf = {
            "jobs": {
                "safe-job": {
                    "steps": [
                        {
                            "name": "Explicit opt-out",
                            "run": (
                                "./gradlew \\\n"
                                "  :app:assembleDebug \\\n"
                                "  -Plinkpoint.enableSpotless=false \\\n"
                                "  --build-cache\n"
                            ),
                        },
                        {
                            "name": "Spotless check",
                            "run": "./gradlew spotlessCheck -PspotlessRatchetFrom=HEAD",
                        },
                        {
                            "name": "Spotless apply",
                            "run": "./gradlew spotlessApply -Plinkpoint.enableSpotless=true",
                        },
                        {
                            "name": "No config cache",
                            "run": "./gradlew :app:assembleDebug --no-configuration-cache",
                        },
                        {
                            "name": "Daemon stop hook",
                            "run": "trap './gradlew --stop || true' EXIT\n./gradlew --stop || true\n",
                        },
                        {
                            "name": "Import build",
                            "run": (
                                'cd "${RUNNER_TEMP}/import-build-verify/import-build"\n'
                                "./gradlew :app:assembleDebug --build-cache\n"
                            ),
                        },
                        {
                            "name": "Conditional Spotless array",
                            "run": (
                                'if [ "${RUN_SPOTLESS}" = "true" ]; then\n'
                                '  GRADLE_ARGS+=(spotlessCheck "-PspotlessRatchetFrom=HEAD")\n'
                                "else\n"
                                "  GRADLE_ARGS+=(-Plinkpoint.enableSpotless=false)\n"
                                "fi\n"
                                './gradlew "${GRADLE_ARGS[@]}" --build-cache\n'
                            ),
                        },
                        {
                            "name": "Commented out gradlew",
                            "run": "# ./gradlew :app:assembleDebug\necho ok\n",
                        },
                    ]
                }
            }
        }
        self.assertEqual(find_missing_spotless_opt_outs("synthetic-safe.yml", safe_wf), [])

        # Verify folded YAML scalar (>-) loaded via _load_workflows is checked accurately.
        with tempfile.TemporaryDirectory() as tmpdir:
            folded_bad = Path(tmpdir) / "folded-bad.yml"
            folded_bad.write_text(
                "name: Folded Bad\n"
                "on: workflow_dispatch\n"
                "jobs:\n"
                "  build:\n"
                "    runs-on: ubuntu-latest\n"
                "    steps:\n"
                "      - name: Build APK\n"
                "        run: >-\n"
                "          ./gradlew\n"
                "          :app:assembleDebug\n"
                "          --build-cache\n",
                encoding="utf-8",
            )
            folded_errors = audit_workflow_dir(Path(tmpdir))
            self.assertEqual(len(folded_errors), 1)
            self.assertIn("folded-bad.yml", folded_errors[0])

            folded_bad.write_text(
                "name: Folded Good\n"
                "on: workflow_dispatch\n"
                "jobs:\n"
                "  build:\n"
                "    runs-on: ubuntu-latest\n"
                "    steps:\n"
                "      - name: Build APK\n"
                "        run: >-\n"
                "          ./gradlew\n"
                "          :app:assembleDebug\n"
                "          -Plinkpoint.enableSpotless=false\n"
                "          --build-cache\n",
                encoding="utf-8",
            )
            self.assertEqual(audit_workflow_dir(Path(tmpdir)), [])

    def test_synthetic_unguarded_opensim_big_oar_save_fails_and_guarded_passes(self) -> None:
        unguarded_wf = {
            "jobs": {
                "opensim-live-gate": {
                    "steps": [
                        {
                            "name": "Save big OAR",
                            "if": "steps.prepare-big-oar.outputs.save_cache == 'true'",
                            "uses": "actions/cache/save@55cc8345863c7cc4c66a329aec7e433d2d1c52a9",
                            "with": {
                                "path": "~/.cache/linkpoint-opensim/OAR.tgz",
                                "key": "opensim-big-oar-furniture-vault-v2-${{ github.run_id }}",
                            },
                        }
                    ]
                }
            }
        }
        errors = audit_workflow("synthetic-oar-unguarded.yml", unguarded_wf)
        self.assertEqual(len(errors), 1)
        self.assertIn("opensim-big-oar-*", errors[0])
        self.assertIn("github.ref == 'refs/heads/main'", errors[0])

        # Weakened OR condition must still fail.
        or_wf = json.loads(json.dumps(unguarded_wf))
        or_wf["jobs"]["opensim-live-gate"]["steps"][0]["if"] = (
            "github.ref == 'refs/heads/main' || github.event_name == 'workflow_dispatch'"
        )
        self.assertEqual(len(audit_workflow("synthetic-oar-or.yml", or_wf)), 1)

        # Proper top-level && main-ref guard passes.
        guarded_wf = json.loads(json.dumps(unguarded_wf))
        guarded_wf["jobs"]["opensim-live-gate"]["steps"][0]["if"] = (
            "steps.decision.outputs.big_oar == 'true' && "
            "github.event_name != 'pull_request' && "
            "github.ref == 'refs/heads/main' && "
            "steps.prepare-big-oar.outputs.save_cache == 'true'"
        )
        self.assertEqual(audit_workflow("synthetic-oar-guarded.yml", guarded_wf), [])

    def test_all_five_tool_cache_writers_gate_saves_to_main_with_continue_on_error(self) -> None:
        composite_expectations = (
            ("setup-android-sdk", 2),
            ("setup-filament-matc", 1),
            ("setup-ccache", 1),
            ("setup-android-gmd", 1),
            ("setup-opensim-dist", 1),
        )
        errors: list[str] = []
        for action_name, expected_saves in composite_expectations:
            action_path = ACTIONS_DIR / action_name / "action.yml"
            self.assertTrue(action_path.is_file(), f"Missing {action_path}")
            action = _load_workflows([action_path])["action.yml"]
            steps = action.get("runs", {}).get("steps") or []
            errors.extend(
                find_unguarded_tool_cache_writers(
                    f".github/actions/{action_name}/action.yml",
                    steps,
                    expected_save_count=expected_saves,
                )
            )
            if action_name == "setup-ccache":
                save_steps = [s for s in steps if _is_cache_save_step(s)]
                self.assertEqual(len(save_steps), 1)
                save_if = str(save_steps[0].get("if") or "")
                self.assertIn("steps.install-ccache.outputs.static-installed == 'true'", save_if)
                self.assertIn("steps.restore-ccache-bin.outputs.cache-hit != 'true'", save_if)
            elif action_name == "setup-android-gmd":
                save_steps = [s for s in steps if _is_cache_save_step(s)]
                self.assertEqual(len(save_steps), 1)
                save_if = str(save_steps[0].get("if") or "")
                self.assertIn("steps.install-android-gmd.outputs.validated == 'true'", save_if)
                self.assertIn("steps.restore-android-gmd.outputs.cache-hit != 'true'", save_if)
                save_path = str((save_steps[0].get("with") or {}).get("path") or "")
                self.assertIn("cache_dir", save_path)
                self.assertNotIn("image_dir", save_path)
            elif action_name == "setup-opensim-dist":
                save_steps = [s for s in steps if _is_cache_save_step(s)]
                self.assertEqual(len(save_steps), 1)
                save_clauses = _split_top_level_and_clauses(str(save_steps[0].get("if") or ""))
                self.assertIn("inputs.save_cache == 'true'", save_clauses)
                self.assertIn("steps.restore-opensim-dist.outcome == 'success'", save_clauses)
                self.assertIn("steps.restore-opensim-dist.outputs.cache-hit != 'true'", save_clauses)

        self.assertEqual(
            errors,
            [],
            msg="Tool cache writer contract violations:\n" + "\n".join(errors),
        )

    def test_no_monolithic_actions_cache_steps_in_workflows_or_actions(self) -> None:
        violations: list[str] = []

        workflow_paths = sorted(
            p for p in WORKFLOWS_DIR.iterdir() if p.is_file() and p.suffix in {".yml", ".yaml"}
        )
        workflows = _load_workflows(workflow_paths)
        for wf_name, wf in sorted(workflows.items()):
            for job_id, job in (wf.get("jobs") or {}).items():
                if not isinstance(job, dict):
                    continue
                for step in job.get("steps") or []:
                    if _is_monolithic_cache_step(step):
                        step_name = str(step.get("name") or "<unnamed>")
                        violations.append(
                            f".github/workflows/{wf_name} (job {job_id}, step '{step_name}'): "
                            f"monolithic actions/cache@ is forbidden; use split actions/cache/restore + guarded actions/cache/save"
                        )

        action_paths = sorted(
            p
            for p in ACTIONS_DIR.glob("*/action.y*ml")
            if p.is_file() and p.suffix in {".yml", ".yaml"}
        )
        for action_path in action_paths:
            action = _load_workflows([action_path])[action_path.name]
            for step in (action.get("runs") or {}).get("steps") or []:
                if _is_monolithic_cache_step(step):
                    step_name = str(step.get("name") or "<unnamed>")
                    rel = action_path.relative_to(REPO_ROOT)
                    violations.append(
                        f"{rel} (step '{step_name}'): "
                        f"monolithic actions/cache@ is forbidden; use split actions/cache/restore + guarded actions/cache/save"
                    )

        self.assertEqual(
            violations,
            [],
            msg="Monolithic actions/cache@ violations:\n" + "\n".join(violations),
        )

        # Verify all three OpenSim workflows reuse ./.github/actions/setup-opensim-dist.
        workload_refresh = workflows["opensim-workload-baseline-refresh.yml"]
        workload_steps = workload_refresh["jobs"]["capture-opensim-profile"]["steps"]
        workload_setup = [
            s
            for s in workload_steps
            if isinstance(s, dict) and s.get("uses") == "./.github/actions/setup-opensim-dist"
        ]
        self.assertEqual(
            len(workload_setup),
            1,
            "opensim-workload-baseline-refresh.yml:capture-opensim-profile must use ./.github/actions/setup-opensim-dist",
        )
        self.assertIn(
            "matrix.profile == 'sparse-baseline'",
            str((workload_setup[0].get("with") or {}).get("save_cache") or ""),
        )

        latency_refresh = workflows["opensim-live-latency-baseline-refresh.yml"]
        latency_steps = latency_refresh["jobs"]["refresh-opensim-live-latency-baseline"]["steps"]
        latency_setup = [
            s
            for s in latency_steps
            if isinstance(s, dict) and s.get("uses") == "./.github/actions/setup-opensim-dist"
        ]
        self.assertEqual(len(latency_setup), 1)
        self.assertEqual(str((latency_setup[0].get("with") or {}).get("save_cache")), "false")

        reusable_opensim = workflows["reusable-opensim-live.yml"]
        gate_steps = reusable_opensim["jobs"]["opensim-live-gate"]["steps"]
        self.assertTrue(
            any(
                isinstance(s, dict) and s.get("uses") == "./.github/actions/setup-opensim-dist"
                for s in gate_steps
            ),
            "reusable-opensim-live.yml:opensim-live-gate must use ./.github/actions/setup-opensim-dist",
        )
        bench_steps = reusable_opensim["jobs"]["opensim-workload-benchmarks"]["steps"]
        bench_setup = [
            s
            for s in bench_steps
            if isinstance(s, dict) and s.get("uses") == "./.github/actions/setup-opensim-dist"
        ]
        self.assertEqual(len(bench_setup), 1)
        self.assertIn(
            "matrix.profile == 'sparse-baseline'",
            str((bench_setup[0].get("with") or {}).get("save_cache") or ""),
        )

    def test_synthetic_unguarded_tool_cache_writers_fail_and_guarded_pass(self) -> None:
        monolithic_steps = [
            {
                "name": "Cache tool",
                "uses": "actions/cache@55cc8345863c7cc4c66a329aec7e433d2d1c52a9",
                "with": {"path": "~/.cache/tool", "key": "tool-v1"},
            }
        ]
        mono_errors = find_unguarded_tool_cache_writers("synthetic-mono", monolithic_steps)
        self.assertTrue(any("monolithic actions/cache" in err for err in mono_errors))

        missing_main_ref_steps = [
            {
                "name": "Save tool",
                "if": "github.event_name != 'pull_request' && steps.restore.outputs.cache-hit != 'true'",
                "continue-on-error": True,
                "uses": "actions/cache/save@55cc8345863c7cc4c66a329aec7e433d2d1c52a9",
                "with": {"path": "~/.cache/tool", "key": "tool-v1"},
            }
        ]
        self.assertEqual(
            len(find_unguarded_tool_cache_writers("synthetic-no-main", missing_main_ref_steps)),
            1,
        )

        missing_coe_steps = [
            {
                "name": "Save tool",
                "if": "github.event_name != 'pull_request' && github.ref == 'refs/heads/main'",
                "uses": "actions/cache/save@55cc8345863c7cc4c66a329aec7e433d2d1c52a9",
                "with": {"path": "~/.cache/tool", "key": "tool-v1"},
            }
        ]
        coe_errors = find_unguarded_tool_cache_writers("synthetic-no-coe", missing_coe_steps)
        self.assertEqual(len(coe_errors), 1)
        self.assertIn("continue-on-error: true", coe_errors[0])

        weakened_or_steps = [
            {
                "name": "Save tool",
                "if": "github.event_name != 'pull_request' || github.ref == 'refs/heads/main'",
                "continue-on-error": True,
                "uses": "actions/cache/save@55cc8345863c7cc4c66a329aec7e433d2d1c52a9",
                "with": {"path": "~/.cache/tool", "key": "tool-v1"},
            }
        ]
        self.assertEqual(
            len(find_unguarded_tool_cache_writers("synthetic-or", weakened_or_steps)),
            1,
        )

        safe_steps = [
            {
                "name": "Restore tool",
                "id": "restore-tool",
                "uses": "actions/cache/restore@55cc8345863c7cc4c66a329aec7e433d2d1c52a9",
                "with": {"path": "~/.cache/tool", "key": "tool-v1"},
            },
            {
                "name": "Save tool",
                "id": "save-tool",
                "if": "github.event_name != 'pull_request' && github.ref == 'refs/heads/main' && steps.restore-tool.outputs.cache-hit != 'true'",
                "continue-on-error": True,
                "uses": "actions/cache/save@55cc8345863c7cc4c66a329aec7e433d2d1c52a9",
                "with": {"path": "~/.cache/tool", "key": "tool-v1"},
            },
        ]
        self.assertEqual(find_unguarded_tool_cache_writers("synthetic-safe", safe_steps), [])

    def test_synthetic_config_cache_task_signature_parity(self) -> None:
        mismatched_wf = {
            "jobs": {
                "benchmarks": {
                    "steps": [
                        {
                            "name": "Restore config cache",
                            "uses": "./.github/actions/setup-gradle-config-cache",
                            "with": {
                                "task-signature": ":core:benchmarkTest :app:benchmarkNativeJ2k -Plinkpoint.enableSpotless=false",
                            },
                        },
                        {
                            "name": "Run benchmarks",
                            "run": (
                                "set -euo pipefail\n"
                                "./gradlew \\\n"
                                "  :core:benchmarkTest \\\n"
                                "  :app:benchmarkNativeJ2k \\\n"
                                "  :app:benchmarkNativeOcclusion \\\n"
                                "  -Plinkpoint.enableSpotless=false \\\n"
                                "  --stacktrace 2>&1 | tee build/reports/benchmark-gradle.log || GRADLE_RC=$?\n"
                            ),
                        },
                    ]
                }
            }
        }
        errors = find_config_cache_task_signature_mismatches("synthetic.yml", mismatched_wf)
        self.assertEqual(len(errors), 1)
        self.assertIn(":app:benchmarkNativeOcclusion", errors[0])

        matched_wf = {
            "jobs": {
                "benchmarks": {
                    "steps": [
                        {
                            "name": "Restore config cache",
                            "uses": "./.github/actions/setup-gradle-config-cache",
                            "with": {
                                "task-signature": ":core:benchmarkTest :app:benchmarkNativeJ2k :app:benchmarkNativeOcclusion -x lintVitalRelease -Plinkpoint.enableSpotless=false",
                            },
                        },
                        {
                            "name": "Run benchmarks",
                            "run": (
                                "set -euo pipefail\n"
                                "./gradlew --init-script tools/ci/init.gradle.kts \\\n"
                                "  :core:benchmarkTest \\\n"
                                "  :app:benchmarkNativeJ2k \\\n"
                                "  :app:benchmarkNativeOcclusion \\\n"
                                "  -x lintVitalRelease \\\n"
                                "  -Plinkpoint.enableSpotless=false \\\n"
                                "  --stacktrace 2>&1 | tee build/reports/benchmark-gradle.log || GRADLE_RC=$?\n"
                            ),
                        },
                        {
                            "name": "Dry-run and isolated steps ignored",
                            "run": (
                                "./gradlew :app:assembleDebug --no-configuration-cache --dry-run\n"
                                "./gradlew --project-cache-dir /tmp/iso :app:spotlessCheck\n"
                                "./gradlew --stop || true\n"
                            ),
                        },
                    ]
                }
            }
        }
        self.assertEqual(
            find_config_cache_task_signature_mismatches("synthetic.yml", matched_wf),
            [],
        )

    def test_unpaired_no_configuration_cache_fails_and_paired_passes(self) -> None:
        unpaired_gradlew_wf = {
            "jobs": {
                "verify": {
                    "steps": [
                        {
                            "name": "Run GMD",
                            "run": (
                                "./gradlew \\\n"
                                "  :app:pixel6Api34AtdDebugAndroidTest \\\n"
                                "  --no-configuration-cache \\\n"
                                "  --no-daemon\n"
                            ),
                        }
                    ]
                }
            }
        }
        gradlew_errors = find_unpaired_no_configuration_cache(
            "synthetic-unpaired-gradlew.yml",
            unpaired_gradlew_wf,
            isolated_projects_enabled=True,
        )
        self.assertEqual(len(gradlew_errors), 1)
        self.assertIn("-Dorg.gradle.unsafe.isolated-projects=false", gradlew_errors[0])
        self.assertIn("--no-configuration-cache", gradlew_errors[0])

        # Also rejected via audit_workflow when gradle.properties enables isolated-projects.
        self.assertTrue(_isolated_projects_enabled())
        self.assertEqual(
            len(audit_workflow("synthetic-unpaired-gradlew.yml", unpaired_gradlew_wf)),
            1,
        )

        # Disabled gradle.properties skips the pairing requirement.
        self.assertEqual(
            find_unpaired_no_configuration_cache(
                "synthetic-unpaired-gradlew.yml",
                unpaired_gradlew_wf,
                isolated_projects_enabled=False,
            ),
            [],
        )

        unpaired_action_wf = {
            "jobs": {
                "dep-graph": {
                    "steps": [
                        {
                            "name": "Submit dependency graph",
                            "uses": "gradle/actions/dependency-submission@e8fca55a592a1b6a1217db26eec54c8faaf5aceb",
                            "with": {
                                "additional-arguments": "--no-configuration-cache -Plinkpoint.enableSpotless=false",
                            },
                        }
                    ]
                }
            }
        }
        action_errors = find_unpaired_no_configuration_cache(
            "synthetic-unpaired-action.yml",
            unpaired_action_wf,
            isolated_projects_enabled=True,
        )
        self.assertEqual(len(action_errors), 1)
        self.assertIn("gradle/actions/dependency-submission", action_errors[0])
        self.assertIn("-Dorg.gradle.unsafe.isolated-projects=false", action_errors[0])

        paired_wf = {
            "jobs": {
                "verify": {
                    "steps": [
                        {
                            "name": "Paired gradlew",
                            "run": (
                                "./gradlew \\\n"
                                "  :app:pixel6Api34AtdDebugAndroidTest \\\n"
                                "  -Dorg.gradle.unsafe.isolated-projects=false \\\n"
                                "  --no-configuration-cache \\\n"
                                "  --no-daemon\n"
                            ),
                        },
                        {
                            "name": "Paired action",
                            "uses": "gradle/actions/dependency-submission@e8fca55a592a1b6a1217db26eec54c8faaf5aceb",
                            "with": {
                                "additional-arguments": "-Dorg.gradle.unsafe.isolated-projects=false --no-configuration-cache",
                            },
                        },
                    ]
                }
            }
        }
        self.assertEqual(
            find_unpaired_no_configuration_cache(
                "synthetic-paired.yml",
                paired_wf,
                isolated_projects_enabled=True,
            ),
            [],
        )

    def test_synthetic_scheduled_dispatch_cache_saves_require_main_ref_guard(self) -> None:
        unguarded_wf = {
            "on": {"schedule": [{"cron": "0 4 * * 1"}], "workflow_dispatch": {}},
            "jobs": {
                "refresh": {
                    "steps": [
                        {
                            "name": "Save config cache",
                            "if": "always() && !cancelled() && steps.restore.outputs.cache-hit != 'true'",
                            "uses": "actions/cache/save@55cc8345863c7cc4c66a329aec7e433d2d1c52a9",
                            "with": {
                                "path": ".gradle/configuration-cache",
                                "key": "gradle-config-cache-v4-refresh",
                            },
                        }
                    ]
                }
            },
        }
        errors = audit_workflow("synthetic-refresh-unguarded.yml", unguarded_wf)
        self.assertEqual(len(errors), 1)
        self.assertIn("github.ref == 'refs/heads/main'", errors[0])

        # Weakened OR condition at step or job level must still fail.
        or_step_wf = json.loads(json.dumps(unguarded_wf))
        or_step_wf["jobs"]["refresh"]["steps"][0]["if"] = (
            "always() && !cancelled() && "
            "(github.ref == 'refs/heads/main' || github.event_name == 'workflow_dispatch')"
        )
        self.assertEqual(
            len(audit_workflow("synthetic-refresh-or-step.yml", or_step_wf)), 1
        )

        or_job_wf = json.loads(json.dumps(unguarded_wf))
        or_job_wf["jobs"]["refresh"]["if"] = (
            "github.ref == 'refs/heads/main' || github.event_name == 'workflow_dispatch'"
        )
        self.assertEqual(
            len(audit_workflow("synthetic-refresh-or-job.yml", or_job_wf)), 1
        )

        # Step-level top-level && main-ref guard passes.
        step_guarded_wf = json.loads(json.dumps(unguarded_wf))
        step_guarded_wf["jobs"]["refresh"]["steps"][0]["if"] = (
            "always() && !cancelled() && github.ref == 'refs/heads/main' && "
            "steps.restore.outputs.cache-hit != 'true'"
        )
        self.assertEqual(
            audit_workflow("synthetic-refresh-step-guarded.yml", step_guarded_wf), []
        )

        # Job-level top-level && main-ref guard passes (matches physical-device-lab.yml / publish.yml).
        job_guarded_wf = json.loads(json.dumps(unguarded_wf))
        job_guarded_wf["jobs"]["refresh"]["if"] = (
            "github.repository == 'Kaleaon/Linkpoint-Android' && "
            "github.ref == 'refs/heads/main'"
        )
        self.assertEqual(
            audit_workflow("synthetic-refresh-job-guarded.yml", job_guarded_wf), []
        )

    def test_synthetic_workflow_call_and_push_dispatch_cache_saves_require_main_ref_guard(
        self,
    ) -> None:
        for label, on_config in (
            ("workflow_call", {"workflow_call": {}}),
            (
                "push_dispatch",
                {"push": {"branches": ["main"]}, "workflow_dispatch": {}},
            ),
        ):
            with self.subTest(trigger=label):
                unguarded_wf = {
                    "on": on_config,
                    "jobs": {
                        "verify": {
                            "steps": [
                                {
                                    "name": "Save config cache",
                                    "if": (
                                        "always() && !cancelled() && "
                                        "github.event_name != 'pull_request' && "
                                        "steps.restore.outputs.cache-hit != 'true'"
                                    ),
                                    "uses": "actions/cache/save@55cc8345863c7cc4c66a329aec7e433d2d1c52a9",
                                    "with": {
                                        "path": ".gradle/configuration-cache",
                                        "key": f"gradle-config-cache-v4-{label}",
                                    },
                                }
                            ]
                        }
                    },
                }
                errors = audit_workflow(f"synthetic-{label}-unguarded.yml", unguarded_wf)
                self.assertEqual(len(errors), 1)
                self.assertIn("github.ref == 'refs/heads/main'", errors[0])

                guarded_wf = json.loads(json.dumps(unguarded_wf))
                guarded_wf["jobs"]["verify"]["steps"][0]["if"] = (
                    "always() && !cancelled() && "
                    "github.event_name != 'pull_request' && "
                    "github.ref == 'refs/heads/main' && "
                    "steps.restore.outputs.cache-hit != 'true'"
                )
                self.assertEqual(
                    audit_workflow(f"synthetic-{label}-guarded.yml", guarded_wf), []
                )

    def test_baseline_refresh_check_ccache_steps_also_gate_to_main(self) -> None:
        ccache_refresh_workflows = (
            "baseline-profile-refresh.yml",
            "macrobenchmark-baseline-refresh.yml",
            "pss-soak-baseline-refresh.yml",
            "sync-branches.yml",
            "thermal-stability-baseline-refresh.yml",
        )
        loaded = _load_workflows([WORKFLOWS_DIR / name for name in ccache_refresh_workflows])
        for wf_name in ccache_refresh_workflows:
            with self.subTest(workflow=wf_name):
                wf = loaded[wf_name]
                check_steps = [
                    step
                    for job in (wf.get("jobs") or {}).values()
                    if isinstance(job, dict)
                    for step in (job.get("steps") or [])
                    if isinstance(step, dict) and step.get("id") == "check-ccache"
                ]
                self.assertEqual(len(check_steps), 1)
                self.assertTrue(
                    _requires_main_ref_guard(str(check_steps[0].get("if") or "")),
                    f"{wf_name} check-ccache step must require github.ref == 'refs/heads/main'",
                )

    def test_app_checks_consolidates_project_isolation_into_primary_config_cached_invocation(
        self,
    ) -> None:
        wf = _load_workflows([WORKFLOWS_DIR / "reusable-verify.yml"])["reusable-verify.yml"]
        app_checks = wf["jobs"]["app-checks"]
        steps = app_checks.get("steps") or []

        sdk_steps = [
            step
            for step in steps
            if isinstance(step, dict)
            and step.get("uses") == "./.github/actions/setup-android-sdk"
        ]
        self.assertEqual(len(sdk_steps), 1)
        self.assertIs((sdk_steps[0].get("with") or {}).get("include-ndk"), False)
        self.assertFalse(
            any(
                isinstance(step, dict)
                and step.get("uses") == "./.github/actions/setup-filament-matc"
                for step in steps
            ),
            "app-checks must not set up unused Filament matc",
        )

        config_cache_steps = [
            step
            for step in steps
            if isinstance(step, dict)
            and step.get("uses") == "./.github/actions/setup-gradle-config-cache"
        ]
        self.assertEqual(len(config_cache_steps), 1)
        task_sig = str((config_cache_steps[0].get("with") or {}).get("task-signature") or "")
        for token in (
            ":app:compileDebugKotlin",
            ":core:compileKotlin",
            "-Plinkpoint.skipNativeBuild=true",
            "-Plinkpoint.maxConcurrentTestModules=2",
            "-Dorg.gradle.unsafe.isolated-projects=true",
        ):
            self.assertIn(token, task_sig)

        primary_step = next(
            step
            for step in steps
            if isinstance(step, dict) and step.get("id") == "app-checks"
        )
        primary_run = str(primary_step.get("run") or "")
        for token in (
            ":app:compileDebugKotlin",
            ":core:compileKotlin",
            "-Plinkpoint.skipNativeBuild=true",
            "-Plinkpoint.maxConcurrentTestModules=2",
            "-Dorg.gradle.unsafe.isolated-projects=true",
        ):
            self.assertIn(token, primary_run)

        isolated_steps = [
            step
            for step in steps
            if isinstance(step, dict)
            and "-Dorg.gradle.unsafe.isolated-projects=true" in str(step.get("run") or "")
        ]
        self.assertEqual(len(isolated_steps), 1)
        self.assertEqual(isolated_steps[0].get("id"), "app-checks")
        self.assertFalse(
            any(
                isinstance(step, dict)
                and "--project-cache-dir" in str(step.get("run") or "")
                for step in steps
            ),
            "app-checks must not launch a second cold JVM with a wiped --project-cache-dir",
        )

    def test_split_lib_unit_tests_and_benchmark_dex_jobs_use_isolated_caches_and_readonly_setup_gradle(
        self,
    ) -> None:
        wf = _load_workflows([WORKFLOWS_DIR / "reusable-verify.yml"])["reusable-verify.yml"]
        jobs = wf["jobs"]

        lib_job = jobs["lib-unit-tests"]
        dex_job = jobs["app-benchmark-dex-check"]

        for job_id, job, expected_scope, expected_build_cache_key in (
            (
                "lib-unit-tests",
                lib_job,
                "lib-unit-tests-shard-${{ matrix.shard_index }}-of-3",
                "gradle-build-cache-v2-${{ runner.os }}-lib-debug-${{ github.sha }}-${{ github.run_attempt }}",
            ),
            (
                "app-benchmark-dex-check",
                dex_job,
                "app-benchmark-dex-check",
                "gradle-build-cache-v2-${{ runner.os }}-app-build-${{ github.sha }}-${{ github.run_attempt }}",
            ),
        ):
            steps = job.get("steps") or []
            setup_gradle_steps = [
                step
                for step in steps
                if isinstance(step, dict)
                and str(step.get("uses") or "").startswith("gradle/actions/setup-gradle@")
            ]
            self.assertEqual(len(setup_gradle_steps), 1, f"{job_id}: expected 1 setup-gradle step")
            self.assertIs(
                (setup_gradle_steps[0].get("with") or {}).get("cache-read-only"),
                True,
                f"{job_id}: must keep setup-gradle cache-read-only: true",
            )

            build_cache_steps = [
                step
                for step in steps
                if isinstance(step, dict) and step.get("id") == "restore-build-cache"
            ]
            self.assertEqual(len(build_cache_steps), 1, f"{job_id}: expected 1 build-cache restore step")
            self.assertEqual(
                (build_cache_steps[0].get("with") or {}).get("key"),
                expected_build_cache_key,
            )

            config_cache_steps = [
                step
                for step in steps
                if isinstance(step, dict)
                and step.get("uses") == "./.github/actions/setup-gradle-config-cache"
            ]
            self.assertEqual(len(config_cache_steps), 1, f"{job_id}: expected 1 config-cache restore step")
            cc_with = config_cache_steps[0].get("with") or {}
            self.assertEqual(cc_with.get("scope"), expected_scope)
            self.assertEqual(cc_with.get("key-version"), "v5")
            task_sig = str(cc_with.get("task-signature") or "")
            self.assertIn("-Plinkpoint.skipNativeBuild=true", task_sig)
            self.assertIn("-Plinkpoint.skipFilamentMaterials=true", task_sig)
            if job_id == "lib-unit-tests":
                self.assertIn("-Plinkpoint.maxConcurrentTestModules=2", task_sig)
                self.assertNotIn(":app:mergeDexBenchmark", task_sig)
            else:
                self.assertIn(":app:mergeDexBenchmark", task_sig)
                self.assertNotIn("testDebugUnitTest", task_sig)

    def test_skip_filament_materials_flag_guardrails_across_all_workflows(self) -> None:
        blocked_task_re = re.compile(
            r"(?:^|[\s'\"(=:]):?(?:app:)?(?:assemble\w*|bundle(?!\w*ClassesTo(?:Compile|Runtime)Jar\b)\w*|"
            r"package(?!(?:\w*Resources\b|\w*UnitTestForUnitTest\b))\w*|connected\w*|\w*Atd\w*AndroidTest)\b"
        )

        def find_violations(workflows: dict[str, dict]) -> list[str]:
            violations: list[str] = []
            for wf_name, wf in sorted(workflows.items()):
                jobs = wf.get("jobs") or {}
                if not isinstance(jobs, dict):
                    continue
                for job_id, job in sorted(jobs.items()):
                    if not isinstance(job, dict):
                        continue
                    steps = job.get("steps") or []
                    if not isinstance(steps, list):
                        continue
                    has_matc_setup = any(
                        isinstance(s, dict) and s.get("uses") == "./.github/actions/setup-filament-matc"
                        for s in steps
                    )
                    uses_skip_flag = False
                    for step in steps:
                        if not isinstance(step, dict):
                            continue
                        run_script = str(step.get("run") or "")
                        if "-Plinkpoint.skipFilamentMaterials=true" not in run_script:
                            continue
                        uses_skip_flag = True
                        unfolded = re.sub(r"\\\r?\n\s*", " ", run_script)
                        if blocked_task_re.search(unfolded):
                            violations.append(
                                f"{wf_name} (job {job_id}): -Plinkpoint.skipFilamentMaterials=true "
                                "must not be combined with packaging, bundle, APK, or device-test tasks"
                            )
                    if uses_skip_flag and has_matc_setup:
                        violations.append(
                            f"{wf_name} (job {job_id}): job passing -Plinkpoint.skipFilamentMaterials=true "
                            "must not invoke ./.github/actions/setup-filament-matc"
                        )
            return violations

        all_workflows = _load_workflows(sorted(WORKFLOWS_DIR.glob("*.yml")))
        self.assertEqual(find_violations(all_workflows), [])

        synthetic = {
            "synthetic-bad.yml": {
                "jobs": {
                    "bad-packaging": {
                        "steps": [
                            {
                                "name": "Build APK",
                                "run": "./gradlew :app:assembleRelease -Plinkpoint.skipFilamentMaterials=true\n",
                            }
                        ]
                    },
                    "redundant-matc": {
                        "steps": [
                            {"uses": "./.github/actions/setup-filament-matc"},
                            {
                                "name": "Run Roborazzi",
                                "run": "./gradlew :app:verifyRoborazziDebug -Plinkpoint.skipFilamentMaterials=true\n",
                            },
                        ]
                    },
                    "valid-skip": {
                        "steps": [
                            {
                                "name": "Run benchmarks",
                                "run": "./gradlew :app:benchmarkTest -Plinkpoint.skipFilamentMaterials=true\n",
                            }
                        ]
                    },
                }
            }
        }
        synthetic_violations = find_violations(synthetic)
        self.assertEqual(len(synthetic_violations), 2, synthetic_violations)
        self.assertTrue(any("bad-packaging" in v for v in synthetic_violations), synthetic_violations)
        self.assertTrue(any("redundant-matc" in v for v in synthetic_violations), synthetic_violations)
        self.assertFalse(any("valid-skip" in v for v in synthetic_violations), synthetic_violations)

    def test_synthetic_incompatible_ccache_fallback_profiles_are_rejected(self) -> None:
        bad_wf = {
            "jobs": {
                "cross-build-type": {
                    "steps": [
                        {
                            "name": "Restore ccache",
                            "uses": "./.github/actions/setup-ccache",
                            "with": {
                                "profile": "debug-x86_64",
                                "fallback_profiles": "benchmark-x86_64",
                            },
                        }
                    ]
                },
                "cross-abi": {
                    "steps": [
                        {
                            "name": "Restore ccache",
                            "uses": "./.github/actions/setup-ccache",
                            "with": {
                                "profile": "release-arm",
                                "fallback_profiles": "benchmark-x86_64",
                            },
                        }
                    ]
                },
                "host-to-ndk": {
                    "steps": [
                        {
                            "name": "Restore ccache",
                            "uses": "./.github/actions/setup-ccache",
                            "with": {
                                "profile": "host-x86_64",
                                "fallback_profiles": "debug-x86_64",
                            },
                        }
                    ]
                },
                "composite-bad-host": {
                    "steps": [
                        {
                            "name": "Restore ccache",
                            "uses": "./.github/actions/setup-ccache",
                            "with": {
                                "profile": "release-arm-debug-x86_64",
                                "fallback_profiles": "host-x86_64",
                            },
                        }
                    ]
                },
                "composite-bad-cross-pair": {
                    "steps": [
                        {
                            "name": "Restore ccache",
                            "uses": "./.github/actions/setup-ccache",
                            "with": {
                                "profile": "release-arm-debug-x86_64",
                                "fallback_profiles": "debug-arm64",
                            },
                        }
                    ]
                },
                "valid-composite-fallback": {
                    "steps": [
                        {
                            "name": "Restore ccache",
                            "uses": "./.github/actions/setup-ccache",
                            "with": {
                                "profile": "release-arm-debug-x86_64",
                                "fallback_profiles": "release-arm",
                            },
                        }
                    ]
                },
                "valid-release-fallback": {
                    "steps": [
                        {
                            "name": "Restore ccache",
                            "uses": "./.github/actions/setup-ccache",
                            "with": {
                                "profile": "benchmark-arm64",
                                "fallback_profiles": "release-arm",
                            },
                        }
                    ]
                },
                "valid-no-fallback": {
                    "steps": [
                        {
                            "name": "Restore ccache",
                            "uses": "./.github/actions/setup-ccache",
                            "with": {
                                "profile": "debug-x86_64",
                            },
                        }
                    ]
                },
            }
        }
        errors = find_incompatible_ccache_fallback_profiles("synthetic-ccache.yml", bad_wf)
        self.assertEqual(len(errors), 5, errors)
        self.assertTrue(any("cross-build-type" in e for e in errors), errors)
        self.assertTrue(any("cross-abi" in e for e in errors), errors)
        self.assertTrue(any("host-to-ndk" in e for e in errors), errors)
        self.assertTrue(any("composite-bad-host" in e for e in errors), errors)
        self.assertTrue(any("composite-bad-cross-pair" in e for e in errors), errors)
        self.assertFalse(any("valid-composite-fallback" in e for e in errors), errors)
        self.assertFalse(any("valid-release-fallback" in e for e in errors), errors)
        self.assertFalse(any("valid-no-fallback" in e for e in errors), errors)

    def test_app_compile_release_warms_release_lint_build_cache_without_pr_overhead(
        self,
    ) -> None:
        wf = _load_workflows([WORKFLOWS_DIR / "reusable-verify.yml"])["reusable-verify.yml"]
        jobs = wf["jobs"]

        compile_job = jobs["app-compile-release"]
        self.assertEqual(compile_job.get("needs"), ["detect-changes"])
        self.assertIn("github.event_name != 'pull_request'", str(compile_job.get("if") or ""))
        compile_steps = compile_job.get("steps") or []

        setup_gradle_steps = [
            step
            for step in compile_steps
            if isinstance(step, dict)
            and str(step.get("uses") or "").startswith("gradle/actions/setup-gradle@")
        ]
        self.assertEqual(len(setup_gradle_steps), 1)
        self.assertIs((setup_gradle_steps[0].get("with") or {}).get("cache-read-only"), True)

        expected_release_key = (
            "gradle-build-cache-v2-${{ runner.os }}-app-release-"
            "${{ github.sha }}-${{ github.run_attempt }}"
        )
        build_save_steps = [
            step
            for step in compile_steps
            if isinstance(step, dict)
            and _is_cache_save_step(step)
            and (step.get("with") or {}).get("path") == "~/.gradle/caches/build-cache-1"
        ]
        self.assertEqual(len(build_save_steps), 1)
        self.assertEqual((build_save_steps[0].get("with") or {}).get("key"), expected_release_key)

        for lint_job_id in ("app-lint-release", "lib-lint-release"):
            lint_job = jobs[lint_job_id]
            self.assertEqual(lint_job.get("needs"), ["detect-changes", "app-compile-release"])
            restore_steps = [
                step
                for step in lint_job.get("steps") or []
                if isinstance(step, dict) and step.get("id") == "restore-build-cache"
            ]
            self.assertEqual(len(restore_steps), 1)
            restore_with = restore_steps[0].get("with") or {}
            self.assertEqual(restore_with.get("key"), expected_release_key)
            restore_keys = [
                line.strip()
                for line in str(restore_with.get("restore-keys") or "").splitlines()
                if line.strip()
            ]
            self.assertEqual(
                restore_keys,
                [
                    "gradle-build-cache-v2-${{ runner.os }}-app-release-",
                    "gradle-build-cache-v2-${{ runner.os }}-app-build-",
                    "gradle-build-cache-v2-${{ runner.os }}-app-debug-",
                    "gradle-build-cache-v2-${{ runner.os }}-lib-debug-",
                    "gradle-build-cache-v2-${{ runner.os }}-core-",
                ],
            )

    def test_synthetic_missing_lib_debug_fallback_keys_are_rejected(self) -> None:
        synthetic_wf = {
            "jobs": {
                "missing-lib-debug": {
                    "steps": [
                        {
                            "name": "Restore shared Gradle build cache",
                            "id": "restore-build-cache",
                            "uses": "actions/cache/restore@55cc8345863c7cc4c66a329aec7e433d2d1c52a9",
                            "with": {
                                "path": "~/.gradle/caches/build-cache-1",
                                "key": "gradle-build-cache-v2-${{ runner.os }}-app-debug-${{ github.sha }}-${{ github.run_attempt }}",
                                "restore-keys": (
                                    "gradle-build-cache-v2-${{ runner.os }}-app-debug-\n"
                                    "gradle-build-cache-v2-${{ runner.os }}-app-build-\n"
                                    "gradle-build-cache-v2-${{ runner.os }}-core-\n"
                                ),
                            },
                        }
                    ]
                },
                "valid-app-then-lib": {
                    "steps": [
                        {
                            "name": "Restore shared Gradle build cache",
                            "id": "restore-build-cache",
                            "uses": "actions/cache/restore@55cc8345863c7cc4c66a329aec7e433d2d1c52a9",
                            "with": {
                                "path": "~/.gradle/caches/build-cache-1",
                                "key": "gradle-build-cache-v2-${{ runner.os }}-app-debug-${{ github.sha }}-${{ github.run_attempt }}",
                                "restore-keys": (
                                    "gradle-build-cache-v2-${{ runner.os }}-app-debug-\n"
                                    "gradle-build-cache-v2-${{ runner.os }}-lib-debug-\n"
                                    "gradle-build-cache-v2-${{ runner.os }}-app-build-\n"
                                    "gradle-build-cache-v2-${{ runner.os }}-core-\n"
                                ),
                            },
                        }
                    ]
                },
                "valid-lib-then-app": {
                    "steps": [
                        {
                            "name": "Restore shared Gradle build cache",
                            "id": "restore-build-cache",
                            "uses": "actions/cache/restore@55cc8345863c7cc4c66a329aec7e433d2d1c52a9",
                            "with": {
                                "path": "~/.gradle/caches/build-cache-1",
                                "key": "gradle-build-cache-v2-${{ runner.os }}-lib-debug-${{ github.sha }}-${{ github.run_attempt }}",
                                "restore-keys": (
                                    "gradle-build-cache-v2-${{ runner.os }}-lib-debug-\n"
                                    "gradle-build-cache-v2-${{ runner.os }}-app-debug-\n"
                                    "gradle-build-cache-v2-${{ runner.os }}-app-build-\n"
                                    "gradle-build-cache-v2-${{ runner.os }}-core-\n"
                                ),
                            },
                        }
                    ]
                },
                "valid-core-only": {
                    "steps": [
                        {
                            "name": "Restore shared Gradle build cache",
                            "id": "restore-build-cache",
                            "uses": "actions/cache/restore@55cc8345863c7cc4c66a329aec7e433d2d1c52a9",
                            "with": {
                                "path": "~/.gradle/caches/build-cache-1",
                                "key": "gradle-build-cache-v2-${{ runner.os }}-core-${{ github.sha }}-${{ github.run_attempt }}",
                                "restore-keys": "gradle-build-cache-v2-${{ runner.os }}-core-\n",
                            },
                        }
                    ]
                },
                "valid-different-path": {
                    "steps": [
                        {
                            "name": "Restore unrelated cache",
                            "uses": "actions/cache/restore@55cc8345863c7cc4c66a329aec7e433d2d1c52a9",
                            "with": {
                                "path": "~/.cache/other",
                                "key": "other-app-debug-1",
                                "restore-keys": "other-app-debug-\n",
                            },
                        }
                    ]
                },
            }
        }
        errors = find_missing_lib_debug_fallback_keys("synthetic-lib-debug.yml", synthetic_wf)
        self.assertEqual(len(errors), 1, errors)
        self.assertIn("synthetic-lib-debug.yml", errors[0])
        self.assertIn("missing-lib-debug", errors[0])
        self.assertIn("Restore shared Gradle build cache", errors[0])
        self.assertFalse(any("valid-app-then-lib" in e for e in errors), errors)
        self.assertFalse(any("valid-lib-then-app" in e for e in errors), errors)
        self.assertFalse(any("valid-core-only" in e for e in errors), errors)
        self.assertFalse(any("valid-different-path" in e for e in errors), errors)

    def test_roborazzi_record_workflow_uses_parallel_builds_and_shared_caches(self) -> None:
        wf = _load_workflows([WORKFLOWS_DIR / "roborazzi-record.yml"])["roborazzi-record.yml"]
        record_job = wf["jobs"]["record"]
        steps = record_job["steps"]

        build_cache_steps = [
            s
            for s in steps
            if isinstance(s, dict)
            and str(s.get("uses") or "").startswith("actions/cache/restore@")
            and s.get("id") == "restore-build-cache"
        ]
        self.assertEqual(len(build_cache_steps), 1)
        restore_keys = [
            line.strip()
            for line in str((build_cache_steps[0].get("with") or {}).get("restore-keys") or "").splitlines()
            if line.strip()
        ]
        app_debug_key = "gradle-build-cache-v2-${{ runner.os }}-app-debug-"
        lib_debug_key = "gradle-build-cache-v2-${{ runner.os }}-lib-debug-"
        app_build_key = "gradle-build-cache-v2-${{ runner.os }}-app-build-"
        self.assertIn(lib_debug_key, restore_keys)
        self.assertLess(
            restore_keys.index(app_debug_key),
            restore_keys.index(lib_debug_key),
            f"lib-debug- fallback must follow app-debug- in restore-keys: {restore_keys}",
        )
        self.assertLess(
            restore_keys.index(lib_debug_key),
            restore_keys.index(app_build_key),
            f"lib-debug- fallback must precede app-build- in restore-keys: {restore_keys}",
        )

        config_cache_steps = [
            s
            for s in steps
            if isinstance(s, dict)
            and str(s.get("uses") or "") == "./.github/actions/setup-gradle-config-cache"
        ]
        self.assertEqual(len(config_cache_steps), 1)
        cc_with = config_cache_steps[0].get("with") or {}
        self.assertEqual(cc_with.get("scope"), "roborazzi-record")
        self.assertEqual(cc_with.get("key-version"), "v5")
        task_sig_tokens = set(str(cc_with.get("task-signature") or "").split())
        expected_sig_tokens = {
            ":app:recordRoborazziDebug",
            "-Plinkpoint.roborazziOnly=true",
            "-Plinkpoint.unitTestTimeoutMinutes=35",
            "-Plinkpoint.enableSpotless=false",
            "-Plinkpoint.skipNativeBuild=true",
            "-Plinkpoint.skipFilamentMaterials=true",
            "-Plinkpoint.maxConcurrentKotlinCompileModules=2",
        }
        self.assertTrue(
            expected_sig_tokens.issubset(task_sig_tokens),
            f"roborazzi-record.yml task-signature missing tokens: {sorted(expected_sig_tokens - task_sig_tokens)}",
        )

        record_steps = [
            s
            for s in steps
            if isinstance(s, dict) and s.get("name") == "Record Roborazzi snapshots"
        ]
        self.assertEqual(len(record_steps), 1)
        record_run = str(record_steps[0].get("run") or "")
        self.assertNotIn("-Dorg.gradle.parallel=false", record_run)
        self.assertIn("-Plinkpoint.maxConcurrentKotlinCompileModules=2", record_run)
        self.assertIn("-Plinkpoint.unitTestTimeoutMinutes=35", record_run)
        self.assertNotIn("-Plinkpoint.unitTestTimeoutMinutes=45", record_run)
        self.assertIn("snapshot_config_cache", record_run)
        self.assertIn("save_config_cache=true", record_run)

        save_config_steps = [
            s
            for s in steps
            if isinstance(s, dict)
            and str(s.get("uses") or "").startswith("actions/cache/save@")
            and "configuration cache" in str(s.get("name") or "").lower()
        ]
        self.assertEqual(len(save_config_steps), 1)
        save_step = save_config_steps[0]
        self.assertIs(save_step.get("continue-on-error"), True)
        save_if = str(save_step.get("if") or "")
        self.assertIn("github.ref == 'refs/heads/main'", save_if)
        self.assertIn("steps.restore-config-cache.outputs.cache-hit != 'true'", save_if)
        self.assertIn("steps.record-roborazzi.outputs.save_config_cache == 'true'", save_if)
        self.assertEqual(
            (save_step.get("with") or {}).get("key"),
            "${{ steps.restore-config-cache.outputs.cache-key }}",
        )


if __name__ == "__main__":
    unittest.main()
