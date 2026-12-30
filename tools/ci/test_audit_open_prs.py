#!/usr/bin/env python3
"""Unit tests for tools/ci/audit_open_prs.py."""

from __future__ import annotations

import contextlib
import io
import json
import subprocess
import sys
import tempfile
import unittest
from contextlib import redirect_stderr
from datetime import datetime, timezone
from pathlib import Path
from typing import Any
from unittest import mock

sys.path.insert(0, str(Path(__file__).resolve().parent))
import audit_open_prs as audit  # noqa: E402
import detect_ci_changes as detector  # noqa: E402
import sensitive_paths as sp  # noqa: E402

REPO_ROOT = Path(__file__).resolve().parents[2]
RULESET_PATH = REPO_ROOT / ".github/rulesets/main-protection.json"
SENSITIVE_PATHS_FILE = REPO_ROOT / ".github/sensitive-paths.json"
PR_AUDIT_WORKFLOW_PATH = REPO_ROOT / ".github/workflows/pr-audit.yml"


def make_passing_checks(
    required_checks: tuple[str, ...] = audit.DEFAULT_REQUIRED_CHECKS,
) -> tuple[dict[str, Any], ...]:
    return tuple(
        {
            "__typename": "CheckRun",
            "name": name,
            "status": "COMPLETED",
            "conclusion": "SUCCESS",
            "startedAt": "2026-12-14T10:00:00Z",
            "completedAt": "2026-12-14T10:15:00Z",
        }
        for name in required_checks
    )


def make_pr(**overrides: Any) -> audit.PullRequestSnapshot:
    number = overrides.get("number", 101)
    defaults: dict[str, Any] = {
        "node_id": "PR_kwDO_test_1",
        "number": number,
        "title": f"Improve HUD layout spacing (#{number})",
        "url": f"https://github.com/Kaleaon/Linkpoint-Android/pull/{number}",
        "is_draft": False,
        "is_cross_repository": False,
        "mergeable": "MERGEABLE",
        "merge_state_status": "BEHIND",
        "base_ref_name": "main",
        "base_ref_oid": "1111111111111111111111111111111111111111",
        "head_ref_name": "feature/hud-spacing",
        "head_ref_oid": "2222222222222222222222222222222222222222",
        "auto_merge_enabled": False,
        "in_merge_queue": False,
        "labels": (),
        "changed_files": ("app/src/main/kotlin/app/linkpoint/viewer/ui/HudScreen.kt",),
        "files_complete": True,
        "unresolved_thread_count": 0,
        "threads_complete": True,
        "check_contexts": make_passing_checks(),
        "comments": (),
        "behind_by": 2,
        "conflicting_files": (),
    }
    defaults.update(overrides)
    return audit.PullRequestSnapshot(**defaults)


class RecordingClient:
    """In-memory fake GitHubClient that records all mutating API calls."""

    def __init__(
        self,
        *,
        merge_states: dict[int, audit.PullRequestMergeState | None] | None = None,
        active_run_ids_by_pr: dict[int, list[int]] | None = None,
        recent_merged_prs: Sequence[audit.PullRequestMergeState] | None = (),
        recent_merged_prs_error: Exception | None = None,
    ) -> None:
        self.calls: list[tuple[str, Any]] = []
        self.merge_states: dict[int, audit.PullRequestMergeState | None] = dict(merge_states or {})
        self.active_run_ids_by_pr: dict[int, list[int]] = {
            k: list(v) for k, v in (active_run_ids_by_pr or {}).items()
        }
        self.merge_state_lookups: list[int] = []
        self.recent_merged_prs: list[audit.PullRequestMergeState] | None = (
            list(recent_merged_prs) if recent_merged_prs is not None else None
        )
        self.recent_merged_prs_error = recent_merged_prs_error
        self.recent_merged_lookups: list[str] = []

    def fetch_recent_merged_pull_requests(
        self,
        base_branch: str,
        *,
        max_pages: int = audit.DEFAULT_MERGED_PR_LOOKUP_MAX_PAGES,
    ) -> list[audit.PullRequestMergeState] | None:
        self.recent_merged_lookups.append(base_branch)
        if self.recent_merged_prs_error is not None:
            raise self.recent_merged_prs_error
        if self.recent_merged_prs is None:
            return None
        return [pr for pr in self.recent_merged_prs if pr.base_ref_name == base_branch]

    def fetch_pull_request_merge_state(self, pr_number: int) -> audit.PullRequestMergeState | None:
        self.merge_state_lookups.append(pr_number)
        return self.merge_states.get(pr_number)

    def close_pull_request(self, pull_request_id: str) -> bool:
        self.calls.append(("close_pull_request", pull_request_id))
        return True

    def cancel_active_pr_workflow_runs(self, pr_number: int, head_sha: str) -> list[int]:
        self.calls.append(("cancel_active_pr_workflow_runs", pr_number, head_sha))
        return list(self.active_run_ids_by_pr.get(pr_number, ()))

    def add_labels(self, pr_number: int, labels: tuple[str, ...]) -> None:
        self.calls.append(("add_labels", pr_number, list(labels)))

    def remove_label(self, pr_number: int, label: str) -> None:
        self.calls.append(("remove_label", pr_number, label))

    def create_comment(self, pr_number: int, body: str) -> None:
        self.calls.append(("create_comment", pr_number, body))

    def update_comment(self, comment_id: int, body: str) -> None:
        self.calls.append(("update_comment", comment_id, body))

    def update_branch(self, pr_number: int, expected_head_sha: str) -> None:
        self.calls.append(("update_branch", pr_number, expected_head_sha))

    def enable_auto_merge(self, pull_request_id: str, merge_method: str) -> None:
        self.calls.append(("enable_auto_merge", pull_request_id, merge_method))

    def disable_auto_merge(self, pull_request_id: str) -> None:
        self.calls.append(("disable_auto_merge", pull_request_id))

    def merge_pull_request(
        self,
        pull_request_id: str,
        merge_method: str,
        expected_head_oid: str,
    ) -> None:
        self.calls.append(
            ("merge_pull_request", pull_request_id, merge_method, expected_head_oid)
        )

    def delete_branch(self, branch: str) -> bool:
        self.calls.append(("delete_branch", branch))
        return True


class RulesetConfigTest(unittest.TestCase):
    def test_loads_required_checks_and_merge_method_from_repo_ruleset(self) -> None:
        checks, merge_method = audit.load_ruleset_config(RULESET_PATH)
        self.assertEqual(set(checks), set(audit.DEFAULT_REQUIRED_CHECKS))
        self.assertEqual(len(checks), 3)
        self.assertEqual(merge_method, "MERGE")

    def test_fallback_merge_method_is_merge_when_ruleset_missing_or_incomplete(self) -> None:
        self.assertEqual(audit.DEFAULT_MERGE_METHOD, "MERGE")
        with tempfile.TemporaryDirectory() as tmpdir:
            missing_path = Path(tmpdir) / "nonexistent.json"
            checks, merge_method = audit.load_ruleset_config(missing_path)
            self.assertEqual(checks, audit.DEFAULT_REQUIRED_CHECKS)
            self.assertEqual(merge_method, "MERGE")

            incomplete_path = Path(tmpdir) / "incomplete.json"
            incomplete_path.write_text('{"rules": []}\n', encoding="utf-8")
            checks2, merge_method2 = audit.load_ruleset_config(incomplete_path)
            self.assertEqual(checks2, audit.DEFAULT_REQUIRED_CHECKS)
            self.assertEqual(merge_method2, "MERGE")


class ParseArgsTest(unittest.TestCase):
    def test_sensitive_paths_flag_defaults_and_overrides(self) -> None:
        default_args = audit.parse_args([])
        self.assertEqual(default_args.sensitive_paths, ".github/sensitive-paths.json")

        custom_args = audit.parse_args(["--sensitive-paths", "custom/policy.json"])
        self.assertEqual(custom_args.sensitive_paths, "custom/policy.json")


class ProtectedPathExclusionTest(unittest.TestCase):
    def test_no_hardcoded_protected_path_tuples_exist(self) -> None:
        self.assertFalse(hasattr(audit, "PROTECTED_PATH_PREFIXES"))
        self.assertFalse(hasattr(audit, "PROTECTED_PATH_GLOBS"))

    def test_all_required_protected_paths_are_excluded(self) -> None:
        protected_samples = (
            # core_protocol
            "core/src/main/kotlin/app/linkpoint/core/net/UdpCircuit.kt",
            "core/src/main/kotlin/app/linkpoint/core/login/LoginClient.kt",
            "core/src/main/kotlin/app/linkpoint/core/sim/RegionState.kt",
            "core/src/main/kotlin/app/linkpoint/core/voice/VoiceClient.kt",
            "core/src/main/kotlin/app/linkpoint/core/inventory/InventoryStore.kt",
            "core/src/main/kotlin/app/linkpoint/core/appearance/AppearanceManager.kt",
            "./core/src/main/kotlin/app/linkpoint/core/ViewerSession.kt",
            # filament_rendering (including previously uncovered world/ and cpp/)
            "app/src/main/kotlin/app/linkpoint/viewer/world/FilamentWorldRenderer.kt",
            "materials/pbr_standard.mat",
            "app/src/main/assets/materials/pbr_standard.filamat",
            "app/src/main/cpp/linkpoint_texcomp.cpp",
            # security (including all previously uncovered security patterns + keyring)
            "app/src/main/kotlin/app/linkpoint/viewer/security/CredentialStore.kt",
            "app/src/main/kotlin/app/linkpoint/viewer/firebase/LinkpointFirebaseAccountRepository.kt",
            "app/src/main/kotlin/app/linkpoint/viewer/ui/FirebaseAccountSettingsPanel.kt",
            "app/google-services.json",
            "firebase.json",
            ".firebaserc",
            "firestore.rules",
            "firestore.indexes.json",
            "tools/firebase-rules-tests/rules.test.mjs",
            ".github/workflows/ci.yml",
            ".github/rulesets/main-protection.json",
            "tools/ci/audit_open_prs.py",
            "tools/ci/check_repo_guardrails.sh",
            "tools/ci/filament_matc.sha256",
            "gradle/verification-metadata.xml",
            "gradle/verification-keyring.keys",
            ".github/CODEOWNERS",
            ".github/sensitive-paths.json",
            "app/src/main/AndroidManifest.xml",
            "app/src/debug/AndroidManifest.xml",
            "app/src/main/res/xml/network_security_config.xml",
            "app/src/debug/res/xml/network_security_config.xml",
            "app/src/main/res/xml/data_extraction_rules.xml",
            "app/src/main/res/xml/file_paths.xml",
            "app/src/main/kotlin/app/linkpoint/viewer/data/SecretStore.kt",
            "core/src/main/kotlin/app/linkpoint/core/net/EndpointPolicy.kt",
            "app/src/main/kotlin/app/linkpoint/viewer/diagnostics/AutoBugReporter.kt",
            "app/src/main/kotlin/app/linkpoint/viewer/update/UpdateSigner.kt",
            "app/src/main/kotlin/app/linkpoint/viewer/update/UpdateChecker.kt",
            "app/src/main/kotlin/app/linkpoint/viewer/update/UpdateInstaller.kt",
            "app/src/main/kotlin/app/linkpoint/viewer/net/ParcelMediaHttpGuard.kt",
            "core/src/main/kotlin/app/linkpoint/core/login/AccountKey.kt",
            "core/src/main/kotlin/app/linkpoint/core/mcp/McpBridge.kt",
            "app/src/main/kotlin/app/linkpoint/viewer/McpBridgeService.kt",
        )
        for path in protected_samples:
            with self.subTest(path=path):
                self.assertTrue(audit.is_protected_path(path))

    def test_recursive_globs_match_root_and_nested_paths(self) -> None:
        recursive_samples = (
            "AndroidManifest.xml",
            "app/src/main/AndroidManifest.xml",
            "app/src/debug/AndroidManifest.xml",
            "McpServer.kt",
            "app/src/main/kotlin/app/linkpoint/viewer/mcp/McpBridgeService.kt",
            "core/src/androidTest/kotlin/app/linkpoint/core/McpProtocolTest.kt",
        )
        for path in recursive_samples:
            with self.subTest(path=path):
                self.assertTrue(audit.is_protected_path(path))

    def test_safe_paths_are_not_excluded(self) -> None:
        safe_samples = (
            "app/src/main/kotlin/app/linkpoint/viewer/ui/ChatScreen.kt",
            "app/src/test/kotlin/app/linkpoint/viewer/ui/ChatScreenTest.kt",
            "app/src/main/res/values/strings.xml",
            "docs/AUTO-PUBLISH.md",
            "README.md",
            "app/src/main/kotlin/app/linkpoint/viewer/ui/NotMcpScreen.kt",
            "app/src/main/res/xml/other_config.xml",
            "tools/ci/source_scraping_test_allowlist.txt",
            "tools/ci/test_sensitive_paths.py",
            "build-logic/src/test/kotlin/app/linkpoint/buildlogic/SampleTest.kt",
            "core/src/test/kotlin/app/linkpoint/core/McpProtocolTest.kt",
            "core/src/test/kotlin/app/linkpoint/core/RlvaEngineTest.kt",
        )
        for path in safe_samples:
            with self.subTest(path=path):
                self.assertFalse(audit.is_protected_path(path))

    def test_gradle_config_paths_are_protected(self) -> None:
        protected_samples = (
            "app/build.gradle.kts",
            "build.gradle.kts",
            "settings.gradle.kts",
            "gradlew",
            "gradlew.bat",
            "gradle/wrapper/gradle-wrapper.properties",
            "gradle/wrapper/gradle-wrapper.jar",
            "core/build.gradle.kts",
            "mockgrid/build.gradle.kts",
            "gradle.properties",
            "gradle/libs.versions.toml",
            "build-logic/src/main/kotlin/app/linkpoint/buildlogic/AndroidSigningPlugin.kt",
            ".github/actions/setup-android-sdk/action.yml",
            ".github/actions/setup-android-gmd/action.yml",
            ".github/actions/setup-filament-matc/action.yml",
            ".revyl/config.yaml",
            "tools/opensim/install_libgdiplus.sh",
            "tools/opensim/live.py",
            "tools/compile_materials.sh",
        )
        for path in protected_samples:
            with self.subTest(path=path):
                self.assertTrue(audit.is_protected_path(path))

    def test_dynamically_loads_custom_sensitive_paths_policy(self) -> None:
        with tempfile.TemporaryDirectory() as tmpdir:
            custom_policy = Path(tmpdir) / "sensitive-paths.json"
            custom_policy.write_text(
                json.dumps({
                    "version": 1,
                    "default_owners": ["@Kaleaon"],
                    "categories": {
                        "core_protocol": {"owners": ["@Kaleaon"], "paths": ["core/src/main/kotlin/app/linkpoint/core/ViewerSession.kt"]},
                        "filament_rendering": {"owners": ["@Kaleaon"], "paths": ["materials/"]},
                        "security": {"owners": ["@Kaleaon"], "paths": ["custom/guarded/**"]},
                    },
                }),
                encoding="utf-8",
            )
            self.assertTrue(
                audit.is_protected_path("custom/guarded/NewSecret.kt", policy_path=custom_policy)
            )
            self.assertFalse(
                audit.is_protected_path("app/src/main/kotlin/app/linkpoint/viewer/ui/Hud.kt", policy_path=custom_policy)
            )

    def test_full_repo_tracked_files_match_detect_ci_changes_parity(self) -> None:
        tracked_output = subprocess.check_output(
            ["git", "ls-files"],
            cwd=REPO_ROOT,
            text=True,
        )
        tracked_files = [line.strip() for line in tracked_output.splitlines() if line.strip()]
        self.assertGreater(len(tracked_files), 0)

        policy = sp.load_sensitive_path_policy(policy_path=SENSITIVE_PATHS_FILE)
        mismatches: list[str] = []
        world_and_cpp_count = 0
        gradle_script_count = 0
        excluded_unit_test_count = 0
        for rel_path in tracked_files:
            auditor_protected = audit.is_protected_path(rel_path, policy=policy)
            detector_sensitive = bool(detector.classify_sensitive_paths([rel_path], policy=policy)["sensitive"])
            if auditor_protected != detector_sensitive:
                mismatches.append(f"{rel_path}: audit={auditor_protected} detect={detector_sensitive}")
            if rel_path.startswith(("app/src/main/kotlin/app/linkpoint/viewer/world/", "app/src/main/cpp/")):
                world_and_cpp_count += 1
                self.assertTrue(auditor_protected, f"Expected Filament file to be protected: {rel_path}")
            if rel_path.endswith((".gradle", ".gradle.kts")):
                gradle_script_count += 1
                self.assertTrue(auditor_protected, f"Expected Gradle script to be protected: {rel_path}")
            if sp.path_matches_pattern(rel_path, "tools/ci/test_*.py") or sp.path_matches_pattern(rel_path, "**/src/test/**"):
                excluded_unit_test_count += 1
                self.assertFalse(auditor_protected, f"Expected unit test file to be excluded: {rel_path}")

        self.assertEqual(mismatches, [])
        self.assertGreater(world_and_cpp_count, 0)
        self.assertGreater(gradle_script_count, 0)
        self.assertGreater(excluded_unit_test_count, 0)

    def test_all_tracked_gradle_scripts_are_protected_from_automerge(self) -> None:
        tracked_raw = subprocess.check_output(
            ["git", "ls-files", "-z", "--", "*.gradle", "*.gradle.kts"],
            cwd=REPO_ROOT,
            text=True,
        )
        tracked_gradle_scripts = sorted(
            {
                entry.strip()
                for entry in tracked_raw.split("\0")
                if entry.strip() and entry.strip().endswith((".gradle", ".gradle.kts"))
            }
        )
        self.assertIn("build-logic/build.gradle.kts", tracked_gradle_scripts)

        policy = sp.load_sensitive_path_policy(policy_path=SENSITIVE_PATHS_FILE)
        for rel_path in tracked_gradle_scripts:
            with self.subTest(gradle_script=rel_path):
                self.assertTrue(audit.is_protected_path(rel_path, policy=policy))


class ClassificationTest(unittest.TestCase):
    def test_clean_pr_is_queue_eligible_even_when_behind_main_without_conflicts(self) -> None:
        pr = make_pr(mergeable="MERGEABLE", merge_state_status="BEHIND", behind_by=5)
        decision = audit.classify_pr(pr, audit.DEFAULT_REQUIRED_CHECKS)

        self.assertEqual(decision.classification, "queue-eligible")
        self.assertTrue(decision.should_enable_auto_merge)
        self.assertEqual(decision.desired_labels, frozenset())
        self.assertEqual(decision.failing_checks, ())
        self.assertEqual(decision.pending_checks, ())

    def test_clean_status_pr_is_queue_eligible_and_triggers_guarded_direct_merge(self) -> None:
        pr = make_pr(mergeable="MERGEABLE", merge_state_status="CLEAN", behind_by=0)
        decision = audit.classify_pr(pr, audit.DEFAULT_REQUIRED_CHECKS)

        self.assertEqual(decision.classification, "queue-eligible")
        self.assertFalse(decision.should_enable_auto_merge)
        self.assertFalse(decision.should_disable_auto_merge)
        self.assertTrue(decision.should_direct_merge)
        self.assertEqual(decision.desired_labels, frozenset())
        self.assertEqual(decision.failing_checks, ())
        self.assertEqual(decision.pending_checks, ())

        comment = audit.render_triage_comment(decision, pr)
        self.assertIn("#### Merge Queue Ready", comment)
        self.assertIn("CLEAN", comment)
        self.assertIn("guarded direct merge", comment)

    def test_unstable_status_pr_is_queue_eligible_and_triggers_guarded_direct_merge(self) -> None:
        pr = make_pr(mergeable="MERGEABLE", merge_state_status="UNSTABLE", behind_by=0)
        decision = audit.classify_pr(pr, audit.DEFAULT_REQUIRED_CHECKS)

        self.assertEqual(decision.classification, "queue-eligible")
        self.assertFalse(decision.should_enable_auto_merge)
        self.assertFalse(decision.should_disable_auto_merge)
        self.assertTrue(decision.should_direct_merge)
        self.assertEqual(decision.desired_labels, frozenset())
        self.assertEqual(decision.failing_checks, ())
        self.assertEqual(decision.pending_checks, ())

        comment = audit.render_triage_comment(decision, pr)
        self.assertIn("#### Merge Queue Ready", comment)
        self.assertIn("UNSTABLE", comment)
        self.assertIn("guarded direct merge", comment)

    def test_unstable_status_pr_with_failing_optional_check_still_triggers_guarded_direct_merge(self) -> None:
        checks = list(make_passing_checks()) + [
            {
                "__typename": "CheckRun",
                "name": "advisory / Optional Lint",
                "status": "COMPLETED",
                "conclusion": "FAILURE",
                "startedAt": "2026-12-14T10:00:00Z",
                "completedAt": "2026-12-14T10:05:00Z",
            }
        ]
        pr = make_pr(
            mergeable="MERGEABLE",
            merge_state_status="UNSTABLE",
            behind_by=0,
            check_contexts=tuple(checks),
        )
        decision = audit.classify_pr(pr, audit.DEFAULT_REQUIRED_CHECKS)

        self.assertEqual(decision.classification, "queue-eligible")
        self.assertTrue(decision.should_direct_merge)
        self.assertFalse(decision.should_enable_auto_merge)
        self.assertEqual(decision.failing_checks, ())
        self.assertEqual(decision.pending_checks, ())

    def test_unstable_status_pr_blocks_direct_merge_and_auto_merge_when_unsafe_or_pending(self) -> None:
        failing_required = tuple(
            {
                "__typename": "CheckRun",
                "name": "verify / Verify Gate",
                "status": "COMPLETED",
                "conclusion": "FAILURE",
                "startedAt": "2026-12-14T10:00:00Z",
                "completedAt": "2026-12-14T10:20:00Z",
            }
            if c["name"] == "verify / Verify Gate"
            else c
            for c in make_passing_checks()
        )
        pending_required = tuple(
            c for c in make_passing_checks() if c["name"] != "opensim-live / OpenSim Live Gate"
        )
        pending_gate_checks = tuple(
            {
                "__typename": "CheckRun",
                "name": "sensitive-path-gate / Sensitive Path Gate",
                "status": "IN_PROGRESS",
                "conclusion": None,
                "startedAt": "2026-12-14T10:30:00Z",
                "completedAt": None,
            }
            if c["name"] == "sensitive-path-gate / Sensitive Path Gate"
            else c
            for c in make_passing_checks()
        )
        cases = (
            ("failing_required_check", {"check_contexts": failing_required}),
            ("pending_required_check", {"check_contexts": pending_required}),
            ("unresolved_thread", {"unresolved_thread_count": 1}),
            (
                "blocking_review",
                {
                    "review_decision": "CHANGES_REQUESTED",
                    "latest_reviews": (audit.PullRequestReview(author_login="reviewer", state="CHANGES_REQUESTED"),),
                },
            ),
            (
                "protected_path_pending_gate",
                {
                    "changed_files": (".github/workflows/ci.yml",),
                    "check_contexts": pending_gate_checks,
                },
            ),
            ("draft", {"is_draft": True}),
            ("cross_repo_fork", {"is_cross_repository": True}),
            ("in_merge_queue", {"in_merge_queue": True}),
            ("missing_head_oid", {"head_ref_oid": ""}),
        )
        for label, overrides in cases:
            with self.subTest(case=label):
                pr = make_pr(
                    mergeable="MERGEABLE",
                    merge_state_status="UNSTABLE",
                    **overrides,
                )
                decision = audit.classify_pr(pr, audit.DEFAULT_REQUIRED_CHECKS)
                self.assertFalse(decision.should_direct_merge)
                self.assertFalse(decision.should_enable_auto_merge)

    def test_unstable_status_pr_touching_protected_path_direct_merges_when_gate_passes(self) -> None:
        pr = make_pr(
            mergeable="MERGEABLE",
            merge_state_status="UNSTABLE",
            changed_files=(".github/workflows/ci.yml",),
            check_contexts=make_passing_checks(),
        )
        decision = audit.classify_pr(pr, audit.DEFAULT_REQUIRED_CHECKS)
        self.assertEqual(decision.classification, "queue-eligible")
        self.assertFalse(decision.is_excluded)
        self.assertTrue(decision.should_direct_merge)
        self.assertFalse(decision.should_enable_auto_merge)

    def test_direct_merge_blocked_when_in_merge_queue_or_draft_or_missing_head_oid(self) -> None:
        for label, overrides in (
            ("in_merge_queue", {"merge_state_status": "CLEAN", "in_merge_queue": True}),
            ("draft", {"merge_state_status": "CLEAN", "is_draft": True}),
            ("missing_head_oid", {"merge_state_status": "CLEAN", "head_ref_oid": ""}),
            ("behind_not_clean", {"merge_state_status": "BEHIND"}),
        ):
            with self.subTest(case=label):
                pr = make_pr(**overrides)
                decision = audit.classify_pr(pr, audit.DEFAULT_REQUIRED_CHECKS)
                self.assertFalse(decision.should_direct_merge)

    def test_conflicting_pr_gets_merge_conflict_label_and_never_auto_merges(self) -> None:
        pr = make_pr(
            mergeable="CONFLICTING",
            merge_state_status="DIRTY",
            behind_by=25,
            conflicting_files=("app/src/main/res/values/strings.xml",),
        )
        decision = audit.classify_pr(pr, audit.DEFAULT_REQUIRED_CHECKS)

        self.assertEqual(decision.classification, "conflicting")
        self.assertTrue(decision.is_conflicting)
        self.assertTrue(decision.is_stale)
        self.assertFalse(decision.should_enable_auto_merge)
        self.assertEqual(
            decision.desired_labels,
            frozenset({audit.LABEL_MERGE_CONFLICT, audit.LABEL_STALE_BRANCH}),
        )

    def test_unresolved_review_threads_block_auto_merge(self) -> None:
        pr = make_pr(unresolved_thread_count=2)
        decision = audit.classify_pr(pr, audit.DEFAULT_REQUIRED_CHECKS)

        self.assertEqual(decision.classification, "waiting")
        self.assertFalse(decision.should_enable_auto_merge)
        self.assertTrue(
            any("2 unresolved review thread" in r for r in decision.waiting_reasons)
        )

    def test_failing_required_check_blocks_auto_merge(self) -> None:
        checks = [
            {
                "__typename": "CheckRun",
                "name": "verify / Verify Gate",
                "status": "COMPLETED",
                "conclusion": "FAILURE",
                "startedAt": "2026-12-14T10:00:00Z",
                "completedAt": "2026-12-14T10:20:00Z",
            }
            if c["name"] == "verify / Verify Gate"
            else c
            for c in make_passing_checks()
        ]
        pr = make_pr(check_contexts=tuple(checks))
        decision = audit.classify_pr(pr, audit.DEFAULT_REQUIRED_CHECKS)

        self.assertEqual(decision.classification, "waiting")
        self.assertFalse(decision.should_enable_auto_merge)
        self.assertEqual(
            decision.failing_checks, ("verify / Verify Gate",)
        )

    def test_pending_or_missing_required_check_enables_eager_auto_merge(self) -> None:
        checks = list(make_passing_checks())
        checks[0] = {
            "__typename": "CheckRun",
            "name": "sensitive-path-gate / Sensitive Path Gate",
            "status": "IN_PROGRESS",
            "conclusion": None,
            "startedAt": "2026-12-14T10:30:00Z",
            "completedAt": None,
        }
        # Also omit OpenSim Live Gate to test missing check detection
        checks = [c for c in checks if c["name"] != "opensim-live / OpenSim Live Gate"]
        pr = make_pr(check_contexts=tuple(checks))
        decision = audit.classify_pr(pr, audit.DEFAULT_REQUIRED_CHECKS)

        self.assertEqual(decision.classification, "waiting")
        self.assertTrue(decision.should_enable_auto_merge)
        self.assertFalse(decision.should_disable_auto_merge)
        self.assertFalse(decision.should_direct_merge)
        self.assertEqual(
            set(decision.pending_checks),
            {"sensitive-path-gate / Sensitive Path Gate", "opensim-live / OpenSim Live Gate"},
        )

    def test_eager_auto_merge_blocked_when_clean_draft_excluded_conflicting_or_incomplete(self) -> None:
        pending_checks = tuple(
            c for c in make_passing_checks() if c["name"] != "opensim-live / OpenSim Live Gate"
        )
        pending_gate_checks = tuple(
            {
                "__typename": "CheckRun",
                "name": "sensitive-path-gate / Sensitive Path Gate",
                "status": "IN_PROGRESS",
                "conclusion": None,
                "startedAt": "2026-12-14T10:30:00Z",
                "completedAt": None,
            }
            if c["name"] == "sensitive-path-gate / Sensitive Path Gate"
            else c
            for c in pending_checks
        )
        scenarios = (
            ("merge_state_clean", {"merge_state_status": "CLEAN", "check_contexts": pending_checks}),
            ("is_draft", {"is_draft": True, "check_contexts": pending_checks}),
            ("cross_repo_fork", {"is_cross_repository": True, "check_contexts": pending_checks}),
            (
                "protected_path_pending_gate",
                {
                    "changed_files": ("core/src/main/kotlin/app/linkpoint/core/net/UdpCircuit.kt",),
                    "check_contexts": pending_gate_checks,
                },
            ),
            ("conflicting", {"mergeable": "CONFLICTING", "merge_state_status": "DIRTY", "check_contexts": pending_checks}),
            ("unknown_mergeability", {"mergeable": "UNKNOWN", "merge_state_status": "UNKNOWN", "check_contexts": pending_checks}),
            ("unresolved_thread", {"unresolved_thread_count": 1, "check_contexts": pending_checks}),
            (
                "blocking_review",
                {
                    "review_decision": "CHANGES_REQUESTED",
                    "latest_reviews": (
                        audit.PullRequestReview(author_login="reviewer1", state="CHANGES_REQUESTED"),
                    ),
                    "check_contexts": pending_checks,
                },
            ),
            ("files_incomplete", {"files_complete": False, "check_contexts": pending_checks}),
            ("threads_incomplete", {"threads_complete": False, "check_contexts": pending_checks}),
            ("reviews_incomplete", {"reviews_complete": False, "check_contexts": pending_checks}),
            ("check_contexts_incomplete", {"check_contexts_complete": False, "check_contexts": pending_checks}),
        )
        for label, overrides in scenarios:
            with self.subTest(case=label):
                pr = make_pr(**overrides)
                decision = audit.classify_pr(pr, audit.DEFAULT_REQUIRED_CHECKS)
                self.assertFalse(decision.should_enable_auto_merge)
                self.assertFalse(decision.should_direct_merge)

    def test_auto_merge_preserved_when_clean_pr_waits_only_for_pending_checks(self) -> None:
        pending_checks = tuple(
            c for c in make_passing_checks() if c["name"] != "opensim-live / OpenSim Live Gate"
        )
        pr = make_pr(
            auto_merge_enabled=True,
            merge_state_status="BLOCKED",
            check_contexts=pending_checks,
        )
        decision = audit.classify_pr(pr, audit.DEFAULT_REQUIRED_CHECKS)
        self.assertEqual(decision.classification, "waiting")
        self.assertFalse(decision.should_enable_auto_merge)
        self.assertFalse(decision.should_disable_auto_merge)
        self.assertFalse(decision.should_direct_merge)

    def test_auto_merge_revoked_on_failing_check_unresolved_thread_or_incomplete_metadata(self) -> None:
        failing_checks = tuple(
            {
                "__typename": "CheckRun",
                "name": "verify / Verify Gate",
                "status": "COMPLETED",
                "conclusion": "FAILURE",
                "startedAt": "2026-12-14T10:00:00Z",
                "completedAt": "2026-12-14T10:20:00Z",
            }
            if c["name"] == "verify / Verify Gate"
            else c
            for c in make_passing_checks()
        )
        scenarios = (
            ("failing_check", {"check_contexts": failing_checks}),
            ("unresolved_thread", {"unresolved_thread_count": 1}),
            ("files_incomplete", {"files_complete": False}),
            ("threads_incomplete", {"threads_complete": False}),
            ("reviews_incomplete", {"reviews_complete": False}),
            ("check_contexts_incomplete", {"check_contexts_complete": False}),
            ("external_fork", {"is_cross_repository": True}),
        )
        for label, overrides in scenarios:
            with self.subTest(case=label):
                pr = make_pr(auto_merge_enabled=True, **overrides)
                decision = audit.classify_pr(pr, audit.DEFAULT_REQUIRED_CHECKS)
                self.assertTrue(decision.should_disable_auto_merge)
                self.assertFalse(decision.should_enable_auto_merge)
                self.assertFalse(decision.should_direct_merge)

    def test_latest_rerun_passing_overrides_earlier_failure(self) -> None:
        checks = list(make_passing_checks())
        checks.append(
            {
                "__typename": "CheckRun",
                "name": "verify / Verify Gate",
                "status": "COMPLETED",
                "conclusion": "FAILURE",
                "startedAt": "2026-12-14T09:00:00Z",
                "completedAt": "2026-12-14T09:10:00Z",
            }
        )
        pr = make_pr(check_contexts=tuple(checks))
        decision = audit.classify_pr(pr, audit.DEFAULT_REQUIRED_CHECKS)

        self.assertEqual(decision.classification, "queue-eligible")
        self.assertTrue(decision.should_enable_auto_merge)

    def test_newer_in_progress_rerun_beats_older_completed_success(self) -> None:
        older_success = {
            "__typename": "CheckRun",
            "name": "verify / Verify Gate",
            "status": "COMPLETED",
            "conclusion": "SUCCESS",
            "startedAt": "2026-12-16T19:00:00Z",
            "completedAt": "2026-12-16T19:10:00Z",
        }
        newer_in_progress = {
            "__typename": "CheckRun",
            "name": "verify / Verify Gate",
            "status": "IN_PROGRESS",
            "conclusion": None,
            "startedAt": "2026-12-16T20:00:00Z",
            "completedAt": None,
        }
        for order_name, contexts in (
            ("older_then_newer", (older_success, newer_in_progress)),
            ("newer_then_older", (newer_in_progress, older_success)),
        ):
            with self.subTest(order=order_name):
                passing, failing, pending = audit.evaluate_required_checks(
                    ("verify / Verify Gate",),
                    contexts,
                )
                self.assertEqual(passing, ())
                self.assertEqual(failing, ())
                self.assertEqual(pending, ("verify / Verify Gate",))

    def test_newer_queued_rerun_without_timestamps_beats_older_completed_success(
        self,
    ) -> None:
        older_success = {
            "__typename": "CheckRun",
            "name": "verify / Verify Gate",
            "status": "COMPLETED",
            "conclusion": "SUCCESS",
            "startedAt": "2026-12-16T19:00:00Z",
            "completedAt": "2026-12-16T19:10:00Z",
        }
        newer_queued = {
            "__typename": "CheckRun",
            "name": "verify / Verify Gate",
            "status": "QUEUED",
            "conclusion": None,
            "startedAt": None,
            "completedAt": None,
        }
        for order_name, contexts in (
            ("older_then_newer", (older_success, newer_queued)),
            ("newer_then_older", (newer_queued, older_success)),
        ):
            with self.subTest(order=order_name):
                passing, failing, pending = audit.evaluate_required_checks(
                    ("verify / Verify Gate",),
                    contexts,
                )
                self.assertEqual(passing, ())
                self.assertEqual(failing, ())
                self.assertEqual(pending, ("verify / Verify Gate",))

    def test_same_started_at_prefers_completed_check_run(self) -> None:
        in_progress = {
            "__typename": "CheckRun",
            "name": "verify / Verify Gate",
            "status": "IN_PROGRESS",
            "conclusion": None,
            "startedAt": "2026-12-16T20:00:00Z",
            "completedAt": None,
        }
        completed = {
            "__typename": "CheckRun",
            "name": "verify / Verify Gate",
            "status": "COMPLETED",
            "conclusion": "SUCCESS",
            "startedAt": "2026-12-16T20:00:00Z",
            "completedAt": "2026-12-16T20:05:00Z",
        }
        for order_name, contexts in (
            ("in_progress_then_completed", (in_progress, completed)),
            ("completed_then_in_progress", (completed, in_progress)),
        ):
            with self.subTest(order=order_name):
                passing, failing, pending = audit.evaluate_required_checks(
                    ("verify / Verify Gate",),
                    contexts,
                )
                self.assertEqual(passing, ("verify / Verify Gate",))
                self.assertEqual(failing, ())
                self.assertEqual(pending, ())

    def test_excluded_protocol_filament_security_paths_never_auto_merge_without_passing_gate(self) -> None:
        failing_gate_checks = tuple(
            {
                "__typename": "CheckRun",
                "name": "sensitive-path-gate / Sensitive Path Gate",
                "status": "COMPLETED",
                "conclusion": "FAILURE",
                "startedAt": "2026-12-14T10:00:00Z",
                "completedAt": "2026-12-14T10:05:00Z",
            }
            if c["name"] == "sensitive-path-gate / Sensitive Path Gate"
            else c
            for c in make_passing_checks()
        )
        for rel_path in (
            "core/src/main/kotlin/app/linkpoint/core/net/Protocol.kt",
            "app/src/main/kotlin/app/linkpoint/viewer/world/WorldRenderer.kt",
            "app/src/main/cpp/linkpoint_texcomp.cpp",
            "materials/water.mat",
            "app/src/main/assets/materials/water.filamat",
            "app/src/main/kotlin/app/linkpoint/viewer/security/TokenVault.kt",
            "app/src/main/kotlin/app/linkpoint/viewer/firebase/LinkpointFirebaseAccountRepository.kt",
            "app/src/main/kotlin/app/linkpoint/viewer/ui/FirebaseAccountSettingsPanel.kt",
            "app/google-services.json",
            "firebase.json",
            ".firebaserc",
            "firestore.rules",
            "firestore.indexes.json",
            "tools/firebase-rules-tests/rules.test.mjs",
            "app/src/main/kotlin/app/linkpoint/viewer/data/SecretStore.kt",
            "app/src/main/kotlin/app/linkpoint/viewer/update/UpdateSigner.kt",
            "app/src/main/kotlin/app/linkpoint/viewer/update/UpdateChecker.kt",
            "app/src/main/kotlin/app/linkpoint/viewer/update/UpdateInstaller.kt",
            "app/src/main/kotlin/app/linkpoint/viewer/diagnostics/AutoBugReporter.kt",
            "app/src/main/kotlin/app/linkpoint/viewer/net/ParcelMediaHttpGuard.kt",
            "app/src/main/AndroidManifest.xml",
            "app/src/main/res/xml/network_security_config.xml",
            "app/src/debug/res/xml/network_security_config.xml",
            "app/src/main/res/xml/data_extraction_rules.xml",
            "app/src/main/res/xml/file_paths.xml",
            "app/src/main/kotlin/app/linkpoint/viewer/McpBridge.kt",
            "app/src/main/kotlin/app/linkpoint/viewer/McpBridgeService.kt",
            "app/src/main/kotlin/app/linkpoint/viewer/host/AppViewerHostBridge.kt",
            "viewer-host/src/main/kotlin/app/linkpoint/viewer/host/ViewerHostBridge.kt",
            ".github/CODEOWNERS",
            ".github/sensitive-paths.json",
            ".github/workflows/pr-audit.yml",
            ".github/rulesets/main-protection.json",
            "tools/ci/check_repo_guardrails.sh",
            "tools/ci/filament_matc.sha256",
            "gradle/verification-metadata.xml",
            "gradle/verification-keyring.keys",
            "build-logic/src/main/kotlin/app/linkpoint/buildlogic/AndroidSigningPlugin.kt",
        ):
            with self.subTest(rel_path=rel_path):
                pr = make_pr(changed_files=(rel_path,), check_contexts=failing_gate_checks)
                decision = audit.classify_pr(pr, audit.DEFAULT_REQUIRED_CHECKS)
                self.assertEqual(decision.classification, "excluded")
                self.assertFalse(decision.should_enable_auto_merge)
                self.assertFalse(decision.should_direct_merge)
                self.assertIn(audit.LABEL_AUTO_MERGE_EXCLUDED, decision.desired_labels)
                self.assertEqual(decision.protected_paths, (rel_path,))

    def test_protected_path_is_waiting_when_gate_queued_or_in_progress(self) -> None:
        base_other_checks = tuple(
            c for c in make_passing_checks() if c["name"] != "sensitive-path-gate / Sensitive Path Gate"
        )
        for status in ("QUEUED", "IN_PROGRESS"):
            with self.subTest(gate_status=status):
                active_gate_checks = base_other_checks + (
                    {
                        "__typename": "CheckRun",
                        "name": "sensitive-path-gate / Sensitive Path Gate",
                        "status": status,
                        "conclusion": None,
                        "startedAt": "2026-12-14T10:30:00Z" if status == "IN_PROGRESS" else None,
                        "completedAt": None,
                    },
                )
                pr = make_pr(
                    changed_files=("app/src/main/kotlin/app/linkpoint/viewer/world/WorldRenderer.kt",),
                    labels=(audit.LABEL_AUTO_MERGE_EXCLUDED,),
                    merge_state_status="CLEAN",
                    check_contexts=active_gate_checks,
                )
                decision = audit.classify_pr(pr, audit.DEFAULT_REQUIRED_CHECKS)
                self.assertEqual(decision.classification, "waiting")
                self.assertFalse(decision.is_excluded)
                self.assertNotIn(audit.LABEL_AUTO_MERGE_EXCLUDED, decision.desired_labels)
                self.assertFalse(decision.should_enable_auto_merge)
                self.assertFalse(decision.should_direct_merge)
                plan = audit.plan_actions(pr, decision)
                self.assertEqual(plan.labels_to_remove, (audit.LABEL_AUTO_MERGE_EXCLUDED,))

    def test_protected_path_stays_excluded_when_gate_failing_or_incomplete(self) -> None:
        base_other_checks = tuple(
            c for c in make_passing_checks() if c["name"] != "sensitive-path-gate / Sensitive Path Gate"
        )
        failing_gate = base_other_checks + (
            {
                "__typename": "CheckRun",
                "name": "sensitive-path-gate / Sensitive Path Gate",
                "status": "COMPLETED",
                "conclusion": "FAILURE",
                "startedAt": "2026-12-14T10:30:00Z",
                "completedAt": "2026-12-14T10:31:00Z",
            },
        )
        scenarios = (
            ("failing_gate", {"check_contexts": failing_gate}),
            ("incomplete_check_contexts", {"check_contexts": make_passing_checks(), "check_contexts_complete": False}),
            ("missing_head_ref_oid", {"check_contexts": make_passing_checks(), "head_ref_oid": ""}),
        )
        for label, overrides in scenarios:
            with self.subTest(case=label):
                pr = make_pr(
                    changed_files=("app/src/main/kotlin/app/linkpoint/viewer/world/WorldRenderer.kt",),
                    **overrides,
                )
                decision = audit.classify_pr(pr, audit.DEFAULT_REQUIRED_CHECKS)
                self.assertEqual(decision.classification, "excluded")
                self.assertTrue(decision.is_excluded)
                self.assertIn(audit.LABEL_AUTO_MERGE_EXCLUDED, decision.desired_labels)
                self.assertFalse(decision.should_enable_auto_merge)
                self.assertFalse(decision.should_direct_merge)

    def test_protected_path_is_waiting_without_excluded_label_when_gate_missing_or_zero_checks(self) -> None:
        base_other_checks = tuple(
            c for c in make_passing_checks() if c["name"] != "sensitive-path-gate / Sensitive Path Gate"
        )
        scenarios = (
            ("zero_check_contexts", (), audit.DEFAULT_REQUIRED_CHECKS),
            ("missing_gate_only", base_other_checks, ("sensitive-path-gate / Sensitive Path Gate",)),
        )
        for label, check_contexts, expected_missing in scenarios:
            with self.subTest(case=label):
                pr = make_pr(
                    changed_files=("app/src/main/kotlin/app/linkpoint/viewer/world/WorldRenderer.kt",),
                    labels=(audit.LABEL_AUTO_MERGE_EXCLUDED,),
                    merge_state_status="BLOCKED",
                    check_contexts=check_contexts,
                )
                decision = audit.classify_pr(pr, audit.DEFAULT_REQUIRED_CHECKS)
                self.assertEqual(decision.classification, "waiting")
                self.assertFalse(decision.is_excluded)
                self.assertNotIn(audit.LABEL_AUTO_MERGE_EXCLUDED, decision.desired_labels)
                self.assertFalse(decision.should_enable_auto_merge)
                self.assertFalse(decision.should_direct_merge)
                self.assertEqual(decision.active_pending_checks, ())
                self.assertEqual(decision.missing_checks, expected_missing)
                plan = audit.plan_actions(pr, decision)
                self.assertEqual(plan.labels_to_remove, (audit.LABEL_AUTO_MERGE_EXCLUDED,))

    def test_evaluate_required_checks_distinguishes_missing_from_active_pending(self) -> None:
        contexts = (
            {
                "__typename": "CheckRun",
                "name": "sensitive-path-gate / Sensitive Path Gate",
                "status": "COMPLETED",
                "conclusion": "SUCCESS",
                "startedAt": "2026-12-22T10:00:00Z",
                "completedAt": "2026-12-22T10:01:00Z",
            },
            {
                "__typename": "CheckRun",
                "name": "verify / Verify Gate",
                "status": "IN_PROGRESS",
                "conclusion": None,
                "startedAt": "2026-12-22T10:00:00Z",
                "completedAt": None,
            },
        )
        passing, failing, active_pending, missing = audit.evaluate_required_checks(
            audit.DEFAULT_REQUIRED_CHECKS,
            contexts,
            include_missing=True,
        )
        self.assertEqual(passing, ("sensitive-path-gate / Sensitive Path Gate",))
        self.assertEqual(failing, ())
        self.assertEqual(active_pending, ("verify / Verify Gate",))
        self.assertEqual(missing, ("opensim-live / OpenSim Live Gate",))

        passing_3, failing_3, pending_3 = audit.evaluate_required_checks(
            audit.DEFAULT_REQUIRED_CHECKS,
            contexts,
        )
        self.assertEqual(passing_3, ("sensitive-path-gate / Sensitive Path Gate",))
        self.assertEqual(failing_3, ())
        self.assertEqual(pending_3, ("verify / Verify Gate", "opensim-live / OpenSim Live Gate"))

    def test_evaluate_required_checks_classifies_completed_skipped_as_missing_not_failing(self) -> None:
        skipped_contexts = (
            {
                "__typename": "CheckRun",
                "name": "sensitive-path-gate / Sensitive Path Gate",
                "status": "COMPLETED",
                "conclusion": "SKIPPED",
                "startedAt": "2026-12-26T10:00:00Z",
                "completedAt": "2026-12-26T10:00:01Z",
            },
            {
                "__typename": "CheckRun",
                "name": "opensim-live / OpenSim Live Gate",
                "status": "COMPLETED",
                "conclusion": "SKIPPED",
                "startedAt": "2026-12-26T10:00:00Z",
                "completedAt": "2026-12-26T10:00:01Z",
            },
        )
        passing, failing, active_pending, missing = audit.evaluate_required_checks_detailed(
            audit.DEFAULT_REQUIRED_CHECKS,
            skipped_contexts,
        )
        self.assertEqual(passing, ())
        self.assertEqual(failing, ())
        self.assertEqual(active_pending, ())
        self.assertEqual(
            missing,
            (
                "sensitive-path-gate / Sensitive Path Gate",
                "verify / Verify Gate",
                "opensim-live / OpenSim Live Gate",
            ),
        )

        # Real failure conclusions must remain in failing.
        for conclusion in ("FAILURE", "TIMED_OUT", "ACTION_REQUIRED", "CANCELLED"):
            with self.subTest(conclusion=conclusion):
                contexts = (
                    {
                        "__typename": "CheckRun",
                        "name": "sensitive-path-gate / Sensitive Path Gate",
                        "status": "COMPLETED",
                        "conclusion": "SUCCESS",
                        "startedAt": "2026-12-26T10:00:00Z",
                        "completedAt": "2026-12-26T10:01:00Z",
                    },
                    {
                        "__typename": "CheckRun",
                        "name": "verify / Verify Gate",
                        "status": "COMPLETED",
                        "conclusion": conclusion,
                        "startedAt": "2026-12-26T10:00:00Z",
                        "completedAt": "2026-12-26T10:02:00Z",
                    },
                    {
                        "__typename": "CheckRun",
                        "name": "opensim-live / OpenSim Live Gate",
                        "status": "COMPLETED",
                        "conclusion": "SKIPPED",
                        "startedAt": "2026-12-26T10:00:00Z",
                        "completedAt": "2026-12-26T10:00:01Z",
                    },
                )
                p, f, ap, m = audit.evaluate_required_checks_detailed(
                    audit.DEFAULT_REQUIRED_CHECKS,
                    contexts,
                )
                self.assertEqual(p, ("sensitive-path-gate / Sensitive Path Gate",))
                self.assertEqual(f, ("verify / Verify Gate",))
                self.assertEqual(ap, ())
                self.assertEqual(m, ("opensim-live / OpenSim Live Gate",))

        # Newer SUCCESS or FAILURE run overrides an older draft-era SKIPPED run.
        for newer_conclusion, expect_pass, expect_fail in (
            ("SUCCESS", ("sensitive-path-gate / Sensitive Path Gate",), ()),
            ("FAILURE", (), ("sensitive-path-gate / Sensitive Path Gate",)),
        ):
            with self.subTest(newer_conclusion=newer_conclusion):
                contexts = (
                    {
                        "__typename": "CheckRun",
                        "name": "sensitive-path-gate / Sensitive Path Gate",
                        "status": "COMPLETED",
                        "conclusion": "SKIPPED",
                        "startedAt": "2026-12-26T09:00:00Z",
                        "completedAt": "2026-12-26T09:00:01Z",
                    },
                    {
                        "__typename": "CheckRun",
                        "name": "sensitive-path-gate / Sensitive Path Gate",
                        "status": "COMPLETED",
                        "conclusion": newer_conclusion,
                        "startedAt": "2026-12-26T10:00:00Z",
                        "completedAt": "2026-12-26T10:01:00Z",
                    },
                )
                p, f, ap, m = audit.evaluate_required_checks_detailed(
                    ("sensitive-path-gate / Sensitive Path Gate",),
                    contexts,
                )
                self.assertEqual(p, expect_pass)
                self.assertEqual(f, expect_fail)
                self.assertEqual(ap, ())
                self.assertEqual(m, ())

    def test_skipped_required_checks_keep_protected_path_waiting_and_block_merge_and_auto_merge(self) -> None:
        skipped_draft_era_checks = (
            {
                "__typename": "CheckRun",
                "name": "sensitive-path-gate / Sensitive Path Gate",
                "status": "COMPLETED",
                "conclusion": "SKIPPED",
                "startedAt": "2026-12-26T10:00:00Z",
                "completedAt": "2026-12-26T10:00:01Z",
            },
            {
                "__typename": "CheckRun",
                "name": "opensim-live / OpenSim Live Gate",
                "status": "COMPLETED",
                "conclusion": "SKIPPED",
                "startedAt": "2026-12-26T10:00:00Z",
                "completedAt": "2026-12-26T10:00:01Z",
            },
        )
        # Protected-path PR with draft-era SKIPPED Sensitive Path Gate stays waiting (not excluded),
        # clears stale auto-merge-excluded, blocks merge/auto-merge, and reports Pending/missing.
        protected_pr = make_pr(
            changed_files=("app/src/main/kotlin/app/linkpoint/viewer/world/WorldRenderer.kt",),
            labels=(audit.LABEL_AUTO_MERGE_EXCLUDED,),
            merge_state_status="CLEAN",
            check_contexts=skipped_draft_era_checks,
        )
        protected_decision = audit.classify_pr(protected_pr, audit.DEFAULT_REQUIRED_CHECKS)
        self.assertEqual(protected_decision.classification, "waiting")
        self.assertFalse(protected_decision.is_excluded)
        self.assertNotIn(audit.LABEL_AUTO_MERGE_EXCLUDED, protected_decision.desired_labels)
        self.assertEqual(protected_decision.failing_checks, ())
        self.assertEqual(protected_decision.missing_checks, audit.DEFAULT_REQUIRED_CHECKS)
        self.assertFalse(protected_decision.should_enable_auto_merge)
        self.assertFalse(protected_decision.should_direct_merge)
        plan = audit.plan_actions(protected_pr, protected_decision)
        self.assertEqual(plan.labels_to_remove, (audit.LABEL_AUTO_MERGE_EXCLUDED,))
        comment = audit.render_triage_comment(protected_decision, protected_pr)
        self.assertIn("Pending/missing required check(s):", comment)
        self.assertNotIn("Failing required check(s):", comment)

        # Non-protected-path PR with draft-era SKIPPED checks also stays fail-closed for eager auto-merge.
        regular_pr = make_pr(
            changed_files=("README.md",),
            merge_state_status="BLOCKED",
            auto_merge_enabled=False,
            check_contexts=skipped_draft_era_checks,
        )
        regular_decision = audit.classify_pr(regular_pr, audit.DEFAULT_REQUIRED_CHECKS)
        self.assertEqual(regular_decision.classification, "waiting")
        self.assertFalse(regular_decision.is_excluded)
        self.assertEqual(regular_decision.failing_checks, ())
        self.assertFalse(regular_decision.should_enable_auto_merge)
        self.assertFalse(regular_decision.should_direct_merge)
        regular_comment = audit.render_triage_comment(regular_decision, regular_pr)
        self.assertIn("Pending/missing required check(s):", regular_comment)
        self.assertNotIn("Failing required check(s):", regular_comment)

        # If auto-merge was previously enabled while required checks are SKIPPED, disable it (fail-closed).
        regular_pr_with_auto_merge = make_pr(
            changed_files=("README.md",),
            merge_state_status="BLOCKED",
            auto_merge_enabled=True,
            check_contexts=skipped_draft_era_checks,
        )
        disable_decision = audit.classify_pr(regular_pr_with_auto_merge, audit.DEFAULT_REQUIRED_CHECKS)
        self.assertFalse(disable_decision.should_enable_auto_merge)
        self.assertTrue(disable_decision.should_disable_auto_merge)

        # Non-skipped IN_PROGRESS required checks on a non-protected PR still allow eager auto-merge.
        active_pending_pr = make_pr(
            changed_files=("README.md",),
            merge_state_status="BLOCKED",
            auto_merge_enabled=False,
            check_contexts=(
                {
                    "__typename": "CheckRun",
                    "name": "sensitive-path-gate / Sensitive Path Gate",
                    "status": "COMPLETED",
                    "conclusion": "SUCCESS",
                    "startedAt": "2026-12-26T10:00:00Z",
                    "completedAt": "2026-12-26T10:01:00Z",
                },
                {
                    "__typename": "CheckRun",
                    "name": "verify / Verify Gate",
                    "status": "IN_PROGRESS",
                    "conclusion": None,
                    "startedAt": "2026-12-26T10:00:00Z",
                    "completedAt": None,
                },
                {
                    "__typename": "CheckRun",
                    "name": "opensim-live / OpenSim Live Gate",
                    "status": "COMPLETED",
                    "conclusion": "SUCCESS",
                    "startedAt": "2026-12-26T10:00:00Z",
                    "completedAt": "2026-12-26T10:01:00Z",
                },
            ),
        )
        active_decision = audit.classify_pr(active_pending_pr, audit.DEFAULT_REQUIRED_CHECKS)
        self.assertTrue(active_decision.should_enable_auto_merge)

    def test_protected_path_unlocks_auto_merge_and_clears_label_once_gate_succeeds(self) -> None:
        protected_file = "app/src/main/kotlin/app/linkpoint/viewer/world/WorldRenderer.kt"
        # Case 1: All checks pass, BEHIND -> queue-eligible + enable auto-merge + remove excluded label
        pr_behind = make_pr(
            changed_files=(protected_file,),
            labels=(audit.LABEL_AUTO_MERGE_EXCLUDED,),
            merge_state_status="BEHIND",
            check_contexts=make_passing_checks(),
        )
        decision_behind = audit.classify_pr(pr_behind, audit.DEFAULT_REQUIRED_CHECKS)
        self.assertEqual(decision_behind.classification, "queue-eligible")
        self.assertFalse(decision_behind.is_excluded)
        self.assertNotIn(audit.LABEL_AUTO_MERGE_EXCLUDED, decision_behind.desired_labels)
        self.assertTrue(decision_behind.should_enable_auto_merge)
        self.assertFalse(decision_behind.should_direct_merge)
        plan_behind = audit.plan_actions(pr_behind, decision_behind)
        self.assertEqual(plan_behind.labels_to_remove, (audit.LABEL_AUTO_MERGE_EXCLUDED,))
        self.assertTrue(plan_behind.enable_auto_merge)

        # Case 2: All checks pass, CLEAN -> queue-eligible + direct merge + remove excluded label
        pr_clean = make_pr(
            changed_files=(protected_file,),
            labels=(audit.LABEL_AUTO_MERGE_EXCLUDED,),
            merge_state_status="CLEAN",
            check_contexts=make_passing_checks(),
        )
        decision_clean = audit.classify_pr(pr_clean, audit.DEFAULT_REQUIRED_CHECKS)
        self.assertEqual(decision_clean.classification, "queue-eligible")
        self.assertFalse(decision_clean.is_excluded)
        self.assertTrue(decision_clean.should_direct_merge)
        self.assertFalse(decision_clean.should_enable_auto_merge)
        plan_clean = audit.plan_actions(pr_clean, decision_clean)
        self.assertEqual(plan_clean.labels_to_remove, (audit.LABEL_AUTO_MERGE_EXCLUDED,))
        self.assertTrue(plan_clean.direct_merge)

        # Case 3: Sensitive Path Gate passed on headRefOid while verify is still pending -> waiting + eager auto-merge
        gate_passed_verify_pending = tuple(
            c for c in make_passing_checks() if c["name"] != "verify / Verify Gate"
        )
        pr_waiting = make_pr(
            changed_files=(protected_file,),
            labels=(audit.LABEL_AUTO_MERGE_EXCLUDED,),
            merge_state_status="BLOCKED",
            check_contexts=gate_passed_verify_pending,
        )
        decision_waiting = audit.classify_pr(pr_waiting, audit.DEFAULT_REQUIRED_CHECKS)
        self.assertEqual(decision_waiting.classification, "waiting")
        self.assertFalse(decision_waiting.is_excluded)
        self.assertNotIn(audit.LABEL_AUTO_MERGE_EXCLUDED, decision_waiting.desired_labels)
        self.assertTrue(decision_waiting.should_enable_auto_merge)
        self.assertFalse(decision_waiting.should_direct_merge)
        plan_waiting = audit.plan_actions(pr_waiting, decision_waiting)
        self.assertEqual(plan_waiting.labels_to_remove, (audit.LABEL_AUTO_MERGE_EXCLUDED,))
        self.assertTrue(plan_waiting.enable_auto_merge)

    def test_protected_path_with_passing_gate_still_blocked_by_reviews_threads_or_fork(self) -> None:
        protected_file = "core/src/main/kotlin/app/linkpoint/core/net/UdpCircuit.kt"
        blocked_scenarios = (
            ("cross_repo_fork", {"is_cross_repository": True}, "excluded"),
            ("changes_requested_decision", {"review_decision": "CHANGES_REQUESTED"}, "waiting"),
            (
                "reviewer_requested_changes",
                {
                    "latest_reviews": (
                        audit.PullRequestReview(author_login="reviewer1", state="CHANGES_REQUESTED"),
                    )
                },
                "waiting",
            ),
            ("unresolved_threads", {"unresolved_thread_count": 1}, "waiting"),
            ("threads_incomplete", {"threads_complete": False}, "waiting"),
            ("reviews_incomplete", {"reviews_complete": False}, "waiting"),
            ("files_incomplete", {"files_complete": False}, "excluded"),
        )
        for label, overrides, expected_classification in blocked_scenarios:
            with self.subTest(case=label):
                pr = make_pr(
                    changed_files=(protected_file,),
                    check_contexts=make_passing_checks(),
                    **overrides,
                )
                decision = audit.classify_pr(pr, audit.DEFAULT_REQUIRED_CHECKS)
                self.assertEqual(decision.classification, expected_classification)
                self.assertFalse(decision.should_enable_auto_merge)
                self.assertFalse(decision.should_direct_merge)

    def test_new_commit_invalidating_gate_disables_auto_merge_and_readds_excluded_label_on_failure(self) -> None:
        protected_file = "core/src/main/kotlin/app/linkpoint/core/net/UdpCircuit.kt"
        pending_gate_checks = tuple(
            {
                "__typename": "CheckRun",
                "name": "sensitive-path-gate / Sensitive Path Gate",
                "status": "IN_PROGRESS",
                "conclusion": None,
                "startedAt": "2026-12-14T11:00:00Z",
                "completedAt": None,
            }
            if c["name"] == "sensitive-path-gate / Sensitive Path Gate"
            else c
            for c in make_passing_checks()
        )
        pr_pending = make_pr(
            changed_files=(protected_file,),
            auto_merge_enabled=True,
            labels=(),
            check_contexts=pending_gate_checks,
        )
        decision_pending = audit.classify_pr(pr_pending, audit.DEFAULT_REQUIRED_CHECKS)
        self.assertEqual(decision_pending.classification, "waiting")
        self.assertFalse(decision_pending.is_excluded)
        self.assertTrue(decision_pending.should_disable_auto_merge)
        self.assertFalse(decision_pending.should_enable_auto_merge)
        self.assertFalse(decision_pending.should_direct_merge)
        self.assertNotIn(audit.LABEL_AUTO_MERGE_EXCLUDED, decision_pending.desired_labels)

        plan_pending = audit.plan_actions(pr_pending, decision_pending)
        self.assertEqual(plan_pending.labels_to_add, ())
        self.assertTrue(plan_pending.disable_auto_merge)

        failing_gate_checks = tuple(
            {
                "__typename": "CheckRun",
                "name": "sensitive-path-gate / Sensitive Path Gate",
                "status": "COMPLETED",
                "conclusion": "FAILURE",
                "startedAt": "2026-12-14T11:00:00Z",
                "completedAt": "2026-12-14T11:01:00Z",
            }
            if c["name"] == "sensitive-path-gate / Sensitive Path Gate"
            else c
            for c in make_passing_checks()
        )
        pr_failed = make_pr(
            changed_files=(protected_file,),
            auto_merge_enabled=True,
            labels=(),
            check_contexts=failing_gate_checks,
        )
        decision_failed = audit.classify_pr(pr_failed, audit.DEFAULT_REQUIRED_CHECKS)
        self.assertEqual(decision_failed.classification, "excluded")
        self.assertTrue(decision_failed.is_excluded)
        self.assertTrue(decision_failed.should_disable_auto_merge)
        self.assertFalse(decision_failed.should_enable_auto_merge)
        self.assertFalse(decision_failed.should_direct_merge)
        self.assertIn(audit.LABEL_AUTO_MERGE_EXCLUDED, decision_failed.desired_labels)

        plan_failed = audit.plan_actions(pr_failed, decision_failed)
        self.assertEqual(plan_failed.labels_to_add, (audit.LABEL_AUTO_MERGE_EXCLUDED,))
        self.assertTrue(plan_failed.disable_auto_merge)

    def test_missing_or_malformed_sensitive_paths_policy_fails_closed(self) -> None:
        pr = make_pr(changed_files=("app/src/main/kotlin/app/linkpoint/viewer/ui/HudScreen.kt",))
        with tempfile.TemporaryDirectory() as tmpdir:
            missing_policy = Path(tmpdir) / "missing-sensitive-paths.json"
            decision_missing = audit.classify_pr(
                pr,
                audit.DEFAULT_REQUIRED_CHECKS,
                sensitive_paths=missing_policy,
            )
            self.assertEqual(decision_missing.classification, "excluded")
            self.assertFalse(decision_missing.should_enable_auto_merge)
            self.assertIn(audit.LABEL_AUTO_MERGE_EXCLUDED, decision_missing.desired_labels)
            self.assertTrue(
                any("Failed to load sensitive-paths policy" in r for r in decision_missing.exclusion_reasons)
            )

            malformed_policy = Path(tmpdir) / "malformed-sensitive-paths.json"
            malformed_policy.write_text("{not valid json", encoding="utf-8")
            decision_malformed = audit.classify_pr(
                pr,
                audit.DEFAULT_REQUIRED_CHECKS,
                sensitive_paths=malformed_policy,
            )
            self.assertEqual(decision_malformed.classification, "excluded")
            self.assertFalse(decision_malformed.should_enable_auto_merge)
            self.assertIn(audit.LABEL_AUTO_MERGE_EXCLUDED, decision_malformed.desired_labels)
            self.assertTrue(
                any("Failed to load sensitive-paths policy" in r for r in decision_malformed.exclusion_reasons)
            )

            # Verify audit_pull_requests also fails closed and applies auto-merge-excluded without enabling auto-merge
            client = RecordingClient()
            results = audit.audit_pull_requests(
                client=client,
                pull_requests=[pr],
                required_checks=audit.DEFAULT_REQUIRED_CHECKS,
                merge_method="MERGE",
                dry_run=False,
                sensitive_paths=malformed_policy,
            )
            self.assertEqual(results[0]["classification"], "excluded")
            self.assertEqual(results[0]["desired_labels"], [audit.LABEL_AUTO_MERGE_EXCLUDED])
            self.assertEqual(results[0]["auto_merge_action"], "none")
            self.assertFalse(results[0]["enable_auto_merge"])
            self.assertFalse(any(call[0] == "enable_auto_merge" for call in client.calls))
            self.assertIn(("add_labels", 101, [audit.LABEL_AUTO_MERGE_EXCLUDED]), client.calls)

    def test_conflicting_pr_touching_protected_path_gets_both_labels(self) -> None:
        unapproved_checks = tuple(
            {
                "__typename": "CheckRun",
                "name": "sensitive-path-gate / Sensitive Path Gate",
                "status": "COMPLETED",
                "conclusion": "FAILURE",
                "startedAt": "2026-12-14T10:00:00Z",
                "completedAt": "2026-12-14T10:01:00Z",
            }
            if c["name"] == "sensitive-path-gate / Sensitive Path Gate"
            else c
            for c in make_passing_checks()
        )
        pr = make_pr(
            mergeable="CONFLICTING",
            merge_state_status="DIRTY",
            behind_by=40,
            changed_files=("core/src/main/kotlin/app/linkpoint/core/login/Login.kt",),
            check_contexts=unapproved_checks,
        )
        decision = audit.classify_pr(pr, audit.DEFAULT_REQUIRED_CHECKS)

        self.assertEqual(decision.classification, "conflicting")
        self.assertFalse(decision.should_enable_auto_merge)
        self.assertEqual(
            decision.desired_labels,
            frozenset(
                {
                    audit.LABEL_MERGE_CONFLICT,
                    audit.LABEL_STALE_BRANCH,
                    audit.LABEL_AUTO_MERGE_EXCLUDED,
                }
            ),
        )

    def test_untrusted_fork_is_excluded_from_auto_merge(self) -> None:
        pr = make_pr(is_cross_repository=True)
        decision = audit.classify_pr(pr, audit.DEFAULT_REQUIRED_CHECKS)

        self.assertEqual(decision.classification, "excluded")
        self.assertFalse(decision.should_enable_auto_merge)
        self.assertIn(audit.LABEL_AUTO_MERGE_EXCLUDED, decision.desired_labels)

    def test_truncated_files_fail_closed(self) -> None:
        pr = make_pr(files_complete=False)
        decision = audit.classify_pr(pr, audit.DEFAULT_REQUIRED_CHECKS)

        self.assertEqual(decision.classification, "excluded")
        self.assertFalse(decision.should_enable_auto_merge)
        self.assertIn(audit.LABEL_AUTO_MERGE_EXCLUDED, decision.desired_labels)

    def test_truncated_empty_files_still_fail_closed_as_excluded(self) -> None:
        pr = make_pr(changed_files=(), files_complete=False)
        decision = audit.classify_pr(pr, audit.DEFAULT_REQUIRED_CHECKS)

        self.assertFalse(decision.is_empty_diff)
        self.assertTrue(decision.is_excluded)
        self.assertEqual(decision.classification, "excluded")
        self.assertFalse(decision.should_enable_auto_merge)
        self.assertIn(audit.LABEL_AUTO_MERGE_EXCLUDED, decision.desired_labels)

    def test_empty_diff_pr_stays_waiting_disables_auto_merge_and_posts_triage_comment(self) -> None:
        pr = make_pr(
            changed_files=(),
            files_complete=True,
            behind_by=2,
            auto_merge_enabled=False,
        )
        decision = audit.classify_pr(pr, audit.DEFAULT_REQUIRED_CHECKS)

        self.assertTrue(decision.is_empty_diff)
        self.assertFalse(decision.is_excluded)
        self.assertEqual(decision.classification, "waiting")
        self.assertFalse(decision.should_enable_auto_merge)
        self.assertFalse(decision.should_disable_auto_merge)
        self.assertTrue(
            any("0 changed files" in reason for reason in decision.waiting_reasons),
            decision.waiting_reasons,
        )

        plan = audit.plan_actions(pr, decision)
        self.assertEqual(plan.comment_action, "create")
        self.assertIsNotNone(plan.comment_body)
        assert plan.comment_body is not None
        self.assertIn("#### Empty Diff Detected", plan.comment_body)
        self.assertIn("0 changed files", plan.comment_body)
        self.assertIn("already landed", plan.comment_body)
        self.assertFalse(plan.enable_auto_merge)
        self.assertFalse(plan.disable_auto_merge)

        pr_with_automerge = make_pr(
            changed_files=(),
            files_complete=True,
            behind_by=2,
            auto_merge_enabled=True,
        )
        decision_am = audit.classify_pr(pr_with_automerge, audit.DEFAULT_REQUIRED_CHECKS)
        self.assertTrue(decision_am.is_empty_diff)
        self.assertEqual(decision_am.classification, "waiting")
        self.assertFalse(decision_am.should_enable_auto_merge)
        self.assertTrue(decision_am.should_disable_auto_merge)

        client = RecordingClient()
        results = audit.audit_pull_requests(
            client=client,
            pull_requests=[pr_with_automerge],
            required_checks=audit.DEFAULT_REQUIRED_CHECKS,
            merge_method="MERGE",
            dry_run=False,
        )
        self.assertEqual(results[0]["classification"], "waiting")
        self.assertEqual(results[0]["auto_merge_action"], "disable")
        self.assertFalse(results[0]["enable_auto_merge"])
        self.assertTrue(results[0]["disable_auto_merge"])
        self.assertFalse(results[0]["direct_merge"])
        self.assertIn(("disable_auto_merge", pr_with_automerge.node_id), client.calls)
        self.assertTrue(
            any(call[0] == "create_comment" and "Empty Diff Detected" in call[2] for call in client.calls),
            client.calls,
        )

    def test_empty_diff_pr_with_pending_checks_does_not_enable_eager_auto_merge(self) -> None:
        pr = make_pr(
            changed_files=(),
            files_complete=True,
            merge_state_status="BLOCKED",
            check_contexts=(),
            auto_merge_enabled=False,
        )
        decision = audit.classify_pr(pr, audit.DEFAULT_REQUIRED_CHECKS)
        self.assertTrue(decision.is_empty_diff)
        self.assertEqual(decision.classification, "waiting")
        self.assertFalse(decision.should_enable_auto_merge)
        self.assertFalse(decision.should_direct_merge)

        pr_am = make_pr(
            changed_files=(),
            files_complete=True,
            merge_state_status="BLOCKED",
            check_contexts=(),
            auto_merge_enabled=True,
        )
        decision_am = audit.classify_pr(pr_am, audit.DEFAULT_REQUIRED_CHECKS)
        self.assertTrue(decision_am.is_empty_diff)
        self.assertEqual(decision_am.classification, "waiting")
        self.assertFalse(decision_am.should_enable_auto_merge)
        self.assertTrue(decision_am.should_disable_auto_merge)
        self.assertFalse(decision_am.should_direct_merge)

    def test_unknown_mergeability_waits_without_auto_merge(self) -> None:
        pr = make_pr(mergeable="UNKNOWN", merge_state_status="UNKNOWN")
        decision = audit.classify_pr(pr, audit.DEFAULT_REQUIRED_CHECKS)

        self.assertEqual(decision.classification, "waiting")
        self.assertFalse(decision.should_enable_auto_merge)

    def test_missing_or_corrupt_policy_fails_closed_in_classify_and_audit(self) -> None:
        with tempfile.TemporaryDirectory() as tmpdir:
            missing_policy = Path(tmpdir) / "missing.json"
            corrupt_policy = Path(tmpdir) / "corrupt.json"
            corrupt_policy.write_text("{not-json", encoding="utf-8")

            for label, bad_path in (("missing", missing_policy), ("corrupt", corrupt_policy)):
                with self.subTest(case=label):
                    pr = make_pr()
                    decision = audit.classify_pr(
                        pr,
                        audit.DEFAULT_REQUIRED_CHECKS,
                        policy_path=bad_path,
                    )
                    self.assertEqual(decision.classification, "excluded")
                    self.assertTrue(decision.is_excluded)
                    self.assertFalse(decision.should_enable_auto_merge)
                    self.assertIn(audit.LABEL_AUTO_MERGE_EXCLUDED, decision.desired_labels)
                    self.assertTrue(
                        any("Failed to load sensitive-paths policy" in r for r in decision.exclusion_reasons)
                    )

                    client = RecordingClient()
                    results = audit.audit_pull_requests(
                        client=client,
                        pull_requests=[pr],
                        required_checks=audit.DEFAULT_REQUIRED_CHECKS,
                        merge_method="SQUASH",
                        dry_run=False,
                        policy_path=bad_path,
                    )
                    self.assertEqual(results[0]["classification"], "excluded")
                    self.assertEqual(results[0]["auto_merge_action"], "none")
                    self.assertFalse(results[0]["enable_auto_merge"])
                    self.assertFalse(any(call[0] == "enable_auto_merge" for call in client.calls))
                    self.assertIn(
                        ("add_labels", pr.number, [audit.LABEL_AUTO_MERGE_EXCLUDED]),
                        client.calls,
                    )

    def test_cli_sensitive_paths_arg_and_fail_closed_main(self) -> None:
        parsed = audit.parse_args(["--sensitive-paths", "/tmp/custom-sensitive-paths.json"])
        self.assertEqual(parsed.sensitive_paths, "/tmp/custom-sensitive-paths.json")

        with tempfile.TemporaryDirectory() as tmpdir:
            corrupt = Path(tmpdir) / "broken.json"
            corrupt.write_text("{}", encoding="utf-8")
            for bad_arg in (str(Path(tmpdir) / "does-not-exist.json"), str(corrupt)):
                with self.subTest(sensitive_paths=bad_arg):
                    err_buf = io.StringIO()
                    with redirect_stderr(err_buf):
                        rc = audit.main(["--sensitive-paths", bad_arg])
                    self.assertEqual(rc, 1)
                    self.assertIn("failed to load sensitive-paths policy", err_buf.getvalue())

    def test_active_changes_requested_review_without_threads_blocks_auto_merge(self) -> None:
        pr = make_pr(
            unresolved_thread_count=0,
            review_decision="CHANGES_REQUESTED",
            latest_reviews=(
                audit.PullRequestReview(author_login="coderabbitai", state="CHANGES_REQUESTED"),
            ),
        )
        decision = audit.classify_pr(pr, audit.DEFAULT_REQUIRED_CHECKS)

        self.assertEqual(decision.classification, "waiting")
        self.assertFalse(decision.should_enable_auto_merge)
        self.assertTrue(decision.has_blocking_review)
        self.assertEqual(decision.changes_requested_by, ("@coderabbitai",))
        self.assertTrue(
            any("@coderabbitai" in reason for reason in decision.waiting_reasons)
        )
        comment = audit.render_triage_comment(decision, pr)
        self.assertIn("Changes requested by: @coderabbitai", comment)

    def test_changes_requested_review_blocks_even_when_review_decision_is_empty(self) -> None:
        pr = make_pr(
            unresolved_thread_count=0,
            review_decision="",
            latest_reviews=(
                audit.PullRequestReview(author_login="reviewer1", state="CHANGES_REQUESTED"),
            ),
        )
        decision = audit.classify_pr(pr, audit.DEFAULT_REQUIRED_CHECKS)

        self.assertEqual(decision.classification, "waiting")
        self.assertFalse(decision.should_enable_auto_merge)
        self.assertEqual(decision.changes_requested_by, ("@reviewer1",))

    def test_review_decision_changes_requested_blocks_even_if_latest_reviews_empty(self) -> None:
        pr = make_pr(
            unresolved_thread_count=0,
            review_decision="CHANGES_REQUESTED",
            latest_reviews=(),
        )
        decision = audit.classify_pr(pr, audit.DEFAULT_REQUIRED_CHECKS)

        self.assertEqual(decision.classification, "waiting")
        self.assertFalse(decision.should_enable_auto_merge)
        self.assertTrue(decision.has_blocking_review)
        self.assertTrue(
            any("CHANGES_REQUESTED" in reason for reason in decision.waiting_reasons)
        )

    def test_approved_or_dismissed_review_recovers_to_queue_eligible(self) -> None:
        for state, review_decision in (("APPROVED", "APPROVED"), ("DISMISSED", "")):
            with self.subTest(state=state, review_decision=review_decision):
                pr = make_pr(
                    unresolved_thread_count=0,
                    review_decision=review_decision,
                    latest_reviews=(
                        audit.PullRequestReview(author_login="coderabbitai", state=state),
                    ),
                )
                decision = audit.classify_pr(pr, audit.DEFAULT_REQUIRED_CHECKS)

                self.assertEqual(decision.classification, "queue-eligible")
                self.assertTrue(decision.should_enable_auto_merge)
                self.assertFalse(decision.has_blocking_review)
                self.assertEqual(decision.changes_requested_by, ())

    def test_truncated_reviews_fail_closed_to_waiting(self) -> None:
        pr = make_pr(reviews_complete=False)
        decision = audit.classify_pr(pr, audit.DEFAULT_REQUIRED_CHECKS)

        self.assertEqual(decision.classification, "waiting")
        self.assertFalse(decision.should_enable_auto_merge)
        self.assertTrue(decision.has_blocking_review)
        self.assertTrue(
            any("Review list was truncated" in reason for reason in decision.waiting_reasons)
        )

    def test_truncated_check_contexts_fail_closed_to_waiting(self) -> None:
        pr = make_pr(check_contexts_complete=False)
        decision = audit.classify_pr(pr, audit.DEFAULT_REQUIRED_CHECKS)

        self.assertEqual(decision.classification, "waiting")
        self.assertFalse(decision.should_enable_auto_merge)
        self.assertTrue(
            any("Status check context list was truncated" in reason for reason in decision.waiting_reasons)
        )


class IdempotentActionsTest(unittest.TestCase):
    def test_clean_pr_enables_auto_merge_and_clears_stale_managed_labels_only(self) -> None:
        client = RecordingClient()
        pr = make_pr(
            merge_state_status="BEHIND",
            labels=("enhancement", audit.LABEL_MERGE_CONFLICT, audit.LABEL_STALE_BRANCH),
            behind_by=3,
        )
        results = audit.audit_pull_requests(
            client=client,
            pull_requests=[pr],
            required_checks=audit.DEFAULT_REQUIRED_CHECKS,
            merge_method="MERGE",
            dry_run=False,
        )

        self.assertEqual(len(results), 1)
        self.assertEqual(results[0]["classification"], "queue-eligible")
        self.assertEqual(results[0]["auto_merge_action"], "enable")
        self.assertTrue(results[0]["enable_auto_merge"])
        self.assertEqual(
            client.calls,
            [
                ("remove_label", 101, audit.LABEL_MERGE_CONFLICT),
                ("remove_label", 101, audit.LABEL_STALE_BRANCH),
                ("enable_auto_merge", "PR_kwDO_test_1", "MERGE"),
            ],
        )

    def test_clean_status_pr_clears_stale_managed_labels_and_performs_guarded_direct_merge(self) -> None:
        client = RecordingClient()
        pr = make_pr(
            merge_state_status="CLEAN",
            labels=("enhancement", audit.LABEL_MERGE_CONFLICT, audit.LABEL_STALE_BRANCH),
            behind_by=0,
        )
        results = audit.audit_pull_requests(
            client=client,
            pull_requests=[pr],
            required_checks=audit.DEFAULT_REQUIRED_CHECKS,
            merge_method="MERGE",
            dry_run=False,
        )

        self.assertEqual(len(results), 1)
        self.assertEqual(results[0]["classification"], "queue-eligible")
        self.assertEqual(results[0]["auto_merge_action"], "direct-merge")
        self.assertFalse(results[0]["enable_auto_merge"])
        self.assertTrue(results[0]["direct_merge"])
        self.assertEqual(
            client.calls,
            [
                ("remove_label", 101, audit.LABEL_MERGE_CONFLICT),
                ("remove_label", 101, audit.LABEL_STALE_BRANCH),
                ("merge_pull_request", "PR_kwDO_test_1", "MERGE", pr.head_ref_oid),
                ("delete_branch", pr.head_ref_name),
            ],
        )

    def test_already_auto_merge_enabled_pr_is_noop(self) -> None:
        client = RecordingClient()
        pr = make_pr(auto_merge_enabled=True)
        audit.audit_pull_requests(
            client=client,
            pull_requests=[pr],
            required_checks=audit.DEFAULT_REQUIRED_CHECKS,
            merge_method="MERGE",
            dry_run=False,
        )
        self.assertEqual(client.calls, [])

    def test_single_triage_comment_is_idempotent_and_updated_in_place(self) -> None:
        # First pass: conflicting PR with no comment -> creates 1 comment + adds label
        pr_initial = make_pr(
            mergeable="CONFLICTING",
            merge_state_status="DIRTY",
            conflicting_files=("app/src/main/res/values/strings.xml",),
        )
        client1 = RecordingClient()
        audit.audit_pull_requests(
            client=client1,
            pull_requests=[pr_initial],
            required_checks=audit.DEFAULT_REQUIRED_CHECKS,
            merge_method="MERGE",
            dry_run=False,
        )
        create_calls = [c for c in client1.calls if c[0] == "create_comment"]
        self.assertEqual(len(create_calls), 1)
        created_body = create_calls[0][2]
        self.assertIn(audit.COMMENT_MARKER, created_body)
        self.assertIn("app/src/main/res/values/strings.xml", created_body)

        # Second pass with same state and existing comment/label -> zero API writes
        pr_same = make_pr(
            mergeable="CONFLICTING",
            merge_state_status="DIRTY",
            labels=(audit.LABEL_MERGE_CONFLICT,),
            conflicting_files=("app/src/main/res/values/strings.xml",),
            comments=(
                audit.ExistingComment(
                    database_id=555,
                    body=created_body,
                    author_login="github-actions",
                ),
            ),
        )
        client2 = RecordingClient()
        audit.audit_pull_requests(
            client=client2,
            pull_requests=[pr_same],
            required_checks=audit.DEFAULT_REQUIRED_CHECKS,
            merge_method="MERGE",
            dry_run=False,
        )
        self.assertEqual(client2.calls, [])

        # Third pass after conflict resolved (BEHIND) -> updates existing comment #555 in place, removes label, enables auto-merge
        pr_resolved_behind = make_pr(
            mergeable="MERGEABLE",
            merge_state_status="BEHIND",
            labels=(audit.LABEL_MERGE_CONFLICT,),
            comments=(
                audit.ExistingComment(
                    database_id=555,
                    body=created_body,
                    author_login="github-actions",
                ),
            ),
        )
        client3 = RecordingClient()
        audit.audit_pull_requests(
            client=client3,
            pull_requests=[pr_resolved_behind],
            required_checks=audit.DEFAULT_REQUIRED_CHECKS,
            merge_method="MERGE",
            dry_run=False,
        )
        self.assertEqual(
            [c[0] for c in client3.calls],
            ["remove_label", "update_comment", "enable_auto_merge"],
        )
        self.assertEqual(client3.calls[1][1], 555)
        self.assertIn("queue-eligible", client3.calls[1][2])
        self.assertIn("auto-merge is enabled for Merge Queue", client3.calls[1][2])

        # Fourth pass when PR is already CLEAN -> updates existing comment #555 in place, removes label, performs direct merge
        pr_resolved_clean = make_pr(
            mergeable="MERGEABLE",
            merge_state_status="CLEAN",
            behind_by=0,
            labels=(audit.LABEL_MERGE_CONFLICT,),
            comments=(
                audit.ExistingComment(
                    database_id=555,
                    body=created_body,
                    author_login="github-actions",
                ),
            ),
        )
        client4 = RecordingClient()
        audit.audit_pull_requests(
            client=client4,
            pull_requests=[pr_resolved_clean],
            required_checks=audit.DEFAULT_REQUIRED_CHECKS,
            merge_method="MERGE",
            dry_run=False,
        )
        self.assertEqual(
            [c[0] for c in client4.calls],
            ["remove_label", "update_comment", "merge_pull_request", "delete_branch"],
        )
        self.assertEqual(client4.calls[1][1], 555)
        self.assertIn("queue-eligible", client4.calls[1][2])
        self.assertIn("guarded direct merge", client4.calls[1][2])
        self.assertEqual(
            client4.calls[2],
            ("merge_pull_request", pr_resolved_clean.node_id, "MERGE", pr_resolved_clean.head_ref_oid),
        )

    def test_dry_run_makes_zero_mutating_api_calls(self) -> None:
        client = RecordingClient()
        pr = make_pr(
            mergeable="CONFLICTING",
            merge_state_status="DIRTY",
            behind_by=30,
            conflicting_files=("app/build.gradle.kts",),
        )
        results = audit.audit_pull_requests(
            client=client,
            pull_requests=[pr],
            required_checks=audit.DEFAULT_REQUIRED_CHECKS,
            merge_method="MERGE",
            dry_run=True,
        )
        self.assertEqual(client.calls, [])
        self.assertEqual(results[0]["classification"], "conflicting")
        self.assertTrue(all(a.startswith("[dry-run] ") for a in results[0]["actions"]))

    def test_regressed_auto_merge_pr_disables_auto_merge_for_excluded_conflicting_and_waiting(self) -> None:
        unapproved_checks = tuple(
            {
                "__typename": "CheckRun",
                "name": "sensitive-path-gate / Sensitive Path Gate",
                "status": "COMPLETED",
                "conclusion": "FAILURE",
                "startedAt": "2026-12-14T10:00:00Z",
                "completedAt": "2026-12-14T10:01:00Z",
            }
            if c["name"] == "sensitive-path-gate / Sensitive Path Gate"
            else c
            for c in make_passing_checks()
        )
        scenarios = (
            (
                "excluded",
                {
                    "changed_files": ("core/src/main/kotlin/app/linkpoint/core/net/Circuit.kt",),
                    "check_contexts": unapproved_checks,
                },
                (audit.LABEL_AUTO_MERGE_EXCLUDED,),
            ),
            (
                "conflicting",
                {"mergeable": "CONFLICTING", "merge_state_status": "DIRTY"},
                (audit.LABEL_MERGE_CONFLICT,),
            ),
            (
                "waiting",
                {
                    "review_decision": "CHANGES_REQUESTED",
                    "latest_reviews": (
                        audit.PullRequestReview(author_login="coderabbitai", state="CHANGES_REQUESTED"),
                    ),
                },
                (),
            ),
        )
        for expected_classification, overrides, expected_labels in scenarios:
            with self.subTest(classification=expected_classification):
                client = RecordingClient()
                pr = make_pr(auto_merge_enabled=True, **overrides)
                results = audit.audit_pull_requests(
                    client=client,
                    pull_requests=[pr],
                    required_checks=audit.DEFAULT_REQUIRED_CHECKS,
                    merge_method="MERGE",
                    dry_run=False,
                )
                self.assertEqual(results[0]["classification"], expected_classification)
                self.assertEqual(results[0]["auto_merge_action"], "disable")
                self.assertTrue(results[0]["disable_auto_merge"])
                self.assertFalse(results[0]["enable_auto_merge"])
                self.assertIn(("disable_auto_merge", "PR_kwDO_test_1"), client.calls)
                self.assertIn("disable auto-merge", results[0]["actions"])

                create_calls = [c for c in client.calls if c[0] == "create_comment"]
                self.assertEqual(len(create_calls), 1)
                created_body = create_calls[0][2]

                # Subsequent run with auto_merge_enabled=False and unchanged state performs zero writes
                client_repeat = RecordingClient()
                pr_after = make_pr(
                    auto_merge_enabled=False,
                    labels=expected_labels,
                    comments=(
                        audit.ExistingComment(
                            database_id=777,
                            body=created_body,
                            author_login="github-actions",
                        ),
                    ),
                    **overrides,
                )
                repeat_results = audit.audit_pull_requests(
                    client=client_repeat,
                    pull_requests=[pr_after],
                    required_checks=audit.DEFAULT_REQUIRED_CHECKS,
                    merge_method="MERGE",
                    dry_run=False,
                )
                self.assertEqual(client_repeat.calls, [])
                self.assertEqual(repeat_results[0]["auto_merge_action"], "none")
                self.assertEqual(repeat_results[0]["actions"], [])

    def test_dry_run_logs_disable_auto_merge_without_mutating_calls(self) -> None:
        client = RecordingClient()
        unapproved_checks = tuple(
            {
                "__typename": "CheckRun",
                "name": "sensitive-path-gate / Sensitive Path Gate",
                "status": "COMPLETED",
                "conclusion": "FAILURE",
                "startedAt": "2026-12-14T10:00:00Z",
                "completedAt": "2026-12-14T10:01:00Z",
            }
            if c["name"] == "sensitive-path-gate / Sensitive Path Gate"
            else c
            for c in make_passing_checks()
        )
        pr = make_pr(
            auto_merge_enabled=True,
            changed_files=("tools/ci/audit_open_prs.py",),
            check_contexts=unapproved_checks,
        )
        results = audit.audit_pull_requests(
            client=client,
            pull_requests=[pr],
            required_checks=audit.DEFAULT_REQUIRED_CHECKS,
            merge_method="MERGE",
            dry_run=True,
        )
        self.assertEqual(client.calls, [])
        self.assertEqual(results[0]["classification"], "excluded")
        self.assertEqual(results[0]["auto_merge_action"], "disable")
        self.assertIn("[dry-run] disable auto-merge", results[0]["actions"])

    def test_step_summary_reports_enable_and_disable_auto_merge_actions(self) -> None:
        client = RecordingClient()
        pr_enable = make_pr(number=101, node_id="PR_101", auto_merge_enabled=False)
        pr_disable = make_pr(
            number=102,
            node_id="PR_102",
            auto_merge_enabled=True,
            latest_reviews=(
                audit.PullRequestReview(author_login="coderabbitai", state="CHANGES_REQUESTED"),
            ),
        )
        results = audit.audit_pull_requests(
            client=client,
            pull_requests=[pr_enable, pr_disable],
            required_checks=audit.DEFAULT_REQUIRED_CHECKS,
            merge_method="MERGE",
            dry_run=False,
        )
        summary = audit.format_step_summary(results, dry_run=False)
        self.assertIn("| PR | Classification | Behind `main` | Auto-Merge | Labels | Actions |", summary)
        self.assertIn("| #101 | `queue-eligible` | 2 | `enable` | — | enable auto-merge (MERGE) |", summary)
        self.assertIn("| #102 | `waiting` | 2 | `disable` | — | create triage comment; disable auto-merge |", summary)

    def test_unprocessable_auto_merge_error_records_skip_and_continues_remaining_prs(self) -> None:
        class UnprocessableOnFirstPrClient(RecordingClient):
            def enable_auto_merge(self, pull_request_id: str, merge_method: str) -> None:
                self.calls.append(("enable_auto_merge", pull_request_id, merge_method))
                if pull_request_id == "PR_101":
                    raise audit.GitHubGraphQLError(
                        [
                            {
                                "type": "UNPROCESSABLE",
                                "path": ["enablePullRequestAutoMerge"],
                                "message": "Pull request Pull request is in clean status",
                            }
                        ]
                    )

        client = UnprocessableOnFirstPrClient()
        pending_checks = tuple(
            c for c in make_passing_checks() if c["name"] != "opensim-live / OpenSim Live Gate"
        )
        pr1 = make_pr(
            number=101,
            node_id="PR_101",
            merge_state_status="BLOCKED",
            check_contexts=pending_checks,
        )
        pr2 = make_pr(number=102, node_id="PR_102", merge_state_status="BEHIND")
        stderr_buf = io.StringIO()
        with redirect_stderr(stderr_buf):
            results = audit.audit_pull_requests(
                client=client,
                pull_requests=[pr1, pr2],
                required_checks=audit.DEFAULT_REQUIRED_CHECKS,
                merge_method="MERGE",
                dry_run=False,
            )

        self.assertEqual([r["number"] for r in results], [101, 102])
        self.assertEqual(results[0]["classification"], "waiting")
        self.assertEqual(results[0]["auto_merge_action"], "skip")
        self.assertFalse(results[0]["enable_auto_merge"])
        self.assertFalse(results[0]["direct_merge"])
        self.assertIsNone(results[0]["error"])
        self.assertEqual(
            results[0]["actions"],
            ["skip auto-merge (MERGE): GraphQL UNPROCESSABLE"],
        )
        self.assertEqual(results[1]["classification"], "queue-eligible")
        self.assertEqual(results[1]["auto_merge_action"], "enable")
        self.assertTrue(results[1]["enable_auto_merge"])
        self.assertIsNone(results[1]["error"])
        self.assertEqual(results[1]["actions"], ["enable auto-merge (MERGE)"])
        self.assertEqual(
            client.calls,
            [
                ("enable_auto_merge", "PR_101", "MERGE"),
                ("enable_auto_merge", "PR_102", "MERGE"),
            ],
        )
        self.assertIn("PR #101", stderr_buf.getvalue())
        self.assertIn("UNPROCESSABLE", stderr_buf.getvalue())

        summary = audit.format_step_summary(results, dry_run=False)
        self.assertIn(
            "| #101 | `waiting` | 2 | `skip` | — | skip auto-merge (MERGE): GraphQL UNPROCESSABLE |",
            summary,
        )
        self.assertIn(
            "| #102 | `queue-eligible` | 2 | `enable` | — | enable auto-merge (MERGE) |",
            summary,
        )

    def test_unprocessable_auto_merge_on_queue_eligible_pr_falls_back_to_guarded_direct_merge(self) -> None:
        class UnprocessableFallbackClient(RecordingClient):
            def enable_auto_merge(self, pull_request_id: str, merge_method: str) -> None:
                self.calls.append(("enable_auto_merge", pull_request_id, merge_method))
                if pull_request_id == "PR_101":
                    raise audit.GitHubGraphQLError(
                        [
                            {
                                "type": "UNPROCESSABLE",
                                "path": ["enablePullRequestAutoMerge"],
                                "message": "Pull request is in unstable status",
                            }
                        ]
                    )

        client = UnprocessableFallbackClient()
        pr1 = make_pr(
            number=101,
            node_id="PR_101",
            merge_state_status="BEHIND",
            head_ref_oid="abcdef1234567890abcdef1234567890abcdef12",
        )
        pr2 = make_pr(number=102, node_id="PR_102", merge_state_status="BEHIND")
        stderr_buf = io.StringIO()
        with redirect_stderr(stderr_buf):
            results = audit.audit_pull_requests(
                client=client,
                pull_requests=[pr1, pr2],
                required_checks=audit.DEFAULT_REQUIRED_CHECKS,
                merge_method="MERGE",
                dry_run=False,
            )

        self.assertEqual([r["number"] for r in results], [101, 102])
        self.assertEqual(results[0]["classification"], "queue-eligible")
        self.assertEqual(results[0]["auto_merge_action"], "direct-merge")
        self.assertFalse(results[0]["enable_auto_merge"])
        self.assertTrue(results[0]["direct_merge"])
        self.assertIsNone(results[0]["error"])
        self.assertEqual(
            results[0]["actions"],
            [
                "direct merge (MERGE, head=abcdef123456)",
                f"delete branch {pr1.head_ref_name!r}",
            ],
        )
        self.assertEqual(results[1]["auto_merge_action"], "enable")
        self.assertTrue(results[1]["enable_auto_merge"])
        self.assertEqual(
            client.calls,
            [
                ("enable_auto_merge", "PR_101", "MERGE"),
                ("merge_pull_request", "PR_101", "MERGE", "abcdef1234567890abcdef1234567890abcdef12"),
                ("delete_branch", pr1.head_ref_name),
                ("enable_auto_merge", "PR_102", "MERGE"),
            ],
        )
        self.assertIn("falling back to guarded direct merge", stderr_buf.getvalue())

    def test_unprocessable_auto_merge_fallback_handles_expected_direct_merge_rejections(self) -> None:
        class FallbackRejectedClient(RecordingClient):
            def enable_auto_merge(self, pull_request_id: str, merge_method: str) -> None:
                self.calls.append(("enable_auto_merge", pull_request_id, merge_method))
                if pull_request_id == "PR_101":
                    raise audit.GitHubGraphQLError(
                        [
                            {
                                "type": "UNPROCESSABLE",
                                "path": ["enablePullRequestAutoMerge"],
                                "message": "Pull request is in unstable status",
                            }
                        ]
                    )

            def merge_pull_request(
                self,
                pull_request_id: str,
                merge_method: str,
                expected_head_oid: str,
            ) -> None:
                self.calls.append(
                    ("merge_pull_request", pull_request_id, merge_method, expected_head_oid)
                )
                raise audit.GitHubGraphQLError(
                    [{"type": "UNPROCESSABLE", "message": "Head branch was modified. Review and try the merge again."}]
                )

        client = FallbackRejectedClient()
        pr1 = make_pr(number=101, node_id="PR_101", merge_state_status="BEHIND")
        pr2 = make_pr(number=102, node_id="PR_102", merge_state_status="BEHIND")
        stderr_buf = io.StringIO()
        with redirect_stderr(stderr_buf):
            results = audit.audit_pull_requests(
                client=client,
                pull_requests=[pr1, pr2],
                required_checks=audit.DEFAULT_REQUIRED_CHECKS,
                merge_method="MERGE",
                dry_run=False,
            )

        self.assertEqual(results[0]["auto_merge_action"], "skip-merge")
        self.assertFalse(results[0]["enable_auto_merge"])
        self.assertFalse(results[0]["direct_merge"])
        self.assertIsNone(results[0]["error"])
        self.assertEqual(
            results[0]["actions"],
            ["skip direct merge (MERGE): head SHA mismatch"],
        )
        self.assertEqual(results[1]["auto_merge_action"], "enable")
        self.assertTrue(results[1]["enable_auto_merge"])

    def test_unprocessable_auto_merge_on_queue_eligible_pr_without_head_oid_skips_cleanly(self) -> None:
        class UnprocessableClient(RecordingClient):
            def enable_auto_merge(self, pull_request_id: str, merge_method: str) -> None:
                self.calls.append(("enable_auto_merge", pull_request_id, merge_method))
                raise audit.GitHubGraphQLError(
                    [{"type": "UNPROCESSABLE", "message": "Pull request is in unstable status"}]
                )

        client = UnprocessableClient()
        pr = make_pr(number=101, node_id="PR_101", merge_state_status="BEHIND", head_ref_oid="")
        stderr_buf = io.StringIO()
        with redirect_stderr(stderr_buf):
            results = audit.audit_pull_requests(
                client=client,
                pull_requests=[pr],
                required_checks=audit.DEFAULT_REQUIRED_CHECKS,
                merge_method="MERGE",
                dry_run=False,
            )

        self.assertEqual(results[0]["auto_merge_action"], "skip")
        self.assertFalse(results[0]["direct_merge"])
        self.assertEqual(client.calls, [("enable_auto_merge", "PR_101", "MERGE")])

    def test_non_unprocessable_graphql_error_during_auto_merge_raises(self) -> None:
        class ForbiddenClient(RecordingClient):
            def enable_auto_merge(self, pull_request_id: str, merge_method: str) -> None:
                raise audit.GitHubGraphQLError(
                    [{"type": "FORBIDDEN", "message": "Resource not accessible by integration"}]
                )

        pr = make_pr(number=101, node_id="PR_101", merge_state_status="BEHIND")
        decision = audit.classify_pr(pr, audit.DEFAULT_REQUIRED_CHECKS)
        plan = audit.plan_actions(pr, decision)
        with self.assertRaises(audit.GitHubGraphQLError) as ctx:
            audit.apply_actions(
                client=ForbiddenClient(),
                pr=pr,
                plan=plan,
                merge_method="MERGE",
                dry_run=False,
            )
        self.assertTrue(ctx.exception.has_error_type("FORBIDDEN"))
        self.assertFalse(ctx.exception.has_error_type("UNPROCESSABLE"))

        stderr_buf = io.StringIO()
        with redirect_stderr(stderr_buf):
            results = audit.audit_pull_requests(
                client=ForbiddenClient(),
                pull_requests=[pr],
                required_checks=audit.DEFAULT_REQUIRED_CHECKS,
                merge_method="MERGE",
                dry_run=False,
            )
        self.assertEqual(len(results), 1)
        self.assertIn("FORBIDDEN", results[0]["error"])
        self.assertNotEqual(results[0]["auto_merge_action"], "skip")

    def test_bot_author_normalization_accepts_graphql_rest_and_custom_logins(self) -> None:
        for login in ("github-actions", "github-actions[bot]", "GitHub-Actions", "GITHUB-ACTIONS[BOT]"):
            with self.subTest(allowed_default=login):
                self.assertTrue(audit.is_allowed_bot_author(login))

        for login in ("", "   ", "external-user", "github-actions-fake", "bot[bot]"):
            with self.subTest(rejected_default=login):
                self.assertFalse(audit.is_allowed_bot_author(login))

        self.assertTrue(audit.is_allowed_bot_author("custom-audit", ("custom-audit[bot]",)))
        self.assertTrue(audit.is_allowed_bot_author("custom-audit[bot]", ("custom-audit",)))
        self.assertFalse(audit.is_allowed_bot_author("github-actions", ("custom-audit",)))
        self.assertFalse(audit.is_allowed_bot_author("github-actions", ()))

    def test_external_comment_with_marker_is_ignored_in_favor_of_bot_comment(self) -> None:
        pr_with_spoofed_comment = make_pr(
            number=101,
            node_id="PR_101",
            comments=(
                audit.ExistingComment(
                    database_id=9001,
                    body=f"{audit.COMMENT_MARKER}\nOld bot triage comment",
                    author_login="github-actions",
                ),
                audit.ExistingComment(
                    database_id=9002,
                    body=f"{audit.COMMENT_MARKER}\nbenign marker",
                    author_login="external-user",
                ),
            ),
        )
        pr_second = make_pr(number=102, node_id="PR_102")

        class GuardedCommentClient(RecordingClient):
            def update_comment(self, comment_id: int, body: str) -> None:
                if comment_id == 9002:
                    raise RuntimeError(
                        "GitHub API PATCH /repos/Kaleaon/Linkpoint-Android/issues/comments/9002 "
                        "failed (403): Resource not accessible by integration"
                    )
                super().update_comment(comment_id, body)

        client = GuardedCommentClient()
        results = audit.audit_pull_requests(
            client=client,
            pull_requests=[pr_with_spoofed_comment, pr_second],
            required_checks=audit.DEFAULT_REQUIRED_CHECKS,
            merge_method="MERGE",
            dry_run=False,
        )

        self.assertEqual(len(results), 2)
        self.assertIsNone(results[0]["error"])
        self.assertIsNone(results[1]["error"])
        update_calls = [c for c in client.calls if c[0] == "update_comment"]
        self.assertEqual(len(update_calls), 1)
        self.assertEqual(update_calls[0][1], 9001)
        self.assertIn(("enable_auto_merge", "PR_102", "MERGE"), client.calls)

    def test_external_only_or_empty_author_marker_comment_is_never_updated(self) -> None:
        external_comments = (
            audit.ExistingComment(
                database_id=9002,
                body=f"{audit.COMMENT_MARKER}\nspoofed by external user",
                author_login="external-user",
            ),
            audit.ExistingComment(
                database_id=9003,
                body=f"{audit.COMMENT_MARKER}\nmissing author",
                author_login="",
            ),
        )

        # When triage comment is needed (conflicting PR), create a new bot comment instead of updating #9002/#9003.
        pr_conflicting = make_pr(
            mergeable="CONFLICTING",
            merge_state_status="DIRTY",
            comments=external_comments,
        )
        decision_conflicting = audit.classify_pr(pr_conflicting, audit.DEFAULT_REQUIRED_CHECKS)
        plan_conflicting = audit.plan_actions(pr_conflicting, decision_conflicting)
        self.assertEqual(plan_conflicting.comment_action, "create")
        self.assertIsNone(plan_conflicting.comment_id)
        self.assertIsNotNone(plan_conflicting.comment_body)

        # When no triage comment is needed (clean PR), do not update external comment.
        pr_clean = make_pr(comments=external_comments)
        decision_clean = audit.classify_pr(pr_clean, audit.DEFAULT_REQUIRED_CHECKS)
        plan_clean = audit.plan_actions(pr_clean, decision_clean)
        self.assertEqual(plan_clean.comment_action, "none")
        self.assertIsNone(plan_clean.comment_id)

    def test_apply_actions_handles_http_403_and_404_on_comment_update_cleanly(self) -> None:
        for code in (403, 404):
            with self.subTest(status_code=code):
                pr = make_pr(
                    comments=(
                        audit.ExistingComment(
                            database_id=9001,
                            body=f"{audit.COMMENT_MARKER}\nOld bot triage comment",
                            author_login="github-actions[bot]",
                        ),
                    ),
                )
                decision = audit.classify_pr(pr, audit.DEFAULT_REQUIRED_CHECKS)
                plan = audit.plan_actions(pr, decision)
                self.assertEqual(plan.comment_action, "update")
                self.assertEqual(plan.comment_id, 9001)

                class FailingCommentClient(RecordingClient):
                    def update_comment(self, comment_id: int, body: str) -> None:
                        raise RuntimeError(
                            f"GitHub API PATCH https://api.github.com/repos/Kaleaon/Linkpoint-Android/"
                            f"issues/comments/{comment_id} failed ({code}): Forbidden or missing"
                        )

                client = FailingCommentClient()
                err_buf = io.StringIO()
                with redirect_stderr(err_buf):
                    executed = audit.apply_actions(
                        client=client,
                        pr=pr,
                        plan=plan,
                        merge_method="MERGE",
                        dry_run=False,
                    )

                self.assertIn(f"HTTP {code}", err_buf.getvalue())
                self.assertTrue(
                    any(f"failed to update triage comment #9001 (HTTP {code})" in item for item in executed)
                )
                # Subsequent actions on the same PR still run.
                self.assertIn(("enable_auto_merge", pr.node_id, "MERGE"), client.calls)
                self.assertIn("enable auto-merge (MERGE)", executed)

    def test_audit_pull_requests_isolates_per_pr_mutation_errors(self) -> None:
        pr_failing = make_pr(
            number=101,
            node_id="PR_101",
            mergeable="CONFLICTING",
            merge_state_status="DIRTY",
        )
        pr_ok_1 = make_pr(number=102, node_id="PR_102")
        pr_ok_2 = make_pr(number=103, node_id="PR_103")

        class PartialFailureClient(RecordingClient):
            def add_labels(self, pr_number: int, labels: tuple[str, ...]) -> None:
                if pr_number == 101:
                    raise RuntimeError(
                        "GitHub API POST /issues/101/labels failed (403): Resource not accessible\n"
                        "detail | pipe"
                    )
                super().add_labels(pr_number, labels)

        client = PartialFailureClient()
        err_buf = io.StringIO()
        with redirect_stderr(err_buf):
            results = audit.audit_pull_requests(
                client=client,
                pull_requests=[pr_failing, pr_ok_1, pr_ok_2],
                required_checks=audit.DEFAULT_REQUIRED_CHECKS,
                merge_method="MERGE",
                dry_run=False,
            )

        self.assertEqual(len(results), 3)
        self.assertIn("failed (403)", results[0]["error"])
        self.assertTrue(results[0]["actions"][0].startswith("error: "))
        self.assertIsNone(results[1]["error"])
        self.assertIsNone(results[2]["error"])
        self.assertIn("PR #101", err_buf.getvalue())
        self.assertIn(("enable_auto_merge", "PR_102", "MERGE"), client.calls)
        self.assertIn(("enable_auto_merge", "PR_103", "MERGE"), client.calls)

        summary = audit.format_step_summary(results, dry_run=False)
        self.assertIn("Encountered errors on **1** pull request(s)", summary)
        self.assertIn("detail \\| pipe", summary)
        self.assertIn("| #102 | `queue-eligible` | 2 | `enable` | — | enable auto-merge (MERGE) |", summary)
        self.assertIn("| #103 | `queue-eligible` | 2 | `enable` | — | enable auto-merge (MERGE) |", summary)

    def test_direct_merge_handles_expected_rejections_gracefully_and_continues_remaining_prs(self) -> None:
        rejection_cases = (
            (
                "head_sha_mismatch",
                audit.GitHubGraphQLError(
                    [{"type": "UNPROCESSABLE", "message": "Head branch was modified. Review and try the merge again."}]
                ),
                "head SHA mismatch",
            ),
            (
                "branch_protection",
                audit.GitHubGraphQLError(
                    [{"type": "FORBIDDEN", "message": "Branch protection rule prevents merging without required status check"}]
                ),
                "branch protection rejection",
            ),
            (
                "already_merged",
                audit.GitHubGraphQLError(
                    [{"type": "UNPROCESSABLE", "message": "Pull request was already merged"}]
                ),
                "already merged",
            ),
        )
        for label, exc_to_raise, expected_reason in rejection_cases:
            with self.subTest(case=label):
                class RejectFirstMergeClient(RecordingClient):
                    def merge_pull_request(
                        self,
                        pull_request_id: str,
                        merge_method: str,
                        expected_head_oid: str,
                    ) -> None:
                        self.calls.append(
                            ("merge_pull_request", pull_request_id, merge_method, expected_head_oid)
                        )
                        if pull_request_id == "PR_101":
                            raise exc_to_raise

                client = RejectFirstMergeClient()
                pr1 = make_pr(number=101, node_id="PR_101", merge_state_status="CLEAN", behind_by=0)
                pr2 = make_pr(number=102, node_id="PR_102", merge_state_status="CLEAN", behind_by=0)
                stderr_buf = io.StringIO()
                with redirect_stderr(stderr_buf):
                    results = audit.audit_pull_requests(
                        client=client,
                        pull_requests=[pr1, pr2],
                        required_checks=audit.DEFAULT_REQUIRED_CHECKS,
                        merge_method="MERGE",
                        dry_run=False,
                    )

                self.assertEqual([r["number"] for r in results], [101, 102])
                self.assertEqual(results[0]["auto_merge_action"], "skip-merge")
                self.assertFalse(results[0]["direct_merge"])
                self.assertIsNone(results[0]["error"])
                self.assertEqual(
                    results[0]["actions"],
                    [f"skip direct merge (MERGE): {expected_reason}"],
                )
                self.assertEqual(results[1]["auto_merge_action"], "direct-merge")
                self.assertTrue(results[1]["direct_merge"])
                self.assertIsNone(results[1]["error"])
                self.assertEqual(
                    client.calls,
                    [
                        ("merge_pull_request", "PR_101", "MERGE", pr1.head_ref_oid),
                        ("merge_pull_request", "PR_102", "MERGE", pr2.head_ref_oid),
                        ("delete_branch", pr2.head_ref_name),
                    ],
                )
                self.assertIn("PR #101", stderr_buf.getvalue())
                self.assertIn(expected_reason, stderr_buf.getvalue())

                summary = audit.format_step_summary(results, dry_run=False)
                self.assertIn(f"| #101 | `queue-eligible` | 0 | `skip-merge` | — | skip direct merge (MERGE): {expected_reason} |", summary)
                self.assertIn(f"| #102 | `queue-eligible` | 0 | `direct-merge` | — | direct merge (MERGE, head={pr2.head_ref_oid[:12]}); delete branch {pr2.head_ref_name!r} |", summary)

    def test_unexpected_graphql_error_during_direct_merge_raises(self) -> None:
        class ForbiddenMergeClient(RecordingClient):
            def merge_pull_request(
                self,
                pull_request_id: str,
                merge_method: str,
                expected_head_oid: str,
            ) -> None:
                raise audit.GitHubGraphQLError(
                    [{"type": "FORBIDDEN", "message": "Resource not accessible by integration"}]
                )

        pr = make_pr(number=101, node_id="PR_101", merge_state_status="CLEAN", behind_by=0)
        decision = audit.classify_pr(pr, audit.DEFAULT_REQUIRED_CHECKS)
        plan = audit.plan_actions(pr, decision)
        with self.assertRaises(audit.GitHubGraphQLError):
            audit.apply_actions(
                client=ForbiddenMergeClient(),
                pr=pr,
                plan=plan,
                merge_method="MERGE",
                dry_run=False,
            )

        stderr_buf = io.StringIO()
        with redirect_stderr(stderr_buf):
            results = audit.audit_pull_requests(
                client=ForbiddenMergeClient(),
                pull_requests=[pr],
                required_checks=audit.DEFAULT_REQUIRED_CHECKS,
                merge_method="MERGE",
                dry_run=False,
            )
        self.assertEqual(len(results), 1)
        self.assertIn("FORBIDDEN", results[0]["error"])
        self.assertFalse(results[0]["direct_merge"])
        self.assertNotEqual(results[0]["auto_merge_action"], "skip-merge")

    def test_dry_run_makes_zero_mutating_calls_for_direct_merge_and_eager_auto_merge(self) -> None:
        client = RecordingClient()
        pr_clean = make_pr(
            number=101,
            node_id="PR_101",
            merge_state_status="CLEAN",
            behind_by=0,
        )
        pending_checks = tuple(
            c for c in make_passing_checks() if c["name"] != "opensim-live / OpenSim Live Gate"
        )
        pr_pending = make_pr(
            number=102,
            node_id="PR_102",
            merge_state_status="BLOCKED",
            check_contexts=pending_checks,
            behind_by=1,
        )
        results = audit.audit_pull_requests(
            client=client,
            pull_requests=[pr_clean, pr_pending],
            required_checks=audit.DEFAULT_REQUIRED_CHECKS,
            merge_method="MERGE",
            dry_run=True,
        )
        self.assertEqual(client.calls, [])
        self.assertEqual(results[0]["auto_merge_action"], "direct-merge")
        self.assertTrue(results[0]["direct_merge"])
        self.assertEqual(
            results[0]["actions"],
            [
                f"[dry-run] direct merge (MERGE, head={pr_clean.head_ref_oid[:12]})",
                f"[dry-run] delete branch {pr_clean.head_ref_name!r}",
            ],
        )
        self.assertEqual(results[1]["classification"], "waiting")
        self.assertEqual(results[1]["auto_merge_action"], "enable")
        self.assertTrue(results[1]["enable_auto_merge"])
        self.assertEqual(
            results[1]["actions"],
            ["[dry-run] enable auto-merge (MERGE)"],
        )

        summary = audit.format_step_summary(results, dry_run=True)
        self.assertIn("## PR Conflict & Merge Queue Audit (Dry-Run)", summary)
        self.assertIn(f"| #101 | `queue-eligible` | 0 | `direct-merge` | — | [dry-run] direct merge (MERGE, head={pr_clean.head_ref_oid[:12]}); [dry-run] delete branch {pr_clean.head_ref_name!r} |", summary)
        self.assertIn("| #102 | `waiting` | 1 | `enable` | — | [dry-run] enable auto-merge (MERGE) |", summary)

    def test_comment_churn_suppressed_when_only_behind_by_changes(self) -> None:
        pr_initial = make_pr(
            mergeable="CONFLICTING",
            merge_state_status="DIRTY",
            behind_by=5,
            labels=(audit.LABEL_MERGE_CONFLICT,),
            conflicting_files=("app/src/main/res/values/strings.xml",),
        )
        initial_decision = audit.classify_pr(pr_initial, audit.DEFAULT_REQUIRED_CHECKS)
        initial_body = audit.render_triage_comment(initial_decision, pr_initial)

        # Only behind_by changes (5 -> 12, still non-stale, same classification & reasons) -> zero update_comment calls
        pr_drifted = make_pr(
            mergeable="CONFLICTING",
            merge_state_status="DIRTY",
            behind_by=12,
            labels=(audit.LABEL_MERGE_CONFLICT,),
            conflicting_files=("app/src/main/res/values/strings.xml",),
            comments=(
                audit.ExistingComment(
                    database_id=555,
                    body=initial_body,
                    author_login="github-actions",
                ),
            ),
        )
        client_no_churn = RecordingClient()
        audit.audit_pull_requests(
            client=client_no_churn,
            pull_requests=[pr_drifted],
            required_checks=audit.DEFAULT_REQUIRED_CHECKS,
            merge_method="MERGE",
            dry_run=False,
        )
        self.assertEqual(client_no_churn.calls, [])

        # Crossing stale threshold (12 -> 25, is_stale flips False -> True) -> MUST update comment and add stale label
        pr_now_stale = make_pr(
            mergeable="CONFLICTING",
            merge_state_status="DIRTY",
            behind_by=25,
            labels=(audit.LABEL_MERGE_CONFLICT,),
            conflicting_files=("app/src/main/res/values/strings.xml",),
            comments=(
                audit.ExistingComment(
                    database_id=555,
                    body=initial_body,
                    author_login="github-actions",
                ),
            ),
        )
        client_stale_transition = RecordingClient()
        audit.audit_pull_requests(
            client=client_stale_transition,
            pull_requests=[pr_now_stale],
            required_checks=audit.DEFAULT_REQUIRED_CHECKS,
            merge_method="MERGE",
            dry_run=False,
        )
        update_calls = [c for c in client_stale_transition.calls if c[0] == "update_comment"]
        self.assertEqual(len(update_calls), 1)
        stale_body = update_calls[0][2]
        self.assertIn("(stale)", stale_body)

        # Further drift while already stale (25 -> 40, is_stale stays True) -> zero update_comment calls
        pr_still_stale = make_pr(
            mergeable="CONFLICTING",
            merge_state_status="DIRTY",
            behind_by=40,
            labels=(audit.LABEL_MERGE_CONFLICT, audit.LABEL_STALE_BRANCH),
            conflicting_files=("app/src/main/res/values/strings.xml",),
            comments=(
                audit.ExistingComment(
                    database_id=555,
                    body=stale_body,
                    author_login="github-actions",
                ),
            ),
        )
        client_still_stale = RecordingClient()
        audit.audit_pull_requests(
            client=client_still_stale,
            pull_requests=[pr_still_stale],
            required_checks=audit.DEFAULT_REQUIRED_CHECKS,
            merge_method="MERGE",
            dry_run=False,
        )
        self.assertEqual(client_still_stale.calls, [])

        # Changing conflicting_files reason list -> MUST update comment
        pr_new_conflict = make_pr(
            mergeable="CONFLICTING",
            merge_state_status="DIRTY",
            behind_by=41,
            labels=(audit.LABEL_MERGE_CONFLICT, audit.LABEL_STALE_BRANCH),
            conflicting_files=("app/src/main/res/values/strings.xml", "README.md"),
            comments=(
                audit.ExistingComment(
                    database_id=555,
                    body=stale_body,
                    author_login="github-actions",
                ),
            ),
        )
        client_reason_change = RecordingClient()
        audit.audit_pull_requests(
            client=client_reason_change,
            pull_requests=[pr_new_conflict],
            required_checks=audit.DEFAULT_REQUIRED_CHECKS,
            merge_method="MERGE",
            dry_run=False,
        )
        self.assertEqual([c[0] for c in client_reason_change.calls], ["update_comment"])
        self.assertIn("`README.md`", client_reason_change.calls[0][2])


class GraphQLPaginationAndRevocationClientTest(unittest.TestCase):
    def _make_open_pr_node(
        self,
        *,
        contexts_page1: list[dict[str, Any]],
        contexts_has_next: bool = False,
        contexts_cursor: str | None = None,
        reviews_page1: list[dict[str, Any]] | None = None,
        reviews_has_next: bool = False,
        reviews_cursor: str | None = None,
        review_decision: str | None = None,
    ) -> dict[str, Any]:
        return {
            "id": "PR_node_200",
            "number": 200,
            "title": "Large PR with many checks",
            "url": "https://github.com/Kaleaon/Linkpoint-Android/pull/200",
            "isDraft": False,
            "isCrossRepository": False,
            "mergeable": "MERGEABLE",
            "mergeStateStatus": "BEHIND",
            "reviewDecision": review_decision,
            "baseRefName": "main",
            "baseRefOid": "1111111111111111111111111111111111111111",
            "headRefName": "feature/large",
            "headRefOid": "2222222222222222222222222222222222222222",
            "autoMergeRequest": None,
            "mergeQueueEntry": None,
            "labels": {"nodes": []},
            "files": {
                "pageInfo": {"hasNextPage": False, "endCursor": None},
                "nodes": [{"path": "app/src/main/kotlin/app/linkpoint/viewer/ui/HudScreen.kt"}],
            },
            "reviewThreads": {
                "pageInfo": {"hasNextPage": False, "endCursor": None},
                "nodes": [],
            },
            "latestReviews": {
                "pageInfo": {"hasNextPage": reviews_has_next, "endCursor": reviews_cursor},
                "nodes": reviews_page1 or [],
            },
            "comments": {
                "pageInfo": {"hasNextPage": False, "endCursor": None},
                "nodes": [],
            },
            "commits": {
                "nodes": [
                    {
                        "commit": {
                            "oid": "2222222222222222222222222222222222222222",
                            "statusCheckRollup": {
                                "contexts": {
                                    "pageInfo": {
                                        "hasNextPage": contexts_has_next,
                                        "endCursor": contexts_cursor,
                                    },
                                    "nodes": contexts_page1,
                                }
                            },
                        }
                    }
                ]
            },
        }

    def test_fetch_open_pull_requests_paginates_check_contexts_across_pages(self) -> None:
        page1_contexts = [
            {
                "__typename": "CheckRun",
                "name": f"extra-check-{idx}",
                "status": "COMPLETED",
                "conclusion": "SUCCESS",
                "startedAt": "2026-12-14T10:00:00Z",
                "completedAt": "2026-12-14T10:05:00Z",
            }
            for idx in range(100)
        ]
        page2_contexts = list(make_passing_checks())
        pr_node = self._make_open_pr_node(
            contexts_page1=page1_contexts,
            contexts_has_next=True,
            contexts_cursor="ctx_cursor_1",
        )

        class FakePaginatingClient(audit.GitHubClient):
            def graphql(self, query: str, variables: dict[str, Any]) -> dict[str, Any]:
                if query == audit.OPEN_PRS_GRAPHQL_QUERY:
                    return {
                        "repository": {
                            "pullRequests": {
                                "pageInfo": {"hasNextPage": False, "endCursor": None},
                                "nodes": [pr_node],
                            }
                        }
                    }
                if query == audit.PR_CHECK_CONTEXTS_PAGE_QUERY:
                    assert variables == {"id": "PR_node_200", "cursor": "ctx_cursor_1"}
                    return {
                        "node": {
                            "commits": {
                                "nodes": [
                                    {
                                        "commit": {
                                            "oid": "2222222222222222222222222222222222222222",
                                            "statusCheckRollup": {
                                                "contexts": {
                                                    "pageInfo": {
                                                        "hasNextPage": False,
                                                        "endCursor": None,
                                                    },
                                                    "nodes": page2_contexts,
                                                }
                                            },
                                        }
                                    }
                                ]
                            }
                        }
                    }
                raise AssertionError(f"Unexpected query: {query}")

            def fetch_compare_behind_by(self, base_ref: str, head_sha: str) -> int | None:
                return 0

        client = FakePaginatingClient(repo="Kaleaon/Linkpoint-Android", token="test-token")
        snapshots = client.fetch_open_pull_requests(base_branch="main")
        self.assertEqual(len(snapshots), 1)
        snap = snapshots[0]
        self.assertTrue(snap.check_contexts_complete)
        self.assertEqual(len(snap.check_contexts), 103)

        decision = audit.classify_pr(snap, audit.DEFAULT_REQUIRED_CHECKS)
        self.assertEqual(decision.classification, "queue-eligible")
        self.assertTrue(decision.should_enable_auto_merge)

    def test_fetch_open_pull_requests_fails_closed_when_check_contexts_hit_page_cap(self) -> None:
        pr_node = self._make_open_pr_node(
            contexts_page1=list(make_passing_checks()),
            contexts_has_next=True,
            contexts_cursor="ctx_cursor_0",
        )

        class TruncatedContextsClient(audit.GitHubClient):
            def __init__(self) -> None:
                super().__init__(repo="Kaleaon/Linkpoint-Android", token="test-token")
                self.page_calls = 0

            def graphql(self, query: str, variables: dict[str, Any]) -> dict[str, Any]:
                if query == audit.OPEN_PRS_GRAPHQL_QUERY:
                    return {
                        "repository": {
                            "pullRequests": {
                                "pageInfo": {"hasNextPage": False, "endCursor": None},
                                "nodes": [pr_node],
                            }
                        }
                    }
                if query == audit.PR_CHECK_CONTEXTS_PAGE_QUERY:
                    self.page_calls += 1
                    return {
                        "node": {
                            "commits": {
                                "nodes": [
                                    {
                                        "commit": {
                                            "oid": "2222222222222222222222222222222222222222",
                                            "statusCheckRollup": {
                                                "contexts": {
                                                    "pageInfo": {
                                                        "hasNextPage": True,
                                                        "endCursor": f"ctx_cursor_{self.page_calls}",
                                                    },
                                                    "nodes": [],
                                                }
                                            },
                                        }
                                    }
                                ]
                            }
                        }
                    }
                raise AssertionError(f"Unexpected query: {query}")

            def fetch_compare_behind_by(self, base_ref: str, head_sha: str) -> int | None:
                return 0

        client = TruncatedContextsClient()
        snapshots = client.fetch_open_pull_requests(base_branch="main")
        self.assertEqual(client.page_calls, audit.MAX_PAGINATION_PAGES)
        snap = snapshots[0]
        self.assertFalse(snap.check_contexts_complete)

        decision = audit.classify_pr(snap, audit.DEFAULT_REQUIRED_CHECKS)
        self.assertEqual(decision.classification, "waiting")
        self.assertFalse(decision.should_enable_auto_merge)

    def test_fetch_open_pull_requests_fails_closed_on_stale_or_missing_commit_oid(self) -> None:
        scenarios = (
            ("mismatched_commit_oid", "2222222222222222222222222222222222222222", "9999999999999999999999999999999999999999"),
            ("missing_commit_oid", "2222222222222222222222222222222222222222", ""),
            ("missing_head_ref_oid", "", "2222222222222222222222222222222222222222"),
        )
        for label, head_oid, commit_oid in scenarios:
            with self.subTest(case=label):
                pr_node = self._make_open_pr_node(contexts_page1=list(make_passing_checks()))
                pr_node["headRefOid"] = head_oid
                pr_node["files"]["nodes"] = [
                    {"path": "core/src/main/kotlin/app/linkpoint/core/net/UdpCircuit.kt"}
                ]
                pr_node["commits"]["nodes"][0]["commit"]["oid"] = commit_oid

                class StaleOidClient(audit.GitHubClient):
                    def graphql(self, query: str, variables: dict[str, Any]) -> dict[str, Any]:
                        if query == audit.OPEN_PRS_GRAPHQL_QUERY:
                            return {
                                "repository": {
                                    "pullRequests": {
                                        "pageInfo": {"hasNextPage": False, "endCursor": None},
                                        "nodes": [pr_node],
                                    }
                                }
                            }
                        raise AssertionError(f"Unexpected query: {query}")

                    def fetch_compare_behind_by(self, base_ref: str, head_sha: str) -> int | None:
                        return 0

                client = StaleOidClient(repo="Kaleaon/Linkpoint-Android", token="test-token")
                snapshots = client.fetch_open_pull_requests(base_branch="main")
                self.assertEqual(len(snapshots), 1)
                snap = snapshots[0]
                self.assertFalse(snap.check_contexts_complete)
                self.assertEqual(snap.check_contexts, ())

                decision = audit.classify_pr(snap, audit.DEFAULT_REQUIRED_CHECKS)
                self.assertEqual(decision.classification, "excluded")
                self.assertTrue(decision.is_excluded)
                self.assertIn(audit.LABEL_AUTO_MERGE_EXCLUDED, decision.desired_labels)
                self.assertFalse(decision.should_enable_auto_merge)
                self.assertFalse(decision.should_direct_merge)

    def test_fetch_open_pull_requests_paginates_latest_reviews_and_detects_blocker(self) -> None:
        pr_node = self._make_open_pr_node(
            contexts_page1=list(make_passing_checks()),
            reviews_page1=[{"state": "COMMENTED", "author": {"login": "alice"}}],
            reviews_has_next=True,
            reviews_cursor="rev_cursor_1",
        )

        class PaginatedReviewsClient(audit.GitHubClient):
            def graphql(self, query: str, variables: dict[str, Any]) -> dict[str, Any]:
                if query == audit.OPEN_PRS_GRAPHQL_QUERY:
                    return {
                        "repository": {
                            "pullRequests": {
                                "pageInfo": {"hasNextPage": False, "endCursor": None},
                                "nodes": [pr_node],
                            }
                        }
                    }
                if query == audit.PR_LATEST_REVIEWS_PAGE_QUERY:
                    assert variables == {"id": "PR_node_200", "cursor": "rev_cursor_1"}
                    return {
                        "node": {
                            "latestReviews": {
                                "pageInfo": {"hasNextPage": False, "endCursor": None},
                                "nodes": [
                                    {"state": "CHANGES_REQUESTED", "author": {"login": "coderabbitai"}}
                                ],
                            }
                        }
                    }
                raise AssertionError(f"Unexpected query: {query}")

            def fetch_compare_behind_by(self, base_ref: str, head_sha: str) -> int | None:
                return 0

        client = PaginatedReviewsClient(repo="Kaleaon/Linkpoint-Android", token="test-token")
        snapshots = client.fetch_open_pull_requests(base_branch="main")
        snap = snapshots[0]
        self.assertTrue(snap.reviews_complete)
        self.assertEqual(
            snap.latest_reviews,
            (
                audit.PullRequestReview(author_login="alice", state="COMMENTED"),
                audit.PullRequestReview(author_login="coderabbitai", state="CHANGES_REQUESTED"),
            ),
        )
        decision = audit.classify_pr(snap, audit.DEFAULT_REQUIRED_CHECKS)
        self.assertEqual(decision.classification, "waiting")
        self.assertEqual(decision.changes_requested_by, ("@coderabbitai",))
        self.assertFalse(decision.should_enable_auto_merge)

    def test_disable_auto_merge_handles_ignorable_errors_and_raises_unexpected_errors(self) -> None:
        class ErrorClient(audit.GitHubClient):
            def __init__(self, error_msg: str) -> None:
                super().__init__(repo="Kaleaon/Linkpoint-Android", token="test-token")
                self.error_msg = error_msg

            def graphql(self, query: str, variables: dict[str, Any]) -> dict[str, Any]:
                assert query == audit.DISABLE_AUTO_MERGE_MUTATION
                assert variables == {"pullRequestId": "PR_123"}
                raise RuntimeError(self.error_msg)

        for ignorable in (
            "GitHub GraphQL error: [{'message': 'Pull request auto merge is not enabled for this pull request'}]",
            "GitHub GraphQL error: [{'message': 'Pull request is already merged'}]",
            "GitHub GraphQL error: [{'message': 'Pull request is closed'}]",
        ):
            with self.subTest(ignorable=ignorable):
                ErrorClient(ignorable).disable_auto_merge("PR_123")

        with self.assertRaises(RuntimeError):
            ErrorClient("GitHub API POST failed (403): Resource not accessible").disable_auto_merge("PR_123")

    def test_graphql_raises_github_graphql_error_preserving_error_types(self) -> None:
        class StubRequestClient(audit.GitHubClient):
            def _request_json(
                self,
                method: str,
                url: str,
                payload: dict[str, Any] | None = None,
            ) -> Any:
                return {
                    "data": {"enablePullRequestAutoMerge": None},
                    "errors": [
                        {
                            "type": "UNPROCESSABLE",
                            "path": ["enablePullRequestAutoMerge"],
                            "message": "Pull request Pull request is in clean status",
                        }
                    ],
                }

        client = StubRequestClient(repo="Kaleaon/Linkpoint-Android", token="test-token")
        with self.assertRaises(audit.GitHubGraphQLError) as ctx:
            client.enable_auto_merge("PR_123", "MERGE")
        self.assertIsInstance(ctx.exception, RuntimeError)
        self.assertEqual(ctx.exception.error_types, frozenset({"UNPROCESSABLE"}))
        self.assertTrue(ctx.exception.has_error_type("UNPROCESSABLE"))
        self.assertIn("Pull request is in clean status", str(ctx.exception))

    def test_fetch_open_pull_requests_and_audit_patch_bot_comment_not_external_comment(self) -> None:
        pr_node_1 = self._make_open_pr_node(contexts_page1=list(make_passing_checks()))
        pr_node_1["number"] = 201
        pr_node_1["id"] = "PR_node_201"
        pr_node_1["title"] = "Update bot triage comment handling"
        pr_node_1["comments"] = {
            "pageInfo": {"hasNextPage": False, "endCursor": None},
            "nodes": [
                {
                    "id": "IC_bot_9001",
                    "databaseId": 9001,
                    "body": f"{audit.COMMENT_MARKER}\nOld bot triage comment",
                    "author": {"login": "github-actions"},
                },
                {
                    "id": "IC_ext_9002",
                    "databaseId": 9002,
                    "body": f"{audit.COMMENT_MARKER}\nbenign marker",
                    "author": {"login": "external-user"},
                },
            ],
        }
        pr_node_2 = self._make_open_pr_node(contexts_page1=list(make_passing_checks()))
        pr_node_2["number"] = 202
        pr_node_2["id"] = "PR_node_202"
        pr_node_2["title"] = "Enable auto-merge for second PR"

        class FakeGraphQLAuditClient(audit.GitHubClient):
            def __init__(self) -> None:
                super().__init__(repo="Kaleaon/Linkpoint-Android", token="test-token")
                self.patched_comment_ids: list[int] = []
                self.enabled_auto_merge_ids: list[str] = []

            def graphql(self, query: str, variables: dict[str, Any]) -> dict[str, Any]:
                if query == audit.OPEN_PRS_GRAPHQL_QUERY:
                    return {
                        "repository": {
                            "pullRequests": {
                                "pageInfo": {"hasNextPage": False, "endCursor": None},
                                "nodes": [pr_node_1, pr_node_2],
                            }
                        }
                    }
                raise AssertionError(f"Unexpected query: {query}")

            def fetch_compare_behind_by(self, base_ref: str, head_sha: str) -> int | None:
                return 0

            def update_comment(self, comment_id: int, body: str) -> None:
                if comment_id == 9002:
                    raise RuntimeError("GitHub API PATCH failed (403): cannot edit external user comment")
                self.patched_comment_ids.append(comment_id)

            def enable_auto_merge(self, pull_request_id: str, merge_method: str) -> None:
                self.enabled_auto_merge_ids.append(pull_request_id)

        client = FakeGraphQLAuditClient()
        snapshots = client.fetch_open_pull_requests(base_branch="main")
        results = audit.audit_pull_requests(
            client=client,
            pull_requests=snapshots,
            required_checks=audit.DEFAULT_REQUIRED_CHECKS,
            merge_method="MERGE",
            dry_run=False,
        )

        self.assertEqual(len(results), 2)
        self.assertEqual(client.patched_comment_ids, [9001])
        self.assertEqual(client.enabled_auto_merge_ids, ["PR_node_201", "PR_node_202"])
        self.assertTrue(all(item["error"] is None for item in results))

    def test_merge_pull_request_sends_graphql_mutation_with_expected_head_oid(self) -> None:
        recorded: list[tuple[str, dict[str, Any]]] = []

        class StubMergeClient(audit.GitHubClient):
            def graphql(self, query: str, variables: dict[str, Any]) -> dict[str, Any]:
                recorded.append((query, variables))
                return {
                    "mergePullRequest": {
                        "pullRequest": {
                            "number": 101,
                            "merged": True,
                            "mergeCommit": {"oid": "3333333333333333333333333333333333333333"},
                        }
                    }
                }

        client = StubMergeClient(repo="Kaleaon/Linkpoint-Android", token="test-token")
        client.merge_pull_request(
            "PR_kwDO_test_1",
            "MERGE",
            "2222222222222222222222222222222222222222",
        )
        self.assertEqual(len(recorded), 1)
        self.assertEqual(recorded[0][0], audit.MERGE_PULL_REQUEST_MUTATION)
        self.assertEqual(
            recorded[0][1],
            {
                "pullRequestId": "PR_kwDO_test_1",
                "mergeMethod": "MERGE",
                "expectedHeadOid": "2222222222222222222222222222222222222222",
            },
        )

    def test_delete_branch_sends_rest_delete_and_handles_benign_already_deleted(self) -> None:
        requests_made: list[tuple[str, str]] = []

        class StubDeleteClient(audit.GitHubClient):
            def __init__(self, error: RuntimeError | None = None) -> None:
                super().__init__(repo="Kaleaon/Linkpoint-Android", token="test-token")
                self._error = error

            def _request_json(
                self,
                method: str,
                url: str,
                payload: dict[str, Any] | None = None,
            ) -> Any:
                requests_made.append((method, url))
                if self._error is not None:
                    raise self._error
                return None

        # 1. Successful deletion sends DELETE /repos/{owner}/{repo}/git/refs/heads/{branch}
        client = StubDeleteClient()
        self.assertTrue(client.delete_branch("stitch/fix-radial-pie-menu"))
        self.assertEqual(
            requests_made[-1],
            (
                "DELETE",
                "https://api.github.com/repos/Kaleaon/Linkpoint-Android/git/refs/heads/stitch/fix-radial-pie-menu",
            ),
        )

        # 2. HTTP 404 and HTTP 422 "Reference does not exist" are benign no-ops returning False.
        for err_msg in (
            "GitHub API DELETE https://api.github.com/... failed (404): Not Found",
            'GitHub API DELETE https://api.github.com/... failed (422): {"message":"Reference does not exist"}',
        ):
            with self.subTest(err_msg=err_msg):
                benign_client = StubDeleteClient(error=RuntimeError(err_msg))
                self.assertFalse(benign_client.delete_branch("stitch/already-gone"))

        # 3. Unexpected HTTP 500 raises.
        err_client = StubDeleteClient(
            error=RuntimeError("GitHub API DELETE https://api.github.com/... failed (500): Internal Server Error")
        )
        with self.assertRaises(RuntimeError):
            err_client.delete_branch("stitch/server-error")

        # 4. Empty or protected branch names are rejected defensively.
        for bad_branch in ("", "   ", "main", "master", "HEAD", "stitch/pr-assets", "import-build", "tests-only"):
            with self.subTest(bad_branch=bad_branch):
                with self.assertRaises(ValueError):
                    client.delete_branch(bad_branch)

    def test_execute_direct_merge_deletes_same_repo_branch_and_guards_protected_or_fork(self) -> None:
        # 1. Same-repository non-protected branch is deleted immediately after merge.
        client = RecordingClient()
        pr = make_pr(
            number=3465,
            node_id="PR_3465",
            merge_state_status="CLEAN",
            behind_by=0,
            is_cross_repository=False,
            head_ref_name="stitch/fix-radial-pie-menu",
        )
        executed: list[str] = []
        audit._execute_direct_merge(client, pr, "MERGE", executed, "", dry_run=False)
        self.assertEqual(
            client.calls,
            [
                ("merge_pull_request", "PR_3465", "MERGE", pr.head_ref_oid),
                ("delete_branch", "stitch/fix-radial-pie-menu"),
            ],
        )
        self.assertEqual(
            executed,
            [
                f"direct merge (MERGE, head={pr.head_ref_oid[:12]})",
                "delete branch 'stitch/fix-radial-pie-menu'",
            ],
        )

        # 2. Cross-repository fork PR skips branch deletion (both dry-run and live).
        fork_client = RecordingClient()
        fork_pr = make_pr(
            number=3466,
            node_id="PR_3466",
            is_cross_repository=True,
            head_ref_name="stitch/fork-branch",
        )
        fork_dry_executed: list[str] = []
        audit._execute_direct_merge(fork_client, fork_pr, "MERGE", fork_dry_executed, "[dry-run] ", dry_run=True)
        self.assertEqual(fork_dry_executed, [f"[dry-run] direct merge (MERGE, head={fork_pr.head_ref_oid[:12]})"])
        fork_live_executed: list[str] = []
        audit._execute_direct_merge(fork_client, fork_pr, "MERGE", fork_live_executed, "", dry_run=False)
        self.assertEqual(fork_client.calls, [("merge_pull_request", "PR_3466", "MERGE", fork_pr.head_ref_oid)])
        self.assertEqual(fork_live_executed, [f"direct merge (MERGE, head={fork_pr.head_ref_oid[:12]})"])

        # 3. Empty and protected head branches are never deleted.
        for protected_head in ("", "main", "master", "HEAD", "stitch/pr-assets", "import-build", "tests-only"):
            with self.subTest(protected_head=protected_head):
                p_client = RecordingClient()
                p_pr = make_pr(
                    number=3467,
                    node_id="PR_3467",
                    is_cross_repository=False,
                    head_ref_name=protected_head,
                )
                p_executed: list[str] = []
                audit._execute_direct_merge(p_client, p_pr, "MERGE", p_executed, "", dry_run=False)
                self.assertEqual(
                    p_client.calls,
                    [("merge_pull_request", "PR_3467", "MERGE", p_pr.head_ref_oid)],
                )
                self.assertEqual(p_executed, [f"direct merge (MERGE, head={p_pr.head_ref_oid[:12]})"])

        # 4. Already-deleted 404/422 responses are benign no-ops (no warning, no failure).
        for benign_behavior in (
            lambda _b: False,
            lambda _b: (_ for _ in ()).throw(RuntimeError("GitHub API DELETE ... failed (404): Not Found")),
            lambda _b: (_ for _ in ()).throw(
                RuntimeError('GitHub API DELETE ... failed (422): {"message":"Reference does not exist"}')
            ),
        ):
            class AlreadyDeletedClient(RecordingClient):
                def delete_branch(self, branch: str) -> bool:
                    self.calls.append(("delete_branch", branch))
                    return benign_behavior(branch)

            benign_client = AlreadyDeletedClient()
            benign_executed: list[str] = []
            stderr_buf = io.StringIO()
            with redirect_stderr(stderr_buf):
                audit._execute_direct_merge(benign_client, pr, "MERGE", benign_executed, "", dry_run=False)
            self.assertEqual(stderr_buf.getvalue(), "")
            self.assertEqual(benign_executed, [f"direct merge (MERGE, head={pr.head_ref_oid[:12]})"])

        # 5. Unexpected deletion errors log a warning without failing the completed merge.
        class FailingDeleteClient(RecordingClient):
            def delete_branch(self, branch: str) -> bool:
                self.calls.append(("delete_branch", branch))
                raise RuntimeError("GitHub API DELETE ... failed (403): Resource not accessible")

        warn_client = FailingDeleteClient()
        stderr_buf = io.StringIO()
        with redirect_stderr(stderr_buf):
            results = audit.audit_pull_requests(
                client=warn_client,
                pull_requests=[pr],
                required_checks=audit.DEFAULT_REQUIRED_CHECKS,
                merge_method="MERGE",
                dry_run=False,
            )
        self.assertEqual(len(results), 1)
        self.assertIsNone(results[0]["error"])
        self.assertTrue(results[0]["direct_merge"])
        self.assertEqual(results[0]["actions"], [f"direct merge (MERGE, head={pr.head_ref_oid[:12]})"])
        self.assertIn("warning: failed to delete merged head branch", stderr_buf.getvalue())
        self.assertIn("stitch/fix-radial-pie-menu", stderr_buf.getvalue())


class GitMergeTreeConflictParserTest(unittest.TestCase):
    def test_parse_merge_tree_conflicts_extracts_sorted_paths(self) -> None:
        stdout = (
            "0123456789abcdef0123456789abcdef01234567\n"
            "app/src/main/res/values/strings.xml\n"
            "README.md\n"
            "\n"
            "CONFLICT (content): Merge conflict in README.md\n"
        )
        self.assertEqual(
            audit.parse_merge_tree_conflicts(1, stdout),
            ("README.md", "app/src/main/res/values/strings.xml"),
        )
        self.assertEqual(audit.parse_merge_tree_conflicts(0, stdout), ())

    def test_real_git_merge_tree_detects_conflicting_file(self) -> None:
        with tempfile.TemporaryDirectory() as tmpdir:
            repo = Path(tmpdir)

            def git(*args: str) -> str:
                proc = subprocess.run(
                    ["git", *args],
                    cwd=repo,
                    capture_output=True,
                    text=True,
                    check=True,
                )
                return proc.stdout.strip()

            git("init", "-b", "main")
            git("config", "user.email", "ci@example.com")
            git("config", "user.name", "CI Test")
            (repo / "shared.txt").write_text("base\n", encoding="utf-8")
            git("add", "shared.txt")
            git("commit", "-m", "base")

            git("checkout", "-b", "feature")
            (repo / "shared.txt").write_text("feature change\n", encoding="utf-8")
            git("commit", "-am", "feature change")
            feature_sha = git("rev-parse", "HEAD")

            git("checkout", "main")
            (repo / "shared.txt").write_text("main change\n", encoding="utf-8")
            git("commit", "-am", "main change")
            main_sha = git("rev-parse", "HEAD")

            proc = subprocess.run(
                ["git", "merge-tree", "--write-tree", "--name-only", "--no-messages", main_sha, feature_sha],
                cwd=repo,
                capture_output=True,
                text=True,
                check=False,
            )
            self.assertEqual(proc.returncode, 1)
            self.assertEqual(
                audit.parse_merge_tree_conflicts(proc.returncode, proc.stdout),
                ("shared.txt",),
            )

    def test_detect_conflicting_files_git_unshallows_depth_1_clone(self) -> None:
        with tempfile.TemporaryDirectory() as tmpdir:
            tmp = Path(tmpdir)
            bare_origin = tmp / "origin.git"
            work = tmp / "work"
            shallow = tmp / "shallow"

            def git(cwd: Path, *args: str) -> str:
                proc = subprocess.run(
                    ["git", *args],
                    cwd=cwd,
                    capture_output=True,
                    text=True,
                    check=True,
                )
                return proc.stdout.strip()

            git(tmp, "init", "--bare", "-b", "main", str(bare_origin))
            git(tmp, "init", "-b", "main", str(work))
            git(work, "config", "user.email", "ci@example.com")
            git(work, "config", "user.name", "CI Test")
            git(work, "remote", "add", "origin", str(bare_origin))

            (work / "shared.txt").write_text("base\n", encoding="utf-8")
            git(work, "add", "shared.txt")
            git(work, "commit", "-m", "base")

            # Branch PR #42 off the base commit and introduce a conflicting edit.
            git(work, "checkout", "-b", "pr-42")
            (work / "shared.txt").write_text("pr 42 change\n", encoding="utf-8")
            git(work, "commit", "-am", "pr 42 change")
            pr_head_sha = git(work, "rev-parse", "HEAD")
            git(work, "push", "origin", "HEAD:refs/pull/42/head")

            # Advance main by two commits so refs/pull/42/head is branched two commits behind main.
            git(work, "checkout", "main")
            (work / "unrelated.txt").write_text("intermediate commit\n", encoding="utf-8")
            git(work, "add", "unrelated.txt")
            git(work, "commit", "-m", "intermediate main commit")
            (work / "shared.txt").write_text("main conflicting change\n", encoding="utf-8")
            git(work, "commit", "-am", "main conflicting change")
            main_sha = git(work, "rev-parse", "HEAD")
            git(work, "push", "origin", "main")

            # Clone with --depth=1 using file:// URI so git creates a true shallow clone.
            git(tmp, "clone", "--depth=1", bare_origin.as_uri(), str(shallow))
            self.assertEqual(git(shallow, "rev-parse", "--is-shallow-repository"), "true")

            conflicts = audit.detect_conflicting_files_git(
                repo_root=str(shallow),
                base_sha=main_sha,
                pr_number=42,
                head_sha=pr_head_sha,
            )
            self.assertEqual(conflicts, ("shared.txt",))
            self.assertEqual(git(shallow, "rev-parse", "--is-shallow-repository"), "false")

    def test_detect_conflicting_files_git_logs_unexpected_merge_tree_exit(self) -> None:
        calls: list[list[str]] = []

        def fake_run(cmd: list[str], **kwargs: Any) -> subprocess.CompletedProcess[str]:
            calls.append(cmd)
            if cmd[:3] == ["git", "rev-parse", "--is-shallow-repository"]:
                return subprocess.CompletedProcess(cmd, 0, stdout="false\n", stderr="")
            if cmd[:3] == ["git", "cat-file", "-e"]:
                return subprocess.CompletedProcess(cmd, 0, stdout="", stderr="")
            if cmd[:2] == ["git", "fetch"]:
                return subprocess.CompletedProcess(cmd, 0, stdout="", stderr="")
            if cmd[:2] == ["git", "merge-tree"]:
                return subprocess.CompletedProcess(
                    cmd,
                    128,
                    stdout="",
                    stderr="fatal: refusing to merge unrelated histories\n",
                )
            raise AssertionError(f"Unexpected command: {cmd}")

        stderr_buf = io.StringIO()
        with (
            mock.patch.object(audit.subprocess, "run", side_effect=fake_run),
            contextlib.redirect_stderr(stderr_buf),
        ):
            conflicts = audit.detect_conflicting_files_git(
                repo_root="/tmp/fake-repo",
                base_sha="a" * 40,
                pr_number=42,
                head_sha="b" * 40,
            )

        self.assertEqual(conflicts, ())
        stderr_output = stderr_buf.getvalue()
        self.assertIn("42", stderr_output)
        self.assertIn("128", stderr_output)
        self.assertIn("fatal: refusing to merge unrelated histories", stderr_output)
        # Ensure already-unshallowed repo did not invoke --unshallow.
        self.assertFalse(any("--unshallow" in cmd for cmd in calls))

    def test_detect_conflicting_files_git_handles_unshallow_failure_gracefully(self) -> None:
        with self.subTest("timeout"):
            def fake_run_timeout(cmd: list[str], **kwargs: Any) -> subprocess.CompletedProcess[str]:
                if cmd[:3] == ["git", "rev-parse", "--is-shallow-repository"]:
                    return subprocess.CompletedProcess(cmd, 0, stdout="true\n", stderr="")
                if cmd[:3] == ["git", "fetch", "--unshallow"]:
                    raise subprocess.TimeoutExpired(cmd=cmd, timeout=60)
                raise AssertionError(f"Unexpected command: {cmd}")

            stderr_buf = io.StringIO()
            with (
                mock.patch.object(audit.subprocess, "run", side_effect=fake_run_timeout),
                contextlib.redirect_stderr(stderr_buf),
            ):
                conflicts = audit.detect_conflicting_files_git(
                    repo_root="/tmp/fake-repo",
                    base_sha="a" * 40,
                    pr_number=99,
                    head_sha="b" * 40,
                )

            self.assertEqual(conflicts, ())
            stderr_output = stderr_buf.getvalue()
            self.assertIn("99", stderr_output)
            self.assertIn("timed out", stderr_output)

        with self.subTest("non_zero_exit"):
            def fake_run_error(cmd: list[str], **kwargs: Any) -> subprocess.CompletedProcess[str]:
                if cmd[:3] == ["git", "rev-parse", "--is-shallow-repository"]:
                    return subprocess.CompletedProcess(cmd, 0, stdout="true\n", stderr="")
                if cmd[:3] == ["git", "fetch", "--unshallow"]:
                    return subprocess.CompletedProcess(
                        cmd,
                        128,
                        stdout="",
                        stderr="fatal: unable to access origin: offline\n",
                    )
                raise AssertionError(f"Unexpected command: {cmd}")

            stderr_buf = io.StringIO()
            with (
                mock.patch.object(audit.subprocess, "run", side_effect=fake_run_error),
                contextlib.redirect_stderr(stderr_buf),
            ):
                conflicts = audit.detect_conflicting_files_git(
                    repo_root="/tmp/fake-repo",
                    base_sha="a" * 40,
                    pr_number=100,
                    head_sha="b" * 40,
                )

            self.assertEqual(conflicts, ())
            stderr_output = stderr_buf.getvalue()
            self.assertIn("100", stderr_output)
            self.assertIn("128", stderr_output)
            self.assertIn("fatal: unable to access origin: offline", stderr_output)

    def test_detect_conflicting_files_git_uses_current_base_ref_tip_over_stale_base_sha(
        self,
    ) -> None:
        with tempfile.TemporaryDirectory() as tmpdir:
            tmp = Path(tmpdir)
            bare_origin = tmp / "origin.git"
            work = tmp / "work"
            audit_clone = tmp / "audit_clone"

            def git(cwd: Path, *args: str) -> str:
                proc = subprocess.run(
                    ["git", *args],
                    cwd=cwd,
                    capture_output=True,
                    text=True,
                    check=True,
                )
                return proc.stdout.strip()

            git(tmp, "init", "--bare", "-b", "main", str(bare_origin))
            git(tmp, "init", "-b", "main", str(work))
            git(work, "config", "user.email", "ci@example.com")
            git(work, "config", "user.name", "CI Test")
            git(work, "remote", "add", "origin", str(bare_origin))

            (work / "shared.txt").write_text("base\n", encoding="utf-8")
            git(work, "add", "shared.txt")
            git(work, "commit", "-m", "base")
            stale_base_sha = git(work, "rev-parse", "HEAD")
            git(work, "push", "origin", "main")

            # Clone before main advances so local origin/main is also behind the remote tip.
            git(tmp, "clone", bare_origin.as_uri(), str(audit_clone))

            # Branch PR #1192 off the stale base commit.
            git(work, "checkout", "-b", "pr-1192")
            (work / "shared.txt").write_text("pr 1192 change\n", encoding="utf-8")
            git(work, "commit", "-am", "pr 1192 change")
            pr_head_sha = git(work, "rev-parse", "HEAD")
            git(work, "push", "origin", "HEAD:refs/pull/1192/head")

            # Advance origin/main with a conflicting change to shared.txt.
            git(work, "checkout", "main")
            (work / "shared.txt").write_text("main tip conflicting change\n", encoding="utf-8")
            git(work, "commit", "-am", "main tip conflicting change")
            git(work, "push", "origin", "main")

            # Without base_ref, the stale base_sha yields zero conflicts.
            stale_conflicts = audit.detect_conflicting_files_git(
                repo_root=str(audit_clone),
                base_sha=stale_base_sha,
                pr_number=1192,
                head_sha=pr_head_sha,
            )
            self.assertEqual(stale_conflicts, ())

            # With base_ref="main", current origin/main tip is fetched and resolved.
            tip_conflicts = audit.detect_conflicting_files_git(
                repo_root=str(audit_clone),
                base_sha=stale_base_sha,
                pr_number=1192,
                head_sha=pr_head_sha,
                base_ref="main",
            )
            self.assertEqual(tip_conflicts, ("shared.txt",))

            # End-to-end audit_pull_requests() passes pr.base_ref_name and renders the file.
            client = RecordingClient()
            pr = make_pr(
                number=1192,
                mergeable="CONFLICTING",
                merge_state_status="DIRTY",
                base_ref_name="main",
                base_ref_oid=stale_base_sha,
                head_ref_oid=pr_head_sha,
            )
            audit.audit_pull_requests(
                client=client,
                pull_requests=(pr,),
                required_checks=audit.DEFAULT_REQUIRED_CHECKS,
                merge_method="MERGE",
                repo_root=str(audit_clone),
                sensitive_policy={},
            )
            comment_calls = [c for c in client.calls if c[0] == "create_comment"]
            self.assertEqual(len(comment_calls), 1)
            self.assertIn("`shared.txt`", comment_calls[0][2])

    def test_detect_conflicting_files_git_falls_back_to_base_sha_when_base_ref_unfetchable(
        self,
    ) -> None:
        fallback_base = "a" * 40
        calls: list[list[str]] = []

        def fake_run(cmd: list[str], **kwargs: Any) -> subprocess.CompletedProcess[str]:
            calls.append(cmd)
            if cmd[:3] == ["git", "rev-parse", "--is-shallow-repository"]:
                return subprocess.CompletedProcess(cmd, 0, stdout="false\n", stderr="")
            if cmd[:4] == ["git", "fetch", "--no-tags", "origin"] and len(cmd) == 5:
                if cmd[4].startswith("+refs/heads/"):
                    return subprocess.CompletedProcess(
                        cmd,
                        128,
                        stdout="",
                        stderr="fatal: couldn't find remote ref refs/heads/missing-branch\n",
                    )
                return subprocess.CompletedProcess(cmd, 0, stdout="", stderr="")
            if cmd[:3] == ["git", "cat-file", "-e"]:
                if cmd[3] == f"{fallback_base}^{{commit}}":
                    return subprocess.CompletedProcess(cmd, 0, stdout="", stderr="")
                return subprocess.CompletedProcess(cmd, 1, stdout="", stderr="")
            if cmd[:2] == ["git", "merge-tree"]:
                self.assertEqual(cmd[-2], fallback_base)
                self.assertEqual(cmd[-1], "FETCH_HEAD")
                return subprocess.CompletedProcess(
                    cmd,
                    1,
                    stdout="deadbeef\nfallback_conflict.txt\n",
                    stderr="",
                )
            raise AssertionError(f"Unexpected command: {cmd}")

        with mock.patch.object(audit.subprocess, "run", side_effect=fake_run):
            conflicts = audit.detect_conflicting_files_git(
                repo_root="/tmp/fake-repo",
                base_sha=fallback_base,
                pr_number=77,
                head_sha="b" * 40,
                base_ref="missing-branch",
            )

        self.assertEqual(conflicts, ("fallback_conflict.txt",))
        self.assertTrue(
            any(
                cmd == [
                    "git",
                    "fetch",
                    "--no-tags",
                    "origin",
                    "+refs/heads/missing-branch:refs/remotes/origin/missing-branch",
                ]
                for cmd in calls
            )
        )

    def test_detect_conflicting_files_git_reuses_local_head_and_prepared_base_and_distinguishes_errors(
        self,
    ) -> None:
        base_sha = "a" * 40
        head_sha = "b" * 40
        calls: list[list[str]] = []

        def fake_run_clean(cmd: list[str], **kwargs: Any) -> subprocess.CompletedProcess[str]:
            calls.append(cmd)
            if cmd[:3] == ["git", "cat-file", "-e"] and cmd[3] == f"{head_sha}^{{commit}}":
                return subprocess.CompletedProcess(cmd, 0, stdout="", stderr="")
            if cmd[:2] == ["git", "merge-tree"]:
                self.assertEqual(cmd[-2], base_sha)
                self.assertEqual(cmd[-1], head_sha)
                return subprocess.CompletedProcess(cmd, 0, stdout="deadbeef\n", stderr="")
            raise AssertionError(f"Unexpected command: {cmd}")

        with mock.patch.object(audit.subprocess, "run", side_effect=fake_run_clean):
            result = audit.detect_conflicting_files_git(
                repo_root="/tmp/fake-repo",
                base_sha="stale",
                pr_number=88,
                head_sha=head_sha,
                base_ref="main",
                ensure_unshallow=False,
                resolved_base_sha=base_sha,
                fetch_base_ref=False,
                return_none_on_error=True,
            )

        self.assertEqual(result, ())
        self.assertFalse(any("fetch" in cmd for cmd in calls))
        self.assertFalse(any("--is-shallow-repository" in cmd for cmd in calls))

        def fake_run_fetch_error(cmd: list[str], **kwargs: Any) -> subprocess.CompletedProcess[str]:
            if cmd[:3] == ["git", "cat-file", "-e"]:
                return subprocess.CompletedProcess(cmd, 1, stdout="", stderr="")
            if cmd[:2] == ["git", "fetch"]:
                return subprocess.CompletedProcess(cmd, 128, stdout="", stderr="network timeout\n")
            raise AssertionError(f"Unexpected command: {cmd}")

        stderr_buf = io.StringIO()
        with (
            mock.patch.object(audit.subprocess, "run", side_effect=fake_run_fetch_error),
            contextlib.redirect_stderr(stderr_buf),
        ):
            err_result = audit.detect_conflicting_files_git(
                repo_root="/tmp/fake-repo",
                base_sha=base_sha,
                pr_number=89,
                head_sha=head_sha,
                base_ref="main",
                ensure_unshallow=False,
                resolved_base_sha=base_sha,
                fetch_base_ref=False,
                return_none_on_error=True,
            )
            compat_result = audit.detect_conflicting_files_git(
                repo_root="/tmp/fake-repo",
                base_sha=base_sha,
                pr_number=89,
                head_sha=head_sha,
                base_ref="main",
                ensure_unshallow=False,
                resolved_base_sha=base_sha,
                fetch_base_ref=False,
            )

        self.assertIsNone(err_result)
        self.assertEqual(compat_result, ())
        self.assertIn("PR #89", stderr_buf.getvalue())

    def test_pass1_detects_unknown_pr_conflicts_locally_and_reuses_base_and_head(self) -> None:
        with tempfile.TemporaryDirectory() as tmpdir:
            tmp = Path(tmpdir)
            bare_origin = tmp / "origin.git"
            work = tmp / "work"
            audit_clone = tmp / "audit_clone"

            def git(cwd: Path, *args: str) -> str:
                proc = subprocess.run(
                    ["git", *args],
                    cwd=cwd,
                    capture_output=True,
                    text=True,
                    check=True,
                )
                return proc.stdout.strip()

            git(tmp, "init", "--bare", "-b", "main", str(bare_origin))
            git(tmp, "init", "-b", "main", str(work))
            git(work, "config", "user.email", "ci@example.com")
            git(work, "config", "user.name", "CI Test")
            git(work, "remote", "add", "origin", str(bare_origin))

            (work / "shared.txt").write_text("base\n", encoding="utf-8")
            (work / "clean.txt").write_text("base\n", encoding="utf-8")
            git(work, "add", "shared.txt", "clean.txt")
            git(work, "commit", "-m", "base")
            base_sha = git(work, "rev-parse", "HEAD")
            git(work, "push", "origin", "main")
            git(tmp, "clone", bare_origin.as_uri(), str(audit_clone))

            # PR #5639: conflicting, behind_by=0 on snapshot (tests base SHA resolution even when behind_by==0).
            git(work, "checkout", "-b", "pr-5639")
            (work / "shared.txt").write_text("pr 5639 change\n", encoding="utf-8")
            git(work, "commit", "-am", "pr 5639 change")
            pr_5639_head = git(work, "rev-parse", "HEAD")
            git(work, "push", "origin", "HEAD:refs/pull/5639/head")

            # PR #5561: conflicting, behind_by=1 on snapshot (tests reusing head_sha fetched by behind-by check).
            git(work, "checkout", base_sha)
            git(work, "checkout", "-b", "pr-5561")
            (work / "shared.txt").write_text("pr 5561 change\n", encoding="utf-8")
            git(work, "commit", "-am", "pr 5561 change")
            pr_5561_head = git(work, "rev-parse", "HEAD")
            git(work, "push", "origin", "HEAD:refs/pull/5561/head")

            # PR #5562: clean non-conflicting UNKNOWN PR carrying stale merge-conflict label.
            git(work, "checkout", base_sha)
            git(work, "checkout", "-b", "pr-5562")
            (work / "clean.txt").write_text("pr 5562 clean change\n", encoding="utf-8")
            git(work, "commit", "-am", "pr 5562 clean change")
            pr_5562_head = git(work, "rev-parse", "HEAD")
            git(work, "push", "origin", "HEAD:refs/pull/5562/head")

            # Advance main with conflicting edit to shared.txt.
            git(work, "checkout", "main")
            (work / "shared.txt").write_text("main conflicting change\n", encoding="utf-8")
            git(work, "commit", "-am", "main conflicting change")
            git(work, "push", "origin", "main")

            pr_5639 = make_pr(
                number=5639,
                mergeable="UNKNOWN",
                merge_state_status="UNKNOWN",
                behind_by=0,
                base_ref_name="main",
                base_ref_oid=base_sha,
                head_ref_oid=pr_5639_head,
            )
            pr_5561 = make_pr(
                number=5561,
                mergeable="UNKNOWN",
                merge_state_status="UNKNOWN",
                behind_by=1,
                base_ref_name="main",
                base_ref_oid=base_sha,
                head_ref_oid=pr_5561_head,
            )
            pr_5562 = make_pr(
                number=5562,
                mergeable="UNKNOWN",
                merge_state_status="UNKNOWN",
                behind_by=0,
                base_ref_name="main",
                base_ref_oid=base_sha,
                head_ref_oid=pr_5562_head,
                labels=(audit.LABEL_MERGE_CONFLICT,),
            )

            recorded_git_cmds: list[list[str]] = []
            real_run = subprocess.run

            def spy_run(cmd: Any, *args: Any, **kwargs: Any) -> Any:
                if isinstance(cmd, list) and cmd and cmd[0] == "git":
                    recorded_git_cmds.append(list(cmd))
                return real_run(cmd, *args, **kwargs)

            client = RecordingClient()
            with mock.patch.object(audit.subprocess, "run", side_effect=spy_run):
                results = audit.audit_pull_requests(
                    client=client,
                    pull_requests=(pr_5639, pr_5561, pr_5562),
                    required_checks=audit.DEFAULT_REQUIRED_CHECKS,
                    merge_method="MERGE",
                    repo_root=str(audit_clone),
                    sensitive_policy={},
                )

            by_num = {r["number"]: r for r in results}
            self.assertEqual(by_num[5639]["classification"], "conflicting")
            self.assertEqual(by_num[5639]["conflicting_files"], ["shared.txt"])
            self.assertIn(audit.LABEL_MERGE_CONFLICT, by_num[5639]["desired_labels"])
            self.assertEqual(by_num[5561]["classification"], "conflicting")
            self.assertEqual(by_num[5561]["conflicting_files"], ["shared.txt"])
            self.assertIn(audit.LABEL_MERGE_CONFLICT, by_num[5561]["desired_labels"])
            # Clean UNKNOWN PR #5562 confirmed zero conflicts locally -> safe to remove merge-conflict.
            self.assertEqual(by_num[5562]["classification"], "waiting")
            self.assertIn(("remove_label", 5562, audit.LABEL_MERGE_CONFLICT), client.calls)

            # Base ref origin/main fetched only once across all 3 PRs.
            base_fetches = [
                cmd
                for cmd in recorded_git_cmds
                if cmd[:4] == ["git", "fetch", "--no-tags", "origin"]
                and len(cmd) == 5
                and cmd[4].startswith("+refs/heads/main:")
            ]
            self.assertEqual(len(base_fetches), 1)
            # PR #5561 head fetched once (for behind-by) and reused by detect_conflicting_files_git.
            pr_5561_fetches = [
                cmd
                for cmd in recorded_git_cmds
                if cmd == ["git", "fetch", "--no-tags", "origin", "pull/5561/head"]
            ]
            self.assertEqual(len(pr_5561_fetches), 1)

    @staticmethod
    def _build_merge_commit_repo(
        tmp: Path,
        *,
        merge_count: int,
        commits_per_merge: int,
        pr_numbers: Sequence[int] = (3525,),
        shallow: bool = False,
    ) -> tuple[Path, str, dict[int, str], int]:
        """Create a bare origin and audit clone with ``merge_count`` merge commits on main.

        Each merge brings in ``commits_per_merge`` side-branch commits via ``git merge --no-ff``,
        so total raw commits behind main is ``merge_count * (commits_per_merge + 1)`` while
        first-parent commits behind main is ``merge_count``.
        """
        bare_origin = tmp / "origin.git"
        work = tmp / "work"
        audit_clone = tmp / "audit_clone"

        def git(cwd: Path, *args: str) -> str:
            proc = subprocess.run(
                ["git", *args],
                cwd=cwd,
                capture_output=True,
                text=True,
                check=True,
            )
            return proc.stdout.strip()

        git(tmp, "init", "--bare", "-b", "main", str(bare_origin))
        git(tmp, "init", "-b", "main", str(work))
        git(work, "config", "user.email", "ci@example.com")
        git(work, "config", "user.name", "CI Test")
        git(work, "remote", "add", "origin", str(bare_origin))

        (work / "base.txt").write_text("base\n", encoding="utf-8")
        git(work, "add", "base.txt")
        git(work, "commit", "-m", "base commit")
        base_root_sha = git(work, "rev-parse", "HEAD")

        pr_heads: dict[int, str] = {}
        for pr_number in pr_numbers:
            git(work, "checkout", "-b", f"pr-{pr_number}", base_root_sha)
            (work / f"pr_{pr_number}.txt").write_text(f"pr {pr_number}\n", encoding="utf-8")
            git(work, "add", f"pr_{pr_number}.txt")
            git(work, "commit", "-m", f"pr {pr_number} change")
            pr_heads[pr_number] = git(work, "rev-parse", "HEAD")
            git(work, "push", "origin", f"HEAD:refs/pull/{pr_number}/head")

        git(work, "checkout", "main")
        for idx in range(merge_count):
            branch_name = f"feature-{idx}"
            git(work, "checkout", "-b", branch_name)
            for c_idx in range(commits_per_merge):
                file_path = work / f"feature_{idx}_{c_idx}.txt"
                file_path.write_text(f"{idx}:{c_idx}\n", encoding="utf-8")
                git(work, "add", file_path.name)
                git(work, "commit", "-m", f"feature {idx} commit {c_idx}")
            git(work, "checkout", "main")
            git(work, "merge", "--no-ff", branch_name, "-m", f"Merge {branch_name}")

        main_sha = git(work, "rev-parse", "HEAD")
        git(work, "push", "origin", "main")

        raw_behind = int(git(work, "rev-list", "--count", f"{base_root_sha}..{main_sha}"))
        if shallow:
            git(tmp, "clone", "--depth=1", bare_origin.as_uri(), str(audit_clone))
        else:
            git(tmp, "clone", bare_origin.as_uri(), str(audit_clone))
        return audit_clone, main_sha, pr_heads, raw_behind

    def test_first_parent_behind_by_avoids_false_stale_on_merge_commit_graph(self) -> None:
        with tempfile.TemporaryDirectory() as tmpdir:
            # 6 merges * 4 side commits = 30 raw commits (>20), but only 6 first-parent merges (<20).
            audit_clone, main_sha, pr_heads, raw_behind = self._build_merge_commit_repo(
                Path(tmpdir),
                merge_count=6,
                commits_per_merge=4,
                pr_numbers=(3525,),
            )
            self.assertEqual(raw_behind, 30)

            first_parent = audit.count_first_parent_behind_by_git(
                repo_root=str(audit_clone),
                base_sha=main_sha,
                pr_number=3525,
                head_sha=pr_heads[3525],
                base_ref="main",
            )
            self.assertEqual(first_parent, 6)

            client = RecordingClient()
            pr = make_pr(
                number=3525,
                mergeable="MERGEABLE",
                merge_state_status="BEHIND",
                behind_by=raw_behind,
                base_ref_name="main",
                base_ref_oid=main_sha,
                head_ref_oid=pr_heads[3525],
                check_contexts=make_passing_checks(),
            )
            results = audit.audit_pull_requests(
                client=client,
                pull_requests=(pr,),
                required_checks=audit.DEFAULT_REQUIRED_CHECKS,
                merge_method="MERGE",
                repo_root=str(audit_clone),
                sensitive_policy={},
            )
            self.assertEqual(len(results), 1)
            self.assertEqual(results[0]["behind_by"], 6)
            self.assertNotIn(audit.LABEL_STALE_BRANCH, results[0]["desired_labels"])

    def test_first_parent_behind_by_marks_genuinely_stale_branch(self) -> None:
        with tempfile.TemporaryDirectory() as tmpdir:
            # 21 first-parent merges on main exceeds DEFAULT_STALE_THRESHOLD (20).
            audit_clone, main_sha, pr_heads, raw_behind = self._build_merge_commit_repo(
                Path(tmpdir),
                merge_count=21,
                commits_per_merge=1,
                pr_numbers=(3526,),
            )
            self.assertEqual(raw_behind, 42)

            first_parent = audit.count_first_parent_behind_by_git(
                repo_root=str(audit_clone),
                base_sha=main_sha,
                pr_number=3526,
                head_sha=pr_heads[3526],
                base_ref="main",
            )
            self.assertEqual(first_parent, 21)

            client = RecordingClient()
            pr = make_pr(
                number=3526,
                mergeable="MERGEABLE",
                merge_state_status="BEHIND",
                behind_by=raw_behind,
                base_ref_name="main",
                base_ref_oid=main_sha,
                head_ref_oid=pr_heads[3526],
                check_contexts=make_passing_checks(),
            )
            results = audit.audit_pull_requests(
                client=client,
                pull_requests=(pr,),
                required_checks=audit.DEFAULT_REQUIRED_CHECKS,
                merge_method="MERGE",
                repo_root=str(audit_clone),
                sensitive_policy={},
            )
            self.assertEqual(len(results), 1)
            self.assertEqual(results[0]["behind_by"], 21)
            self.assertIn(audit.LABEL_STALE_BRANCH, results[0]["desired_labels"])

    def test_count_first_parent_behind_by_git_unshallows_depth_1_clone(self) -> None:
        with tempfile.TemporaryDirectory() as tmpdir:
            shallow_clone, main_sha, pr_heads, raw_behind = self._build_merge_commit_repo(
                Path(tmpdir),
                merge_count=5,
                commits_per_merge=4,
                pr_numbers=(3527,),
                shallow=True,
            )
            self.assertEqual(raw_behind, 25)
            is_shallow_before = subprocess.run(
                ["git", "rev-parse", "--is-shallow-repository"],
                cwd=shallow_clone,
                capture_output=True,
                text=True,
                check=True,
            ).stdout.strip()
            self.assertEqual(is_shallow_before, "true")

            first_parent = audit.count_first_parent_behind_by_git(
                repo_root=str(shallow_clone),
                base_sha=main_sha,
                pr_number=3527,
                head_sha=pr_heads[3527],
                base_ref="main",
            )
            self.assertEqual(first_parent, 5)
            is_shallow_after = subprocess.run(
                ["git", "rev-parse", "--is-shallow-repository"],
                cwd=shallow_clone,
                capture_output=True,
                text=True,
                check=True,
            ).stdout.strip()
            self.assertEqual(is_shallow_after, "false")

    def test_audit_pull_requests_falls_back_to_rest_behind_by_when_git_fails(self) -> None:
        with tempfile.TemporaryDirectory() as tmpdir:
            # Non-git directory causes local git inspection to fail and fall back to REST behind_by.
            stderr_buffer = io.StringIO()
            client = RecordingClient()
            pr = make_pr(
                number=3528,
                mergeable="MERGEABLE",
                merge_state_status="BEHIND",
                behind_by=25,
                base_ref_name="main",
                check_contexts=make_passing_checks(),
            )
            with redirect_stderr(stderr_buffer):
                results = audit.audit_pull_requests(
                    client=client,
                    pull_requests=(pr,),
                    required_checks=audit.DEFAULT_REQUIRED_CHECKS,
                    merge_method="MERGE",
                    repo_root=tmpdir,
                    sensitive_policy={},
                )
            self.assertEqual(len(results), 1)
            self.assertEqual(results[0]["behind_by"], 25)
            self.assertIn(audit.LABEL_STALE_BRANCH, results[0]["desired_labels"])
            self.assertIn("[audit_open_prs] warning:", stderr_buffer.getvalue())

    def test_count_first_parent_behind_by_git_handles_timeout_gracefully(self) -> None:
        stderr_buffer = io.StringIO()
        with mock.patch.object(
            audit.subprocess,
            "run",
            side_effect=subprocess.TimeoutExpired(cmd=["git", "fetch"], timeout=30),
        ):
            with redirect_stderr(stderr_buffer):
                result = audit.count_first_parent_behind_by_git(
                    repo_root="/tmp/fake-repo",
                    base_sha="a" * 40,
                    pr_number=3529,
                    head_sha="b" * 40,
                    base_ref="main",
                )
        self.assertIsNone(result)
        self.assertIn("[audit_open_prs] warning:", stderr_buffer.getvalue())

    def test_audit_pull_requests_skips_git_for_zero_behind_and_fetches_base_once_per_sweep(
        self,
    ) -> None:
        with tempfile.TemporaryDirectory() as tmpdir:
            audit_clone, main_sha, pr_heads, raw_behind = self._build_merge_commit_repo(
                Path(tmpdir),
                merge_count=4,
                commits_per_merge=5,
                pr_numbers=(3530, 3531),
            )
            self.assertEqual(raw_behind, 24)
            client = RecordingClient()
            pr_zero = make_pr(
                number=3529,
                mergeable="MERGEABLE",
                merge_state_status="CLEAN",
                behind_by=0,
                base_ref_name="main",
                base_ref_oid=main_sha,
                head_ref_oid=main_sha,
                check_contexts=make_passing_checks(),
            )
            pr_one = make_pr(
                number=3530,
                mergeable="MERGEABLE",
                merge_state_status="BEHIND",
                behind_by=raw_behind,
                base_ref_name="main",
                base_ref_oid=main_sha,
                head_ref_oid=pr_heads[3530],
                check_contexts=make_passing_checks(),
            )
            pr_two = make_pr(
                number=3531,
                mergeable="MERGEABLE",
                merge_state_status="BEHIND",
                behind_by=None,
                base_ref_name="main",
                base_ref_oid=main_sha,
                head_ref_oid=pr_heads[3531],
                check_contexts=make_passing_checks(),
            )

            real_run = subprocess.run
            observed_cmds: list[list[str]] = []

            def spy_run(cmd: list[str], *args: Any, **kwargs: Any) -> subprocess.CompletedProcess[str]:
                observed_cmds.append(list(cmd))
                return real_run(cmd, *args, **kwargs)

            with mock.patch.object(audit.subprocess, "run", side_effect=spy_run):
                results = audit.audit_pull_requests(
                    client=client,
                    pull_requests=(pr_zero, pr_one, pr_two),
                    required_checks=audit.DEFAULT_REQUIRED_CHECKS,
                    merge_method="MERGE",
                    repo_root=str(audit_clone),
                    sensitive_policy={},
                )

            by_num = {r["number"]: r for r in results}
            self.assertEqual(by_num[3529]["behind_by"], 0)
            self.assertEqual(by_num[3530]["behind_by"], 4)
            self.assertEqual(by_num[3531]["behind_by"], 4)

            shallow_checks = [
                cmd for cmd in observed_cmds if cmd[:3] == ["git", "rev-parse", "--is-shallow-repository"]
            ]
            base_fetches = [
                cmd
                for cmd in observed_cmds
                if cmd[:4] == ["git", "fetch", "--no-tags", "origin"]
                and len(cmd) == 5
                and cmd[4] == "+refs/heads/main:refs/remotes/origin/main"
            ]
            pr_3529_fetches = [
                cmd
                for cmd in observed_cmds
                if cmd == ["git", "fetch", "--no-tags", "origin", "pull/3529/head"]
            ]
            self.assertEqual(len(shallow_checks), 1)
            self.assertEqual(len(base_fetches), 1)
            self.assertEqual(len(pr_3529_fetches), 0)


class WorkflowConfigTest(unittest.TestCase):
    @staticmethod
    def _extract_top_level_block(workflow_text: str, key: str) -> list[str]:
        """Return indented lines belonging to a top-level YAML mapping key."""
        lines = workflow_text.splitlines()
        block_lines: list[str] = []
        in_block = False
        header = f"{key}:"
        for line in lines:
            if not in_block:
                if line.strip() == header and not line.startswith(" "):
                    in_block = True
                continue
            if line and not line.startswith(" ") and not line.lstrip().startswith("#"):
                break
            block_lines.append(line)
        return block_lines

    @staticmethod
    def _load_workflow_yaml(path: Path) -> dict[str, Any]:
        ruby_extract = subprocess.run(
            [
                "ruby",
                "-ryaml",
                "-rjson",
                "-e",
                (
                    'wf = YAML.safe_load(File.read(ARGV[0], encoding: "UTF-8"), '
                    "permitted_classes: [Symbol], aliases: true); "
                    "puts JSON.generate(wf)"
                ),
                str(path),
            ],
            capture_output=True,
            text=True,
            check=True,
        )
        return json.loads(ruby_extract.stdout)

    @staticmethod
    def _eval_gha_concurrency_group(expr_template: str, ctx: dict[str, Any]) -> str:
        """Evaluate a GitHub Actions `${{ ... }}` expression for concurrency.group."""
        text = expr_template.strip()
        if not (text.startswith("${{") and text.endswith("}}")):
            raise AssertionError(f"Expected single ${{{{ ... }}}} expression, got: {expr_template!r}")
        src = text[3:-2].strip()

        # Tokenize GitHub Actions expression subset: (), &&, ||, ==, !=, !, ,, 'str', identifiers/paths
        tokens: list[tuple[str, str]] = []
        i = 0
        n = len(src)
        while i < n:
            ch = src[i]
            if ch.isspace():
                i += 1
                continue
            if src[i : i + 2] in ("&&", "||", "==", "!="):
                tokens.append(("OP", src[i : i + 2]))
                i += 2
                continue
            if ch in ("(", ")", ",", "!"):
                tokens.append((ch, ch))
                i += 1
                continue
            if ch == "'":
                j = i + 1
                chars: list[str] = []
                while j < n:
                    if src[j] == "'":
                        if j + 1 < n and src[j + 1] == "'":
                            chars.append("'")
                            j += 2
                            continue
                        break
                    chars.append(src[j])
                    j += 1
                if j >= n:
                    raise AssertionError(f"Unterminated string literal in {src!r}")
                tokens.append(("STR", "".join(chars)))
                i = j + 1
                continue
            j = i
            while j < n and (src[j].isalnum() or src[j] in "._-[]"):
                j += 1
            if j == i:
                raise AssertionError(f"Unexpected character {ch!r} at {i} in {src!r}")
            tokens.append(("IDENT", src[i:j]))
            i = j

        pos = 0

        def peek() -> tuple[str, str] | None:
            return tokens[pos] if pos < len(tokens) else None

        def consume() -> tuple[str, str]:
            nonlocal pos
            tok = tokens[pos]
            pos += 1
            return tok

        def is_truthy(val: Any) -> bool:
            if val is None or val is False or val == "" or val == 0:
                return False
            return True

        def gha_eq(left: Any, right: Any) -> bool:
            # In GitHub Actions expressions, null coerces to '' when compared to strings.
            if left is None and right == "":
                return True
            if right is None and left == "":
                return True
            return left == right

        def lookup(path: str) -> Any:
            cur: Any = ctx
            for segment in path.split("."):
                if "[" in segment:
                    name, rest = segment.split("[", 1)
                    idx = int(rest.rstrip("]"))
                    if isinstance(cur, dict):
                        cur = cur.get(name)
                    else:
                        return None
                    if isinstance(cur, list) and 0 <= idx < len(cur):
                        cur = cur[idx]
                    else:
                        return None
                else:
                    if isinstance(cur, dict):
                        cur = cur.get(segment)
                    else:
                        return None
            return cur

        def parse_or() -> Any:
            val = parse_and()
            while peek() == ("OP", "||"):
                consume()
                rhs = parse_and()
                val = val if is_truthy(val) else rhs
            return val

        def parse_and() -> Any:
            val = parse_eq()
            while peek() == ("OP", "&&"):
                consume()
                rhs = parse_eq()
                val = rhs if is_truthy(val) else val
            return val

        def parse_eq() -> Any:
            val = parse_unary()
            while peek() in (("OP", "=="), ("OP", "!=")):
                _, op = consume()
                rhs = parse_unary()
                eq = gha_eq(val, rhs)
                val = eq if op == "==" else not eq
            return val

        def parse_unary() -> Any:
            if peek() == ("!", "!"):
                consume()
                return not is_truthy(parse_unary())
            return parse_primary()

        def parse_primary() -> Any:
            tok = peek()
            if tok is None:
                raise AssertionError("Unexpected end of expression")
            if tok[0] == "(":
                consume()
                val = parse_or()
                if consume()[0] != ")":
                    raise AssertionError("Expected ')'")
                return val
            if tok[0] == "STR":
                consume()
                return tok[1]
            if tok[0] == "IDENT":
                _, ident = consume()
                if peek() == ("(", "("):
                    consume()
                    args: list[Any] = []
                    if peek() != (")", ")"):
                        while True:
                            args.append(parse_or())
                            if peek() == (",", ","):
                                consume()
                                continue
                            break
                    if consume()[0] != ")":
                        raise AssertionError(f"Expected ')' after {ident}(...)")
                    if ident == "format":
                        fmt = str(args[0])
                        for idx, arg in enumerate(args[1:]):
                            fmt = fmt.replace(f"{{{idx}}}", "" if arg is None else str(arg))
                        return fmt
                    raise AssertionError(f"Unsupported function in test evaluator: {ident}")
                if ident == "true":
                    return True
                if ident == "false":
                    return False
                if ident == "null":
                    return None
                return lookup(ident)
            raise AssertionError(f"Unexpected token: {tok!r}")

        result = parse_or()
        if pos != len(tokens):
            raise AssertionError(f"Unconsumed tokens: {tokens[pos:]!r}")
        return str(result)

    def test_pr_audit_workflow_uses_15_minute_schedule_and_non_canceling_concurrency(self) -> None:
        workflow_text = PR_AUDIT_WORKFLOW_PATH.read_text(encoding="utf-8")
        workflow = self._load_workflow_yaml(PR_AUDIT_WORKFLOW_PATH)

        # Header comment reflects 15-minute cadence.
        self.assertIn("every 15 minutes", workflow_text)
        self.assertNotIn("requests hourly", workflow_text)

        # Schedule block under `on:` runs every 15 minutes.
        on_block = self._extract_top_level_block(workflow_text, "on")
        self.assertTrue(on_block, "Expected top-level `on:` block in pr-audit.yml")
        schedule_lines: list[str] = []
        in_schedule = False
        for line in on_block:
            stripped = line.strip()
            if not in_schedule:
                if stripped == "schedule:":
                    in_schedule = True
                continue
            if stripped and not line.startswith("    ") and not stripped.startswith("#"):
                break
            schedule_lines.append(stripped)

        self.assertIn("- cron: '*/15 * * * *'", schedule_lines)
        self.assertNotIn("- cron: '0 * * * *'", schedule_lines)

        # Concurrency block partitions by trigger scope/PR and does not cancel in-progress runs.
        concurrency = workflow.get("concurrency")
        self.assertIsInstance(concurrency, dict, "Expected top-level `concurrency:` mapping in pr-audit.yml")
        group_expr = str(concurrency.get("group") or "").strip()
        self.assertTrue(group_expr, f"Expected non-empty concurrency group in {concurrency!r}")
        self.assertNotIn("pr-audit-${{ github.workflow }}", workflow_text)
        self.assertIs(concurrency.get("cancel-in-progress"), False)

        concurrency_lines = [
            line.strip()
            for line in self._extract_top_level_block(workflow_text, "concurrency")
            if line.strip() and not line.lstrip().startswith("#")
        ]
        self.assertIn("cancel-in-progress: false", concurrency_lines)
        self.assertNotIn("cancel-in-progress: true", concurrency_lines)

        # Verify partitioned routing across schedule, workflow_dispatch, and pull_request_review
        # (including non-qualifying runs isolated into per-run noop groups).
        base_repo = "Kaleaon/Linkpoint-Android"
        self.assertEqual(
            self._eval_gha_concurrency_group(
                group_expr,
                {"github": {"event_name": "schedule", "run_id": 1001, "repository": base_repo}, "inputs": {}},
            ),
            "pr-audit-sweep",
        )
        self.assertEqual(
            self._eval_gha_concurrency_group(
                group_expr,
                {
                    "github": {
                        "event_name": "workflow_dispatch",
                        "run_id": 1002,
                        "repository": base_repo,
                        "ref": "refs/heads/main",
                        "event": {"repository": {"default_branch": "main"}},
                    },
                    "inputs": {"pr_number": ""},
                },
            ),
            "pr-audit-sweep",
        )
        self.assertEqual(
            self._eval_gha_concurrency_group(
                group_expr,
                {
                    "github": {
                        "event_name": "workflow_dispatch",
                        "run_id": 1003,
                        "repository": base_repo,
                        "ref": "refs/heads/main",
                        "event": {"repository": {"default_branch": "main"}},
                    },
                    "inputs": {"pr_number": "2394"},
                },
            ),
            "pr-audit-pr-2394",
        )
        # Non-default-branch workflow_dispatch must route to per-run noop groups instead of blocking sweeps or PR groups.
        self.assertEqual(
            self._eval_gha_concurrency_group(
                group_expr,
                {
                    "github": {
                        "event_name": "workflow_dispatch",
                        "run_id": 1011,
                        "repository": base_repo,
                        "ref": "refs/heads/feature/untrusted",
                        "event": {"repository": {"default_branch": "main"}},
                    },
                    "inputs": {"pr_number": ""},
                },
            ),
            "pr-audit-noop-1011",
        )
        self.assertEqual(
            self._eval_gha_concurrency_group(
                group_expr,
                {
                    "github": {
                        "event_name": "workflow_dispatch",
                        "run_id": 1012,
                        "repository": base_repo,
                        "ref": "refs/heads/feature/untrusted",
                        "event": {"repository": {"default_branch": "main"}},
                    },
                    "inputs": {"pr_number": "2394"},
                },
            ),
            "pr-audit-noop-1012",
        )
        self.assertEqual(
            self._eval_gha_concurrency_group(
                group_expr,
                {
                    "github": {
                        "event_name": "pull_request_review",
                        "run_id": 1004,
                        "repository": base_repo,
                        "event": {
                            "pull_request": {
                                "number": 42,
                                "draft": False,
                                "head": {"repo": {"full_name": base_repo}},
                            }
                        },
                    },
                    "inputs": {},
                },
            ),
            "pr-audit-pr-42",
        )
        # Non-qualifying pull_request_review (draft or fork) must not contend with sweep or PR groups.
        self.assertEqual(
            self._eval_gha_concurrency_group(
                group_expr,
                {
                    "github": {
                        "event_name": "pull_request_review",
                        "run_id": 1005,
                        "repository": base_repo,
                        "event": {
                            "pull_request": {
                                "number": 42,
                                "draft": True,
                                "head": {"repo": {"full_name": base_repo}},
                            }
                        },
                    },
                    "inputs": {},
                },
            ),
            "pr-audit-noop-1005",
        )
        self.assertEqual(
            self._eval_gha_concurrency_group(
                group_expr,
                {
                    "github": {
                        "event_name": "pull_request_review",
                        "run_id": 1006,
                        "repository": base_repo,
                        "event": {
                            "pull_request": {
                                "number": 42,
                                "draft": False,
                                "head": {"repo": {"full_name": "contributor/Linkpoint-Android"}},
                            }
                        },
                    },
                    "inputs": {},
                },
            ),
            "pr-audit-noop-1006",
        )
        # Any unexpected/removed event type (such as workflow_run) falls through to a unique per-run noop group.
        self.assertNotIn("workflow_run", group_expr)
        self.assertEqual(
            self._eval_gha_concurrency_group(
                group_expr,
                {
                    "github": {
                        "event_name": "workflow_run",
                        "run_id": 1007,
                        "repository": base_repo,
                        "event": {
                            "workflow_run": {
                                "conclusion": "success",
                                "event": "pull_request",
                                "head_branch": "feature/foo",
                                "pull_requests": [{"number": 77}],
                            }
                        },
                    },
                    "inputs": {},
                },
            ),
            "pr-audit-noop-1007",
        )

        # Checkout pins to default_branch, disables persisted credentials, and fetches full commit history
        # (fetch-depth: 0) for accurate first-parent drift calculation.
        audit_steps = workflow["jobs"]["audit-open-prs"]["steps"]
        checkout_steps = [
            step for step in audit_steps if str(step.get("uses") or "").startswith("actions/checkout@")
        ]
        self.assertEqual(len(checkout_steps), 1, "Expected a single actions/checkout step in pr-audit.yml")
        checkout_with = checkout_steps[0].get("with", {})
        self.assertEqual(checkout_with.get("ref"), "${{ github.event.repository.default_branch }}")
        self.assertEqual(checkout_with.get("fetch-depth"), 0)
        self.assertIs(checkout_with.get("persist-credentials"), False)

    def test_pr_audit_workflow_event_triggers_guards_and_pr_scoping(self) -> None:
        workflow_text = PR_AUDIT_WORKFLOW_PATH.read_text(encoding="utf-8")
        on_block = self._extract_top_level_block(workflow_text, "on")
        on_text = "\n".join(on_block)

        # Never use pull_request_target.
        self.assertNotIn("pull_request_target", on_text)

        # Required triggers: schedule, pull_request_review, workflow_dispatch (workflow_run removed to avoid skipped-run noise).
        self.assertIn("schedule:", on_text)
        self.assertNotIn("workflow_run:", on_text)
        self.assertIn("pull_request_review:", on_text)
        self.assertIn("workflow_dispatch:", on_text)

        self.assertNotIn("- CI", on_text)
        self.assertNotIn("- Sensitive Path Gate", on_text)
        self.assertNotIn("- OpenSim Live Tests", on_text)
        self.assertNotIn("types: [completed]", on_text)
        self.assertIn("types: [submitted]", on_text)
        self.assertIn("recover_stalled:", on_text)

        # Job-level guards for workflow_dispatch and pull_request_review.
        workflow = self._load_workflow_yaml(PR_AUDIT_WORKFLOW_PATH)
        job_if = str(workflow["jobs"]["audit-open-prs"].get("if") or "").strip()
        self.assertIn(
            "github.ref == format('refs/heads/{0}', github.event.repository.default_branch)",
            job_if,
        )
        self.assertEqual(
            self._eval_gha_concurrency_group(
                f"${{{{ {job_if} }}}}",
                {
                    "github": {
                        "event_name": "workflow_dispatch",
                        "ref": "refs/heads/main",
                        "repository": "Kaleaon/Linkpoint-Android",
                        "event": {"repository": {"default_branch": "main"}},
                    }
                },
            ),
            "True",
        )
        self.assertEqual(
            self._eval_gha_concurrency_group(
                f"${{{{ {job_if} }}}}",
                {
                    "github": {
                        "event_name": "workflow_dispatch",
                        "ref": "refs/heads/feature/untrusted",
                        "repository": "Kaleaon/Linkpoint-Android",
                        "event": {"repository": {"default_branch": "main"}},
                    }
                },
            ),
            "False",
        )

        jobs_text = "\n".join(self._extract_top_level_block(workflow_text, "jobs"))
        self.assertIn("INPUT_RECOVER_STALLED: ${{ inputs.recover_stalled }}", jobs_text)
        self.assertIn("--recover-stalled", jobs_text)
        self.assertIn('if [ -z "${BRANCH_UPDATE_TOKEN:-}" ]; then', jobs_text)
        self.assertIn("recover_stalled=true requires", jobs_text)
        self.assertNotIn("workflow_run", jobs_text)
        self.assertIn("!github.event.pull_request.draft", jobs_text)
        self.assertIn(
            "github.event.pull_request.head.repo.full_name == github.repository",
            jobs_text,
        )

        # Event-triggered runs scope to single PR number when available.
        self.assertIn("github.event.pull_request.number", jobs_text)
        self.assertIn('--pr-number "${INPUT_PR_NUMBER}"', jobs_text)

        # Top-level permissions remain read-only while job has write permissions.
        top_perms = "\n".join(self._extract_top_level_block(workflow_text, "permissions"))
        self.assertIn("contents: read", top_perms)
        self.assertNotIn("write", top_perms)
        self.assertIn("contents: write", jobs_text)
        self.assertIn("pull-requests: write", jobs_text)


class DependabotAutoRebaseTest(unittest.TestCase):
    @staticmethod
    def _failing_checks() -> tuple[dict[str, Any], ...]:
        return (
            {
                "__typename": "CheckRun",
                "name": "sensitive-path-gate / Sensitive Path Gate",
                "status": "COMPLETED",
                "conclusion": "SUCCESS",
                "startedAt": "2026-12-18T10:00:00Z",
                "completedAt": "2026-12-18T10:01:00Z",
            },
            {
                "__typename": "CheckRun",
                "name": "verify / Verify Gate",
                "status": "COMPLETED",
                "conclusion": "FAILURE",
                "startedAt": "2026-12-18T10:00:00Z",
                "completedAt": "2026-12-18T10:15:00Z",
            },
            {
                "__typename": "CheckRun",
                "name": "opensim-live / OpenSim Live Gate",
                "status": "COMPLETED",
                "conclusion": "SUCCESS",
                "startedAt": "2026-12-18T10:00:00Z",
                "completedAt": "2026-12-18T10:10:00Z",
            },
        )

    @staticmethod
    def _pending_and_failing_checks() -> tuple[dict[str, Any], ...]:
        return (
            {
                "__typename": "CheckRun",
                "name": "sensitive-path-gate / Sensitive Path Gate",
                "status": "COMPLETED",
                "conclusion": "SUCCESS",
                "startedAt": "2026-12-18T10:00:00Z",
                "completedAt": "2026-12-18T10:01:00Z",
            },
            {
                "__typename": "CheckRun",
                "name": "verify / Verify Gate",
                "status": "COMPLETED",
                "conclusion": "FAILURE",
                "startedAt": "2026-12-18T10:00:00Z",
                "completedAt": "2026-12-18T10:15:00Z",
            },
            {
                "__typename": "CheckRun",
                "name": "opensim-live / OpenSim Live Gate",
                "status": "IN_PROGRESS",
                "conclusion": None,
                "startedAt": "2026-12-18T10:16:00Z",
                "completedAt": None,
            },
        )

    def test_graphql_queries_and_fetch_populate_author_login_and_comment_created_at(self) -> None:
        self.assertIn("author {\n          login\n        }", audit.OPEN_PRS_GRAPHQL_QUERY)
        self.assertIn("createdAt", audit.OPEN_PRS_GRAPHQL_QUERY)
        self.assertIn("createdAt", audit.PR_COMMENTS_PAGE_QUERY)

        class FakeGraphQLClient(audit.GitHubClient):
            def __init__(self) -> None:
                super().__init__(repo="Kaleaon/Linkpoint-Android", token="test-token")

            def graphql(self, query: str, variables: dict[str, Any]) -> dict[str, Any]:
                if query == audit.OPEN_PRS_GRAPHQL_QUERY:
                    return {
                        "repository": {
                            "pullRequests": {
                                "pageInfo": {"hasNextPage": False, "endCursor": None},
                                "nodes": [
                                    {
                                        "id": "PR_1982",
                                        "number": 1982,
                                        "title": "Bump deps",
                                        "url": "https://github.com/Kaleaon/Linkpoint-Android/pull/1982",
                                        "author": {"login": "dependabot"},
                                        "isDraft": False,
                                        "isCrossRepository": False,
                                        "mergeable": "MERGEABLE",
                                        "mergeStateStatus": "BEHIND",
                                        "reviewDecision": "",
                                        "baseRefName": "main",
                                        "baseRefOid": "1" * 40,
                                        "headRefName": "dependabot/gradle/deps",
                                        "headRefOid": "a" * 40,
                                        "autoMergeRequest": None,
                                        "mergeQueueEntry": None,
                                        "labels": {"nodes": []},
                                        "files": {
                                            "pageInfo": {"hasNextPage": False, "endCursor": None},
                                            "nodes": [{"path": "gradle/libs.versions.toml"}],
                                        },
                                        "reviewThreads": {
                                            "pageInfo": {"hasNextPage": False, "endCursor": None},
                                            "nodes": [],
                                        },
                                        "latestReviews": {
                                            "pageInfo": {"hasNextPage": False, "endCursor": None},
                                            "nodes": [],
                                        },
                                        "comments": {
                                            "pageInfo": {"hasNextPage": False, "endCursor": None},
                                            "nodes": [
                                                {
                                                    "id": "IC_1",
                                                    "databaseId": 555,
                                                    "body": audit.render_dependabot_rebase_comment("b" * 40),
                                                    "createdAt": "2026-12-18T12:00:00Z",
                                                    "author": {"login": "github-actions"},
                                                }
                                            ],
                                        },
                                        "commits": {"nodes": []},
                                    }
                                ],
                            }
                        }
                    }
                raise AssertionError(f"Unexpected query: {query}")

            def fetch_compare_behind_by(self, base_ref: str, head_sha: str) -> int | None:
                return 25

        snapshots = FakeGraphQLClient().fetch_open_pull_requests(base_branch="main")
        self.assertEqual(len(snapshots), 1)
        self.assertEqual(snapshots[0].author_login, "dependabot")
        self.assertEqual(len(snapshots[0].comments), 1)
        self.assertEqual(snapshots[0].comments[0].created_at, "2026-12-18T12:00:00Z")

    def test_stale_failing_dependabot_pr_triggers_rebase_comment_for_both_login_forms(self) -> None:
        for login in ("dependabot", "dependabot[bot]"):
            with self.subTest(login=login):
                pr = make_pr(
                    number=1982,
                    author_login=login,
                    behind_by=25,
                    head_ref_oid="deadbeef" * 5,
                    check_contexts=self._failing_checks(),
                    labels=(audit.LABEL_STALE_BRANCH,),
                    comments=(
                        audit.ExistingComment(
                            database_id=10,
                            author_login="github-actions",
                            body=audit.render_triage_comment(
                                audit.classify_pr(
                                    make_pr(
                                        number=1982,
                                        author_login=login,
                                        behind_by=25,
                                        head_ref_oid="deadbeef" * 5,
                                        check_contexts=self._failing_checks(),
                                    ),
                                    required_checks=audit.DEFAULT_REQUIRED_CHECKS,
                                    sensitive_policy={},
                                ),
                                make_pr(number=1982, behind_by=25),
                            ),
                        ),
                    ),
                )
                client = RecordingClient()
                results = audit.audit_pull_requests(
                    client=client,
                    pull_requests=(pr,),
                    required_checks=audit.DEFAULT_REQUIRED_CHECKS,
                    merge_method="MERGE",
                    sensitive_policy={},
                    now=datetime(2026, 12, 19, 12, 0, tzinfo=timezone.utc),
                    dependabot_rebase_client=client,
                )
                self.assertTrue(results[0]["dependabot_rebase"])
                rebase_calls = [
                    call
                    for call in client.calls
                    if call[0] == "create_comment" and "@dependabot rebase" in call[2]
                ]
                self.assertEqual(len(rebase_calls), 1)
                self.assertEqual(rebase_calls[0][1], 1982)
                self.assertIn(audit.format_dependabot_rebase_marker("deadbeef" * 5), rebase_calls[0][2])
                self.assertNotIn(audit.COMMENT_MARKER, rebase_calls[0][2])

    def test_ineligible_prs_do_not_trigger_branch_refresh(self) -> None:
        active_non_required_checks = make_passing_checks() + (
            {
                "__typename": "CheckRun",
                "name": "Optional Lint",
                "status": "IN_PROGRESS",
                "conclusion": None,
                "startedAt": "2026-12-19T11:55:00Z",
                "completedAt": None,
            },
        )
        cases = (
            ("draft PR", {"author_login": "octocat", "is_draft": True, "behind_by": 30, "check_contexts": make_passing_checks()}),
            ("fork PR", {"author_login": "octocat", "is_cross_repository": True, "behind_by": 30, "check_contexts": make_passing_checks()}),
            ("not stale", {"author_login": "octocat", "behind_by": 5, "check_contexts": self._failing_checks()}),
            ("unknown mergeable", {"author_login": "octocat", "behind_by": 30, "mergeable": "UNKNOWN", "check_contexts": make_passing_checks()}),
            (
                "merge conflict without failing checks",
                {
                    "author_login": "octocat",
                    "behind_by": 30,
                    "mergeable": "CONFLICTING",
                    "merge_state_status": "DIRTY",
                    "check_contexts": make_passing_checks(),
                },
            ),
            (
                "pending required checks present",
                {"author_login": "octocat", "behind_by": 30, "check_contexts": self._pending_and_failing_checks()},
            ),
            (
                "active non-required check running",
                {"author_login": "octocat", "behind_by": 30, "check_contexts": active_non_required_checks},
            ),
            (
                "already in merge queue",
                {"author_login": "octocat", "behind_by": 30, "in_merge_queue": True, "check_contexts": self._failing_checks()},
            ),
            (
                "truncated check contexts",
                {"author_login": "octocat", "behind_by": 30, "check_contexts_complete": False, "check_contexts": self._failing_checks()},
            ),
            (
                "ready for immediate direct merge",
                {"author_login": "octocat", "behind_by": 30, "merge_state_status": "CLEAN", "check_contexts": make_passing_checks()},
            ),
        )
        for label, overrides in cases:
            with self.subTest(case=label):
                pr = make_pr(number=2001, **overrides)
                decision = audit.classify_pr(
                    pr,
                    required_checks=audit.DEFAULT_REQUIRED_CHECKS,
                    sensitive_policy={},
                )
                plan = audit.plan_actions(
                    pr,
                    decision,
                    now=datetime(2026, 12, 19, 12, 0, tzinfo=timezone.utc),
                )
                self.assertFalse(plan.request_branch_update)
                self.assertFalse(plan.request_dependabot_rebase)
                self.assertEqual(plan.branch_update_method, "none")
                self.assertIsNone(plan.dependabot_rebase_comment_body)

    def test_eligible_stale_non_dependabot_prs_trigger_update_branch_with_durable_marker(self) -> None:
        now = datetime(2026, 12, 21, 12, 0, tzinfo=timezone.utc)
        head_sha = "f" * 40
        for label, author_login, check_contexts in (
            ("human passing checks", "octocat", make_passing_checks()),
            ("agent failing checks", "app/google-labs-stitch", self._failing_checks()),
            ("empty author passing checks", "", make_passing_checks()),
        ):
            with self.subTest(case=label):
                pr = make_pr(
                    number=2681,
                    author_login=author_login,
                    behind_by=340,
                    head_ref_oid=head_sha,
                    mergeable="MERGEABLE",
                    merge_state_status="BEHIND",
                    check_contexts=check_contexts,
                )
                client = RecordingClient()
                branch_client = RecordingClient()
                results = audit.audit_pull_requests(
                    client=client,
                    pull_requests=(pr,),
                    required_checks=audit.DEFAULT_REQUIRED_CHECKS,
                    merge_method="MERGE",
                    sensitive_policy={},
                    now=now,
                    branch_update_client=branch_client,
                )
                self.assertTrue(results[0]["branch_updated"])
                self.assertFalse(results[0]["dependabot_rebase"])
                self.assertEqual([c for c in client.calls if c[0] == "update_branch"], [])
                self.assertEqual(
                    [c for c in branch_client.calls if c[0] == "update_branch"],
                    [("update_branch", 2681, head_sha)],
                )
                triage_comments = [
                    c[2]
                    for c in client.calls
                    if c[0] == "create_comment" and audit.COMMENT_MARKER in c[2]
                ]
                self.assertEqual(len(triage_comments), 1)
                expected_marker = audit.format_branch_update_marker(head_sha, now)
                self.assertIn(expected_marker, triage_comments[0])
                self.assertTrue(
                    any("update branch via update-branch API" in a for a in results[0]["actions"])
                )

    def test_branch_update_durable_marker_enforces_cooldown_and_avoids_comment_churn(self) -> None:
        t0 = datetime(2026, 12, 21, 12, 0, tzinfo=timezone.utc)
        sha1 = "a" * 40
        sha2 = "b" * 40

        # Sweep 1: triggers update_branch and persists marker on managed triage comment.
        pr1 = make_pr(
            number=2681,
            author_login="octocat",
            behind_by=40,
            head_ref_oid=sha1,
            check_contexts=self._failing_checks(),
        )
        client1 = RecordingClient()
        branch_client1 = RecordingClient()
        results1 = audit.audit_pull_requests(
            client=client1,
            pull_requests=(pr1,),
            required_checks=audit.DEFAULT_REQUIRED_CHECKS,
            merge_method="MERGE",
            sensitive_policy={},
            now=t0,
            branch_update_client=branch_client1,
        )
        self.assertTrue(results1[0]["branch_updated"])
        persisted_body = next(c[2] for c in client1.calls if c[0] == "create_comment")
        self.assertIn(audit.format_branch_update_marker(sha1, t0), persisted_body)

        # Sweep 2 (2 hours later, new head SHA, still stale): suppressed by 6h cooldown and zero comment churn.
        t_within = datetime(2026, 12, 21, 14, 0, tzinfo=timezone.utc)
        pr2 = make_pr(
            number=2681,
            author_login="octocat",
            behind_by=45,
            head_ref_oid=sha2,
            labels=(audit.LABEL_STALE_BRANCH,),
            check_contexts=self._failing_checks(),
            comments=(
                audit.ExistingComment(
                    database_id=701,
                    author_login="github-actions[bot]",
                    created_at="2026-12-20T00:00:00Z",  # older comment creation time; marker ts governs cooldown
                    body=persisted_body,
                ),
            ),
        )
        client2 = RecordingClient()
        branch_client2 = RecordingClient()
        results2 = audit.audit_pull_requests(
            client=client2,
            pull_requests=(pr2,),
            required_checks=audit.DEFAULT_REQUIRED_CHECKS,
            merge_method="MERGE",
            sensitive_policy={},
            now=t_within,
            branch_update_client=branch_client2,
        )
        self.assertFalse(results2[0]["branch_updated"])
        self.assertEqual(client2.calls, [])
        self.assertEqual(branch_client2.calls, [])

        # Sweep 3 (6 hours 1 minute later, new head SHA): cooldown expired -> updates branch and marker.
        t_expired = datetime(2026, 12, 21, 18, 1, tzinfo=timezone.utc)
        client3 = RecordingClient()
        branch_client3 = RecordingClient()
        results3 = audit.audit_pull_requests(
            client=client3,
            pull_requests=(pr2,),
            required_checks=audit.DEFAULT_REQUIRED_CHECKS,
            merge_method="MERGE",
            sensitive_policy={},
            now=t_expired,
            branch_update_client=branch_client3,
        )
        self.assertTrue(results3[0]["branch_updated"])
        self.assertEqual([c for c in client3.calls if c[0] == "update_branch"], [])
        self.assertEqual(
            [c for c in branch_client3.calls if c[0] == "update_branch"],
            [("update_branch", 2681, sha2)],
        )
        updated_comments = [c for c in client3.calls if c[0] == "update_comment"]
        self.assertEqual(len(updated_comments), 1)
        self.assertIn(audit.format_branch_update_marker(sha2, t_expired), updated_comments[0][2])
        self.assertNotIn(audit.format_branch_update_marker(sha1, t0), updated_comments[0][2])

        # External user spoofing the branch-update marker does NOT suppress refresh.
        pr_spoofed = make_pr(
            number=2682,
            author_login="octocat",
            behind_by=45,
            head_ref_oid=sha1,
            check_contexts=self._failing_checks(),
            comments=(
                audit.ExistingComment(
                    database_id=702,
                    author_login="external-user",
                    created_at="2026-12-21T11:55:00Z",
                    body=audit.format_branch_update_marker(sha1, t0),
                ),
            ),
        )
        decision_spoofed = audit.classify_pr(
            pr_spoofed,
            required_checks=audit.DEFAULT_REQUIRED_CHECKS,
            sensitive_policy={},
        )
        plan_spoofed = audit.plan_actions(pr_spoofed, decision_spoofed, now=t_within)
        self.assertTrue(plan_spoofed.request_branch_update)
        self.assertEqual(plan_spoofed.branch_update_method, "update-branch")

    def test_generalized_per_run_cap_cli_flags_and_non_fatal_http_errors(self) -> None:
        args = audit.parse_args(["--max-branch-updates", "4", "--branch-update-cooldown-hours", "8.5"])
        self.assertEqual(args.max_branch_updates, 4)
        self.assertEqual(args.max_dependabot_rebases, 4)
        self.assertEqual(args.branch_update_cooldown_hours, 8.5)
        self.assertEqual(args.dependabot_rebase_cooldown_hours, 8.5)

        class FlakyNonDependabotClient(RecordingClient):
            def update_branch(self, pr_number: int, expected_head_sha: str) -> None:
                if pr_number == 2701:
                    raise RuntimeError(
                        "GitHub API PUT /pulls/2701/update-branch failed (409): head SHA mismatch"
                    )
                super().update_branch(pr_number, expected_head_sha)

        prs = (
            make_pr(number=2701, author_login="octocat", behind_by=50, head_ref_oid="1" * 40, check_contexts=make_passing_checks()),
            make_pr(number=2702, author_login="alice", behind_by=60, head_ref_oid="2" * 40, check_contexts=make_passing_checks()),
            make_pr(number=2703, author_login="dependabot[bot]", behind_by=70, head_ref_oid="3" * 40, check_contexts=self._failing_checks()),
            make_pr(number=2704, author_login="bob", behind_by=80, head_ref_oid="4" * 40, check_contexts=make_passing_checks()),
        )
        client = RecordingClient()
        branch_client = FlakyNonDependabotClient()
        stderr_buf = io.StringIO()
        with redirect_stderr(stderr_buf):
            results = audit.audit_pull_requests(
                client=client,
                pull_requests=prs,
                required_checks=audit.DEFAULT_REQUIRED_CHECKS,
                merge_method="MERGE",
                sensitive_policy={},
                max_branch_updates=2,
                now=datetime(2026, 12, 21, 12, 0, tzinfo=timezone.utc),
                branch_update_client=branch_client,
            )
        # #2701 failed with 409 (non-fatal, does not consume cap, no branch-update marker written).
        # Passing PRs #2702 and #2704 consume cap of 2 ahead of failing PR #2703.
        self.assertEqual([r["branch_updated"] for r in results], [False, True, False, True])
        self.assertEqual([r["dependabot_rebase"] for r in results], [False, False, False, False])
        self.assertEqual([c for c in client.calls if c[0] == "update_branch"], [])
        self.assertEqual(
            [c for c in branch_client.calls if c[0] == "update_branch"],
            [("update_branch", 2702, "2" * 40), ("update_branch", 2704, "4" * 40)],
        )
        pr2701_comments = [
            c[2] for c in client.calls if c[0] == "create_comment" and c[1] == 2701
        ]
        self.assertEqual(len(pr2701_comments), 1)
        self.assertNotIn(audit.BRANCH_UPDATE_MARKER_PREFIX, pr2701_comments[0])

    def test_dependabot_rebase_token_preserves_comment_fallback_while_updating_non_dependabot_prs(self) -> None:
        dep_pr = make_pr(
            number=2801,
            author_login="dependabot[bot]",
            behind_by=40,
            head_ref_oid="a" * 40,
            check_contexts=self._failing_checks(),
        )
        human_pr = make_pr(
            number=2802,
            author_login="octocat",
            behind_by=40,
            head_ref_oid="b" * 40,
            check_contexts=make_passing_checks(),
        )
        default_client = RecordingClient()
        rebase_client = RecordingClient()
        branch_client = RecordingClient()
        results = audit.audit_pull_requests(
            client=default_client,
            pull_requests=(dep_pr, human_pr),
            required_checks=audit.DEFAULT_REQUIRED_CHECKS,
            merge_method="MERGE",
            sensitive_policy={},
            now=datetime(2026, 12, 21, 12, 0, tzinfo=timezone.utc),
            dependabot_rebase_client=rebase_client,
            branch_update_client=branch_client,
        )
        self.assertEqual([r["branch_updated"] for r in results], [True, True])
        self.assertEqual([r["dependabot_rebase"] for r in results], [True, False])
        self.assertEqual(len(rebase_client.calls), 1)
        self.assertEqual(rebase_client.calls[0][1], 2801)
        self.assertIn("@dependabot rebase", rebase_client.calls[0][2])
        self.assertEqual(branch_client.calls, [("update_branch", 2802, "b" * 40)])
        self.assertEqual([c for c in default_client.calls if c[0] == "update_branch"], [])

    def test_duplicate_sha_suppression_ignores_non_bot_markers(self) -> None:
        head_sha = "c" * 40
        now = datetime(2026, 12, 19, 12, 0, tzinfo=timezone.utc)

        # Bot comment with matching head SHA suppresses duplicate rebase comment.
        pr_with_bot_marker = make_pr(
            number=1904,
            author_login="dependabot",
            behind_by=25,
            head_ref_oid=head_sha,
            check_contexts=self._failing_checks(),
            comments=(
                audit.ExistingComment(
                    database_id=101,
                    author_login="github-actions[bot]",
                    created_at="2026-12-18T00:00:00Z",
                    body=audit.render_dependabot_rebase_comment(head_sha),
                ),
            ),
        )
        decision = audit.classify_pr(
            pr_with_bot_marker,
            required_checks=audit.DEFAULT_REQUIRED_CHECKS,
            sensitive_policy={},
        )
        plan = audit.plan_actions(pr_with_bot_marker, decision, now=now)
        self.assertFalse(plan.request_dependabot_rebase)

        # External user comment containing the marker does NOT suppress rebase.
        pr_with_user_marker = make_pr(
            number=1904,
            author_login="dependabot",
            behind_by=25,
            head_ref_oid=head_sha,
            check_contexts=self._failing_checks(),
            comments=(
                audit.ExistingComment(
                    database_id=102,
                    author_login="external-user",
                    created_at="2026-12-19T11:55:00Z",
                    body=audit.render_dependabot_rebase_comment(head_sha),
                ),
            ),
        )
        plan2 = audit.plan_actions(pr_with_user_marker, decision, now=now)
        self.assertTrue(plan2.request_dependabot_rebase)

    def test_cooldown_throttling_and_expiration(self) -> None:
        now = datetime(2026, 12, 19, 12, 0, tzinfo=timezone.utc)
        old_sha = "1" * 40
        new_sha = "2" * 40

        # 3 hours ago (< 6h default cooldown) -> suppressed even for a new head SHA.
        pr_recent = make_pr(
            number=1905,
            author_login="dependabot",
            behind_by=25,
            head_ref_oid=new_sha,
            check_contexts=self._failing_checks(),
            comments=(
                audit.ExistingComment(
                    database_id=201,
                    author_login="github-actions",
                    created_at="2026-12-19T09:00:00Z",
                    body=audit.render_dependabot_rebase_comment(old_sha),
                ),
            ),
        )
        decision = audit.classify_pr(
            pr_recent,
            required_checks=audit.DEFAULT_REQUIRED_CHECKS,
            sensitive_policy={},
        )
        plan_throttled = audit.plan_actions(pr_recent, decision, now=now, rebase_cooldown_hours=6.0)
        self.assertFalse(plan_throttled.request_dependabot_rebase)

        # 6 hours and 1 minute ago (>= 6h cooldown) -> allowed for a new head SHA.
        pr_expired = make_pr(
            number=1905,
            author_login="dependabot",
            behind_by=25,
            head_ref_oid=new_sha,
            check_contexts=self._failing_checks(),
            comments=(
                audit.ExistingComment(
                    database_id=202,
                    author_login="github-actions",
                    created_at="2026-12-19T05:59:00Z",
                    body=audit.render_dependabot_rebase_comment(old_sha),
                ),
            ),
        )
        plan_allowed = audit.plan_actions(pr_expired, decision, now=now, rebase_cooldown_hours=6.0)
        self.assertTrue(plan_allowed.request_dependabot_rebase)

    def test_per_run_cap_and_cli_flags(self) -> None:
        args = audit.parse_args(["--max-dependabot-rebases", "3", "--dependabot-rebase-cooldown-hours", "12"])
        self.assertEqual(args.max_dependabot_rebases, 3)
        self.assertEqual(args.dependabot_rebase_cooldown_hours, 12.0)

        default_args = audit.parse_args([])
        self.assertEqual(default_args.max_dependabot_rebases, audit.DEFAULT_MAX_DEPENDABOT_REBASES_PER_RUN)
        self.assertEqual(default_args.dependabot_rebase_cooldown_hours, audit.DEFAULT_DEPENDABOT_REBASE_COOLDOWN_HOURS)

        prs = tuple(
            make_pr(
                number=1900 + i,
                author_login="dependabot",
                behind_by=25,
                head_ref_oid=f"{i}" * 40,
                check_contexts=self._failing_checks(),
            )
            for i in range(1, 4)
        )
        client = RecordingClient()
        results = audit.audit_pull_requests(
            client=client,
            pull_requests=prs,
            required_checks=audit.DEFAULT_REQUIRED_CHECKS,
            merge_method="MERGE",
            sensitive_policy={},
            max_dependabot_rebases=2,
            now=datetime(2026, 12, 19, 12, 0, tzinfo=timezone.utc),
            dependabot_rebase_client=client,
        )
        self.assertEqual([r["dependabot_rebase"] for r in results], [True, True, False])
        rebase_calls = [
            call for call in client.calls if call[0] == "create_comment" and "@dependabot rebase" in call[2]
        ]
        self.assertEqual([call[1] for call in rebase_calls], [1901, 1902])

    def test_dry_run_logs_rebase_without_posting_and_respects_cap(self) -> None:
        prs = tuple(
            make_pr(
                number=1910 + i,
                author_login="dependabot",
                behind_by=30,
                head_ref_oid=f"{i}" * 40,
                check_contexts=self._failing_checks(),
            )
            for i in range(1, 4)
        )
        client = RecordingClient()
        results = audit.audit_pull_requests(
            client=client,
            pull_requests=prs,
            required_checks=audit.DEFAULT_REQUIRED_CHECKS,
            merge_method="MERGE",
            dry_run=True,
            sensitive_policy={},
            max_dependabot_rebases=2,
            now=datetime(2026, 12, 19, 12, 0, tzinfo=timezone.utc),
            dependabot_rebase_client=client,
        )
        self.assertEqual(client.calls, [])
        self.assertEqual([r["dependabot_rebase"] for r in results], [True, True, False])
        self.assertTrue(any("[dry-run] post @dependabot rebase comment" in a for a in results[0]["actions"]))
        self.assertTrue(any("[dry-run] post @dependabot rebase comment" in a for a in results[1]["actions"]))
        self.assertFalse(any("@dependabot rebase" in a for a in results[2]["actions"]))

    def test_create_comment_http_403_and_422_warns_and_continues_remaining_prs(self) -> None:
        for code in (403, 422):
            with self.subTest(http_code=code):
                class FlakyRebaseClient(RecordingClient):
                    def create_comment(self, pr_number: int, body: str) -> None:
                        if pr_number == 1920 and "@dependabot rebase" in body:
                            raise RuntimeError(
                                f"GitHub API POST /issues/1920/comments failed ({code}): cannot comment"
                            )
                        super().create_comment(pr_number, body)

                pr1 = make_pr(
                    number=1920,
                    author_login="dependabot",
                    behind_by=25,
                    head_ref_oid="a" * 40,
                    check_contexts=self._failing_checks(),
                )
                pr2 = make_pr(
                    number=1921,
                    author_login="dependabot",
                    behind_by=25,
                    head_ref_oid="b" * 40,
                    check_contexts=self._failing_checks(),
                )
                client = FlakyRebaseClient()
                stderr_buf = io.StringIO()
                with redirect_stderr(stderr_buf):
                    results = audit.audit_pull_requests(
                        client=client,
                        pull_requests=(pr1, pr2),
                        required_checks=audit.DEFAULT_REQUIRED_CHECKS,
                        merge_method="MERGE",
                        sensitive_policy={},
                        max_dependabot_rebases=1,
                        now=datetime(2026, 12, 19, 12, 0, tzinfo=timezone.utc),
                        dependabot_rebase_client=client,
                    )
                self.assertIsNone(results[0]["error"])
                self.assertFalse(results[0]["dependabot_rebase"])
                self.assertIn(f"HTTP {code}", stderr_buf.getvalue())
                self.assertTrue(
                    any(f"warning: failed to post Dependabot rebase comment (HTTP {code})" in a for a in results[0]["actions"])
                )
                # Failed PR does not abort or consume cap, so PR #1921 still gets rebased.
                self.assertTrue(results[1]["dependabot_rebase"])
                rebase_calls = [
                    c for c in client.calls if c[0] == "create_comment" and "@dependabot rebase" in c[2]
                ]
                self.assertEqual([c[1] for c in rebase_calls], [1921])

    def test_github_client_update_branch_sends_put_request_with_expected_head_sha(self) -> None:
        captured: list[tuple[str, str, dict[str, Any] | None]] = []

        class FakeRestClient(audit.GitHubClient):
            def _request_json(
                self,
                method: str,
                url: str,
                payload: dict[str, Any] | None = None,
            ) -> Any:
                captured.append((method, url, payload))
                return {"message": "Updating pull request branch."}

        client = FakeRestClient(repo="Kaleaon/Linkpoint-Android", token="test-token")
        head_sha = "180be98728638a3779d1a8604fa151934fd3b924"
        client.update_branch(2136, head_sha)
        self.assertEqual(
            captured,
            [
                (
                    "PUT",
                    "https://api.github.com/repos/Kaleaon/Linkpoint-Android/pulls/2136/update-branch",
                    {"expected_head_sha": head_sha},
                )
            ],
        )

    def test_default_token_skips_update_branch_and_dedicated_branch_token_updates_dependabot_pr(self) -> None:
        head_sha = "deadbeef" * 5
        now = datetime(2026, 12, 20, 12, 0, tzinfo=timezone.utc)
        pr = make_pr(
            number=2136,
            author_login="dependabot[bot]",
            behind_by=180,
            head_ref_oid=head_sha,
            mergeable="MERGEABLE",
            merge_state_status="BEHIND",
            check_contexts=self._failing_checks(),
        )
        decision = audit.classify_pr(
            pr,
            required_checks=audit.DEFAULT_REQUIRED_CHECKS,
            sensitive_policy={},
        )
        # Ordinary stale PRs short-circuit at planning time when no dedicated branch token is configured.
        self.assertFalse(
            audit.should_update_stale_branch(
                pr,
                decision,
                now=now,
                branch_update_client_configured=False,
            )
        )
        plan_no_token = audit.plan_actions(
            pr,
            decision,
            now=now,
            branch_update_client_configured=False,
        )
        self.assertFalse(plan_no_token.request_branch_update)
        self.assertEqual(plan_no_token.branch_update_method, "none")

        # Without BRANCH_UPDATE_TOKEN (branch_update_client=None): fail closed, zero update_branch calls,
        # single summary stderr warning, and no per-PR skip action noise.
        default_client = RecordingClient()
        stderr_buf = io.StringIO()
        with redirect_stderr(stderr_buf):
            results_no_token = audit.audit_pull_requests(
                client=default_client,
                pull_requests=(pr,),
                required_checks=audit.DEFAULT_REQUIRED_CHECKS,
                merge_method="MERGE",
                sensitive_policy={},
                now=now,
            )
        self.assertFalse(results_no_token[0]["branch_updated"])
        self.assertFalse(results_no_token[0]["dependabot_rebase"])
        self.assertEqual([c for c in default_client.calls if c[0] == "update_branch"], [])
        self.assertEqual(stderr_buf.getvalue().count("BRANCH_UPDATE_TOKEN is unset"), 1)
        self.assertFalse(
            any("BRANCH_UPDATE_TOKEN is unset" in a for a in results_no_token[0]["actions"])
        )
        self.assertFalse(
            any("skipped update" in a for a in results_no_token[0]["actions"])
        )
        triage_comments_no_token = [
            c[2] for c in default_client.calls if c[0] == "create_comment" and audit.COMMENT_MARKER in c[2]
        ]
        self.assertEqual(len(triage_comments_no_token), 1)
        self.assertNotIn(audit.BRANCH_UPDATE_MARKER_PREFIX, triage_comments_no_token[0])

        # With BRANCH_UPDATE_TOKEN configured: uses only branch_update_client.
        client = RecordingClient()
        branch_client = RecordingClient()
        results = audit.audit_pull_requests(
            client=client,
            pull_requests=(pr,),
            required_checks=audit.DEFAULT_REQUIRED_CHECKS,
            merge_method="MERGE",
            sensitive_policy={},
            now=now,
            branch_update_client=branch_client,
        )
        self.assertTrue(results[0]["dependabot_rebase"])
        self.assertEqual([c for c in client.calls if c[0] == "update_branch"], [])
        update_calls = [c for c in branch_client.calls if c[0] == "update_branch"]
        self.assertEqual(update_calls, [("update_branch", 2136, head_sha)])
        rebase_comment_calls = [
            c for c in client.calls if c[0] == "create_comment" and "@dependabot rebase" in c[2]
        ]
        self.assertEqual(rebase_comment_calls, [])
        self.assertTrue(
            any("update Dependabot branch via update-branch API" in a for a in results[0]["actions"])
        )

    def test_unset_branch_update_token_short_circuits_multi_pr_sweep_with_single_warning(self) -> None:
        now = datetime(2026, 12, 23, 10, 51, tzinfo=timezone.utc)
        prs = (
            make_pr(
                number=3201,
                author_login="octocat",
                behind_by=45,
                head_ref_oid="1" * 40,
                mergeable="MERGEABLE",
                merge_state_status="BEHIND",
                check_contexts=self._failing_checks(),
            ),
            make_pr(
                number=3202,
                author_login="dependabot[bot]",
                behind_by=120,
                head_ref_oid="2" * 40,
                mergeable="MERGEABLE",
                merge_state_status="BEHIND",
                check_contexts=self._failing_checks(),
            ),
            make_pr(
                number=3203,
                author_login="contributor",
                behind_by=202,
                head_ref_oid="3" * 40,
                mergeable="MERGEABLE",
                merge_state_status="BEHIND",
                check_contexts=self._failing_checks(),
            ),
        )
        client = RecordingClient()
        stderr_buf = io.StringIO()
        with redirect_stderr(stderr_buf):
            results = audit.audit_pull_requests(
                client=client,
                pull_requests=prs,
                required_checks=audit.DEFAULT_REQUIRED_CHECKS,
                merge_method="MERGE",
                sensitive_policy={},
                max_branch_updates=2,
                now=now,
                branch_update_client=None,
            )

        self.assertEqual(len(results), 3)
        self.assertEqual([c for c in client.calls if c[0] == "update_branch"], [])
        self.assertEqual(stderr_buf.getvalue().count("BRANCH_UPDATE_TOKEN is unset"), 1)
        for item in results:
            self.assertFalse(item["branch_updated"])
            self.assertIn(audit.LABEL_STALE_BRANCH, item["desired_labels"])
            self.assertFalse(any("BRANCH_UPDATE_TOKEN is unset" in a for a in item["actions"]))
            self.assertFalse(any("skipped update" in a for a in item["actions"]))

        # Direct callers of apply_actions with branch_update_client=None still fail closed.
        direct_decision = audit.classify_pr(
            prs[0],
            required_checks=audit.DEFAULT_REQUIRED_CHECKS,
            sensitive_policy={},
        )
        direct_plan = audit.plan_actions(
            prs[0],
            direct_decision,
            now=now,
            branch_update_client_configured=True,
        )
        self.assertTrue(direct_plan.request_branch_update)
        direct_client = RecordingClient()
        direct_stderr = io.StringIO()
        with redirect_stderr(direct_stderr):
            direct_actions = audit.apply_actions(
                client=direct_client,
                pr=prs[0],
                plan=direct_plan,
                merge_method="MERGE",
                branch_update_client=None,
            )
        self.assertEqual([c for c in direct_client.calls if c[0] == "update_branch"], [])
        self.assertIn("BRANCH_UPDATE_TOKEN is unset", direct_stderr.getvalue())
        self.assertTrue(any("BRANCH_UPDATE_TOKEN is unset" in a for a in direct_actions))

    def test_update_branch_skipped_for_conflicting_dependabot_prs_but_dedicated_token_can_comment(self) -> None:
        for field, value in (("mergeable", "CONFLICTING"), ("merge_state_status", "DIRTY")):
            with self.subTest(conflict_field=field, conflict_value=value):
                pr = make_pr(
                    number=2137,
                    author_login="dependabot[bot]",
                    behind_by=30,
                    head_ref_oid="c" * 40,
                    check_contexts=self._failing_checks(),
                    **{field: value},
                )
                default_client = RecordingClient()
                results_default = audit.audit_pull_requests(
                    client=default_client,
                    pull_requests=(pr,),
                    required_checks=audit.DEFAULT_REQUIRED_CHECKS,
                    merge_method="MERGE",
                    sensitive_policy={},
                    now=datetime(2026, 12, 20, 12, 0, tzinfo=timezone.utc),
                )
                self.assertFalse(results_default[0]["dependabot_rebase"])
                self.assertEqual([c for c in default_client.calls if c[0] == "update_branch"], [])
                self.assertEqual(
                    [
                        c
                        for c in default_client.calls
                        if c[0] == "create_comment"
                        and audit.DEPENDABOT_REBASE_MARKER_PREFIX in c[2]
                    ],
                    [],
                )
                triage_comments = [
                    c[2]
                    for c in default_client.calls
                    if c[0] == "create_comment" and audit.COMMENT_MARKER in c[2]
                ]
                self.assertEqual(len(triage_comments), 1)
                self.assertIn("Automatic `update-branch` cannot update this Dependabot PR while merge conflicts exist.", triage_comments[0])

                # With a dedicated rebase token client, @dependabot rebase is still allowed.
                rebase_client = RecordingClient()
                results_dedicated = audit.audit_pull_requests(
                    client=RecordingClient(),
                    pull_requests=(pr,),
                    required_checks=audit.DEFAULT_REQUIRED_CHECKS,
                    merge_method="MERGE",
                    sensitive_policy={},
                    now=datetime(2026, 12, 20, 12, 0, tzinfo=timezone.utc),
                    dependabot_rebase_client=rebase_client,
                )
                self.assertTrue(results_dedicated[0]["dependabot_rebase"])
                self.assertEqual(len(rebase_client.calls), 1)
                self.assertEqual(rebase_client.calls[0][0], "create_comment")
                self.assertIn("@dependabot rebase", rebase_client.calls[0][2])

    def test_update_branch_http_403_409_422_warns_skips_and_continues_remaining_prs(self) -> None:
        for code in (403, 409, 422):
            with self.subTest(http_code=code):
                class FlakyUpdateBranchClient(RecordingClient):
                    def update_branch(self, pr_number: int, expected_head_sha: str) -> None:
                        if pr_number == 2140:
                            raise RuntimeError(
                                f"GitHub API PUT /pulls/2140/update-branch failed ({code}): cannot update"
                            )
                        super().update_branch(pr_number, expected_head_sha)

                pr1 = make_pr(
                    number=2140,
                    author_login="dependabot",
                    behind_by=25,
                    head_ref_oid="a" * 40,
                    check_contexts=self._failing_checks(),
                )
                pr2 = make_pr(
                    number=2141,
                    author_login="dependabot",
                    behind_by=25,
                    head_ref_oid="b" * 40,
                    check_contexts=self._failing_checks(),
                )
                client = RecordingClient()
                branch_client = FlakyUpdateBranchClient()
                stderr_buf = io.StringIO()
                with redirect_stderr(stderr_buf):
                    results = audit.audit_pull_requests(
                        client=client,
                        pull_requests=(pr1, pr2),
                        required_checks=audit.DEFAULT_REQUIRED_CHECKS,
                        merge_method="MERGE",
                        sensitive_policy={},
                        max_dependabot_rebases=1,
                        now=datetime(2026, 12, 20, 12, 0, tzinfo=timezone.utc),
                        branch_update_client=branch_client,
                    )
                self.assertIsNone(results[0]["error"])
                self.assertFalse(results[0]["dependabot_rebase"])
                self.assertIn(f"HTTP {code}", stderr_buf.getvalue())
                self.assertTrue(
                    any(
                        f"warning: failed to update Dependabot branch (HTTP {code})" in a
                        for a in results[0]["actions"]
                    )
                )
                # Failed PR does not abort or consume cap, so PR #2141 still gets updated.
                self.assertTrue(results[1]["dependabot_rebase"])
                self.assertEqual([c for c in client.calls if c[0] == "update_branch"], [])
                self.assertEqual(
                    [c for c in branch_client.calls if c[0] == "update_branch"],
                    [("update_branch", 2141, "b" * 40)],
                )

    def test_dedicated_rebase_client_routes_only_dependabot_rebase_comments(self) -> None:
        head_sha = "d" * 40
        pr = make_pr(
            number=2150,
            author_login="dependabot[bot]",
            behind_by=40,
            head_ref_oid=head_sha,
            check_contexts=self._failing_checks(),
        )
        default_client = RecordingClient()
        rebase_client = RecordingClient()
        results = audit.audit_pull_requests(
            client=default_client,
            pull_requests=(pr,),
            required_checks=audit.DEFAULT_REQUIRED_CHECKS,
            merge_method="MERGE",
            sensitive_policy={},
            now=datetime(2026, 12, 20, 12, 0, tzinfo=timezone.utc),
            dependabot_rebase_client=rebase_client,
        )
        self.assertTrue(results[0]["dependabot_rebase"])
        # Default client handles labels and triage comment, never update_branch or @dependabot rebase.
        self.assertEqual([c for c in default_client.calls if c[0] == "update_branch"], [])
        self.assertEqual(
            [c for c in default_client.calls if c[0] == "create_comment" and "@dependabot rebase" in c[2]],
            [],
        )
        self.assertTrue(
            any(c[0] == "create_comment" and audit.COMMENT_MARKER in c[2] for c in default_client.calls)
        )
        # Dedicated rebase client posts only @dependabot rebase.
        self.assertEqual(len(rebase_client.calls), 1)
        self.assertEqual(rebase_client.calls[0][0], "create_comment")
        self.assertEqual(rebase_client.calls[0][1], 2150)
        self.assertIn("@dependabot rebase", rebase_client.calls[0][2])
        self.assertIn(audit.format_dependabot_rebase_marker(head_sha), rebase_client.calls[0][2])

    def test_main_wires_optional_dependabot_rebase_token_env_var(self) -> None:
        created_clients: list[tuple[str, str]] = []
        captured_rebase_clients: list[Any] = []

        class StubGitHubClient:
            def __init__(self, repo: str, token: str, api_base: str = "https://api.github.com") -> None:
                self.repo = repo
                self.token = token
                created_clients.append((repo, token))

            def fetch_open_pull_requests(
                self,
                base_branch: str,
                pr_number: int | None = None,
                skip_compare: bool = False,
            ) -> list[Any]:
                return []

        def fake_audit_pull_requests(**kwargs: Any) -> list[dict[str, Any]]:
            captured_rebase_clients.append(kwargs.get("dependabot_rebase_client"))
            return []

        base_argv = [
            "--repo",
            "Kaleaon/Linkpoint-Android",
            "--ruleset",
            str(RULESET_PATH),
            "--sensitive-paths",
            str(SENSITIVE_PATHS_FILE),
        ]

        # Empty / unset DEPENDABOT_REBASE_TOKEN -> dependabot_rebase_client is None.
        with (
            mock.patch.dict(
                "os.environ",
                {"GH_TOKEN": "default-gh-token", "DEPENDABOT_REBASE_TOKEN": "   "},
                clear=True,
            ),
            mock.patch.object(audit, "GitHubClient", StubGitHubClient),
            mock.patch.object(audit, "audit_pull_requests", side_effect=fake_audit_pull_requests),
            contextlib.redirect_stdout(io.StringIO()),
        ):
            rc = audit.main(base_argv)
        self.assertEqual(rc, 0)
        self.assertEqual(created_clients, [("Kaleaon/Linkpoint-Android", "default-gh-token")])
        self.assertIsNone(captured_rebase_clients[-1])

        # Non-empty DEPENDABOT_REBASE_TOKEN -> dedicated GitHubClient created.
        created_clients.clear()
        with (
            mock.patch.dict(
                "os.environ",
                {"GH_TOKEN": "default-gh-token", "DEPENDABOT_REBASE_TOKEN": "dedicated-rebase-token"},
                clear=True,
            ),
            mock.patch.object(audit, "GitHubClient", StubGitHubClient),
            mock.patch.object(audit, "audit_pull_requests", side_effect=fake_audit_pull_requests),
            contextlib.redirect_stdout(io.StringIO()),
        ):
            rc = audit.main(base_argv)
        self.assertEqual(rc, 0)
        self.assertEqual(
            created_clients,
            [
                ("Kaleaon/Linkpoint-Android", "default-gh-token"),
                ("Kaleaon/Linkpoint-Android", "dedicated-rebase-token"),
            ],
        )
        self.assertIsNotNone(captured_rebase_clients[-1])
        self.assertEqual(captured_rebase_clients[-1].token, "dedicated-rebase-token")

    def test_main_wires_optional_branch_update_token_env_var(self) -> None:
        created_clients: list[tuple[str, str]] = []
        captured_branch_clients: list[Any] = []

        class StubGitHubClient:
            def __init__(self, repo: str, token: str, api_base: str = "https://api.github.com") -> None:
                self.repo = repo
                self.token = token
                created_clients.append((repo, token))

            def fetch_open_pull_requests(
                self,
                base_branch: str,
                pr_number: int | None = None,
                skip_compare: bool = False,
            ) -> list[Any]:
                return []

        def fake_audit_pull_requests(**kwargs: Any) -> list[dict[str, Any]]:
            captured_branch_clients.append(kwargs.get("branch_update_client"))
            return []

        base_argv = [
            "--repo",
            "Kaleaon/Linkpoint-Android",
            "--ruleset",
            str(RULESET_PATH),
            "--sensitive-paths",
            str(SENSITIVE_PATHS_FILE),
        ]

        with (
            mock.patch.dict(
                "os.environ",
                {"GH_TOKEN": "default-gh-token", "BRANCH_UPDATE_TOKEN": "dedicated-branch-token"},
                clear=True,
            ),
            mock.patch.object(audit, "GitHubClient", StubGitHubClient),
            mock.patch.object(audit, "audit_pull_requests", side_effect=fake_audit_pull_requests),
            contextlib.redirect_stdout(io.StringIO()),
        ):
            rc = audit.main(base_argv)
        self.assertEqual(rc, 0)
        self.assertEqual(
            created_clients,
            [
                ("Kaleaon/Linkpoint-Android", "default-gh-token"),
                ("Kaleaon/Linkpoint-Android", "dedicated-branch-token"),
            ],
        )
        self.assertIsNotNone(captured_branch_clients[-1])
        self.assertEqual(captured_branch_clients[-1].token, "dedicated-branch-token")

    def test_detect_dependabot_rebase_rejection_and_triage_guidance(self) -> None:
        head_sha = "180be98728638a3779d1a8604fa151934fd3b924"
        for dep_login in ("dependabot", "dependabot[bot]"):
            with self.subTest(dependabot_login=dep_login):
                pr = make_pr(
                    number=2136,
                    author_login=dep_login,
                    behind_by=180,
                    head_ref_oid=head_sha,
                    changed_files=("gradle/libs.versions.toml",),
                    check_contexts=self._failing_checks(),
                    comments=(
                        audit.ExistingComment(
                            database_id=7878812711,
                            author_login="github-actions[bot]",
                            created_at="2026-12-20T02:12:40Z",
                            body=audit.render_dependabot_rebase_comment(head_sha),
                        ),
                        audit.ExistingComment(
                            database_id=7878813121,
                            author_login=dep_login,
                            created_at="2026-12-20T02:12:42Z",
                            body="Sorry, only users with push access can use that command.",
                        ),
                    ),
                )
                self.assertEqual(audit.detect_dependabot_rebase_rejection(pr), head_sha)

                client = RecordingClient()
                results = audit.audit_pull_requests(
                    client=client,
                    pull_requests=(pr,),
                    required_checks=audit.DEFAULT_REQUIRED_CHECKS,
                    merge_method="MERGE",
                    sensitive_policy={},
                    now=datetime(2026, 12, 20, 3, 0, tzinfo=timezone.utc),
                )
                self.assertFalse(results[0]["dependabot_rebase"])
                self.assertTrue(
                    any(
                        "warning: Dependabot rejected @dependabot rebase" in a
                        and "only users with push access" in a
                        for a in results[0]["actions"]
                    )
                )
                triage_comments = [
                    c[2]
                    for c in client.calls
                    if c[0] == "create_comment" and audit.COMMENT_MARKER in c[2]
                ]
                self.assertEqual(len(triage_comments), 1)
                self.assertIn("#### Dependabot Update Guidance", triage_comments[0])
                self.assertIn("only users with push access", triage_comments[0])
                self.assertIn("@dependabot rebase", triage_comments[0])
                self.assertIn("refresh-verification-metadata.yml", triage_comments[0])

        # Non-Dependabot reply or a newer unrejected rebase marker clears rejection.
        pr_non_dependabot_reply = make_pr(
            number=2138,
            author_login="dependabot[bot]",
            head_ref_oid=head_sha,
            comments=(
                audit.ExistingComment(
                    database_id=1,
                    author_login="github-actions[bot]",
                    created_at="2026-12-20T02:12:40Z",
                    body=audit.render_dependabot_rebase_comment(head_sha),
                ),
                audit.ExistingComment(
                    database_id=2,
                    author_login="random-user",
                    created_at="2026-12-20T02:12:42Z",
                    body="Sorry, only users with push access can use that command.",
                ),
            ),
        )
        self.assertIsNone(audit.detect_dependabot_rebase_rejection(pr_non_dependabot_reply))

        new_sha = "44bfa6c9" * 5
        pr_newer_unrejected = make_pr(
            number=2139,
            author_login="dependabot[bot]",
            head_ref_oid=new_sha,
            comments=(
                audit.ExistingComment(
                    database_id=1,
                    author_login="github-actions[bot]",
                    created_at="2026-12-20T02:12:40Z",
                    body=audit.render_dependabot_rebase_comment(head_sha),
                ),
                audit.ExistingComment(
                    database_id=2,
                    author_login="dependabot[bot]",
                    created_at="2026-12-20T02:12:42Z",
                    body="Sorry, only users with push access can use that command.",
                ),
                audit.ExistingComment(
                    database_id=3,
                    author_login="github-actions[bot]",
                    created_at="2026-12-20T21:00:00Z",
                    body=audit.render_dependabot_rebase_comment(new_sha),
                ),
            ),
        )
        self.assertIsNone(audit.detect_dependabot_rebase_rejection(pr_newer_unrejected))

    def test_pr_audit_workflow_wires_optional_dependabot_rebase_token(self) -> None:
        workflow_text = PR_AUDIT_WORKFLOW_PATH.read_text(encoding="utf-8")
        self.assertIn(
            "DEPENDABOT_REBASE_TOKEN: ${{ secrets.DEPENDABOT_REBASE_TOKEN }}",
            workflow_text,
        )
        self.assertIn(
            "uses: ./.github/actions/mint-pr-automation-token",
            workflow_text,
        )
        self.assertIn(
            "BRANCH_UPDATE_TOKEN: ${{ steps.pr-token.outputs.token }}",
            workflow_text,
        )
        self.assertIn(
            "branch-update-token: ${{ secrets.BRANCH_UPDATE_TOKEN }}",
            workflow_text,
        )
        self.assertIn(
            "pr-automation-token: ${{ secrets.PR_AUTOMATION_TOKEN }}",
            workflow_text,
        )
        self.assertIn("vars.PR_AUDIT_MAX_BRANCH_UPDATES || '10'", workflow_text)
        self.assertIn("vars.PR_AUDIT_BRANCH_UPDATE_COOLDOWN_HOURS || '2'", workflow_text)
        self.assertIn("vars.PR_AUDIT_AUTO_RECOVER_STALLED_MAX || '3'", workflow_text)
        self.assertIn("vars.PR_AUDIT_AUTO_RECOVER_STALLED_GRACE_MINUTES || '15'", workflow_text)
        self.assertIn("vars.PR_AUDIT_UNKNOWN_MERGEABLE_RECHECK_MAX || '15'", workflow_text)
        self.assertIn("PR_AUDIT_REQUIRE_BRANCH_UPDATE_TOKEN: ${{ vars.PR_AUDIT_REQUIRE_BRANCH_UPDATE_TOKEN }}", workflow_text)
        self.assertIn("--max-branch-updates \"${MAX_BRANCH_UPDATES}\"", workflow_text)
        self.assertIn("--branch-update-cooldown-hours \"${BRANCH_UPDATE_COOLDOWN_HOURS}\"", workflow_text)
        self.assertIn("update-branch", workflow_text)

    def test_main_warns_in_stderr_and_step_summary_when_branch_update_token_unset(self) -> None:
        base_argv = [
            "--repo",
            "Kaleaon/Linkpoint-Android",
            "--ruleset",
            str(RULESET_PATH),
            "--sensitive-paths",
            str(SENSITIVE_PATHS_FILE),
        ]

        class StubGitHubClient:
            def __init__(self, repo: str, token: str, api_base: str = "https://api.github.com") -> None:
                self.repo = repo
                self.token = token

            def fetch_open_pull_requests(
                self,
                base_branch: str,
                pr_number: int | None = None,
                skip_compare: bool = False,
            ) -> list[Any]:
                return []

        with tempfile.TemporaryDirectory() as tmpdir:
            summary_file = Path(tmpdir) / "step_summary.md"
            stderr_buf = io.StringIO()
            with (
                mock.patch.dict(
                    "os.environ",
                    {"GH_TOKEN": "default-gh-token", "GITHUB_STEP_SUMMARY": str(summary_file)},
                    clear=True,
                ),
                mock.patch.object(audit, "GitHubClient", StubGitHubClient),
                contextlib.redirect_stdout(io.StringIO()),
                redirect_stderr(stderr_buf),
            ):
                rc = audit.main(base_argv)
            self.assertEqual(rc, 0)
            self.assertEqual(stderr_buf.getvalue().count("BRANCH_UPDATE_TOKEN is unset"), 1)
            summary_text = summary_file.read_text(encoding="utf-8")
            self.assertIn("`BRANCH_UPDATE_TOKEN` is unset", summary_text)

            # --recover-stalled fails closed with exit code 1 when BRANCH_UPDATE_TOKEN is unset.
            recovery_summary = Path(tmpdir) / "recovery_summary.md"
            recovery_stderr = io.StringIO()
            with (
                mock.patch.dict(
                    "os.environ",
                    {"GH_TOKEN": "default-gh-token", "GITHUB_STEP_SUMMARY": str(recovery_summary)},
                    clear=True,
                ),
                mock.patch.object(audit, "GitHubClient", StubGitHubClient),
                contextlib.redirect_stdout(io.StringIO()),
                redirect_stderr(recovery_stderr),
            ):
                rc_recover = audit.main(base_argv + ["--recover-stalled"])
            self.assertEqual(rc_recover, 1)
            self.assertIn("--recover-stalled requires BRANCH_UPDATE_TOKEN", recovery_stderr.getvalue())
            self.assertIn("--recover-stalled", recovery_summary.read_text(encoding="utf-8"))

    def test_recovery_mode_gates_zero_check_prs_and_blocks_active_checks(self) -> None:
        now = datetime(2026, 12, 22, 12, 0, tzinfo=timezone.utc)
        head_sha = "e" * 40

        for label, behind_by in (("stale_zero_checks", 25), ("slightly_behind_zero_checks", 2)):
            with self.subTest(case=label):
                deadlocked_pr = make_pr(
                    number=3108,
                    author_login="octocat",
                    behind_by=behind_by,
                    head_ref_oid=head_sha,
                    mergeable="MERGEABLE",
                    merge_state_status="BEHIND",
                    check_contexts=(),
                )
                decision = audit.classify_pr(
                    deadlocked_pr,
                    required_checks=audit.DEFAULT_REQUIRED_CHECKS,
                    sensitive_policy={},
                )
                # Normal mode never refreshes zero-check PRs.
                self.assertFalse(
                    audit.should_update_stale_branch(
                        deadlocked_pr,
                        decision,
                        now=now,
                        branch_update_client_configured=True,
                        recover_stalled=False,
                    )
                )
                # Recovery mode without BRANCH_UPDATE_TOKEN never refreshes.
                self.assertFalse(
                    audit.should_update_stale_branch(
                        deadlocked_pr,
                        decision,
                        now=now,
                        branch_update_client_configured=False,
                        recover_stalled=True,
                    )
                )
                # Recovery mode with BRANCH_UPDATE_TOKEN refreshes zero-check PRs.
                self.assertTrue(
                    audit.should_update_stale_branch(
                        deadlocked_pr,
                        decision,
                        now=now,
                        branch_update_client_configured=True,
                        recover_stalled=True,
                    )
                )

                client = RecordingClient()
                branch_client = RecordingClient()
                results = audit.audit_pull_requests(
                    client=client,
                    pull_requests=(deadlocked_pr,),
                    required_checks=audit.DEFAULT_REQUIRED_CHECKS,
                    merge_method="MERGE",
                    sensitive_policy={},
                    now=now,
                    branch_update_client=branch_client,
                    recover_stalled=True,
                )
                self.assertTrue(results[0]["branch_updated"])
                self.assertEqual([c for c in client.calls if c[0] == "update_branch"], [])
                self.assertEqual(
                    [c for c in branch_client.calls if c[0] == "update_branch"],
                    [("update_branch", 3108, head_sha)],
                )

        # Recovery mode still blocks refreshes when checks are actively queued or in progress.
        for active_status in ("QUEUED", "IN_PROGRESS"):
            with self.subTest(active_status=active_status):
                active_pr = make_pr(
                    number=3109,
                    author_login="octocat",
                    behind_by=25,
                    head_ref_oid=head_sha,
                    mergeable="MERGEABLE",
                    merge_state_status="BEHIND",
                    check_contexts=(
                        {
                            "__typename": "CheckRun",
                            "name": "sensitive-path-gate / Sensitive Path Gate",
                            "status": active_status,
                            "conclusion": None,
                            "startedAt": "2026-12-22T11:55:00Z" if active_status == "IN_PROGRESS" else None,
                            "completedAt": None,
                        },
                    ),
                )
                active_decision = audit.classify_pr(
                    active_pr,
                    required_checks=audit.DEFAULT_REQUIRED_CHECKS,
                    sensitive_policy={},
                )
                self.assertFalse(
                    audit.should_update_stale_branch(
                        active_pr,
                        active_decision,
                        now=now,
                        branch_update_client_configured=True,
                        recover_stalled=True,
                    )
                )


class DuplicatePrDetectionTest(unittest.TestCase):
    def test_duplicate_pr_label_is_registered_in_managed_labels(self) -> None:
        self.assertEqual(audit.LABEL_DUPLICATE_PR, "duplicate-pr")
        self.assertIn(audit.LABEL_DUPLICATE_PR, audit.MANAGED_LABELS)
        meta = audit.MANAGED_LABELS[audit.LABEL_DUPLICATE_PR]
        self.assertTrue(meta.get("color"))
        self.assertTrue(meta.get("description"))

    def test_normalize_pr_title_strips_draft_wip_prefixes_and_normalizes_whitespace(self) -> None:
        self.assertEqual(
            audit.normalize_pr_title("  [WIP]   Fix   GPU   duration trackers "),
            "fix gpu duration trackers",
        )
        self.assertEqual(
            audit.normalize_pr_title("Draft: [WIP] Fix GPU duration trackers"),
            "fix gpu duration trackers",
        )
        self.assertEqual(
            audit.normalize_pr_title("(Draft) WIP - Fix GPU duration trackers"),
            "fix gpu duration trackers",
        )
        self.assertEqual(
            audit.normalize_pr_title("WIP Fix GPU duration trackers"),
            "fix gpu duration trackers",
        )
        # Does not strip ordinary words starting with "draft" or "wip".
        self.assertEqual(
            audit.normalize_pr_title("Wipe stale cache entries"),
            "wipe stale cache entries",
        )
        self.assertEqual(
            audit.normalize_pr_title("Drafting mode support"),
            "drafting mode support",
        )

    def test_exact_title_duplicates_modeled_after_real_pairs_mark_canonical_and_pause_siblings(self) -> None:
        now = datetime(2026, 12, 22, 12, 0, tzinfo=timezone.utc)
        gpu_files = tuple(f"world/src/main/kotlin/GpuTracker{i}.kt" for i in range(9))
        pipboy_files = tuple(f"app/src/main/kotlin/ui/PipBoyToken{i}.kt" for i in range(25))

        pr_2797 = make_pr(
            number=2797,
            node_id="PR_2797",
            title="Track GPU frame duration per pass",
            changed_files=gpu_files,
            behind_by=28,
            merge_state_status="BEHIND",
        )
        pr_2853 = make_pr(
            number=2853,
            node_id="PR_2853",
            title="  [WIP] track gpu frame duration per pass  ",
            changed_files=gpu_files,
            behind_by=26,
            merge_state_status="BEHIND",
        )
        pr_2867 = make_pr(
            number=2867,
            node_id="PR_2867",
            title="Migrate Pip-Boy color tokens to theme palette",
            changed_files=pipboy_files,
            behind_by=25,
            merge_state_status="BEHIND",
        )
        pr_2933 = make_pr(
            number=2933,
            node_id="PR_2933",
            title="Draft: Migrate Pip-Boy color tokens to theme palette",
            changed_files=pipboy_files,
            behind_by=27,
            merge_state_status="BEHIND",
        )

        client = RecordingClient()
        branch_client = RecordingClient()
        results = audit.audit_pull_requests(
            client=client,
            pull_requests=[pr_2933, pr_2853, pr_2867, pr_2797],
            required_checks=audit.DEFAULT_REQUIRED_CHECKS,
            merge_method="MERGE",
            sensitive_policy={},
            now=now,
            max_branch_updates=4,
            branch_update_client=branch_client,
        )
        by_num = {item["number"]: item for item in results}

        # Canonical PRs (#2797 and #2867) are NOT marked duplicate-pr and stay eligible.
        for canonical_num in (2797, 2867):
            item = by_num[canonical_num]
            self.assertFalse(item["is_duplicate"])
            self.assertIsNone(item["duplicate_of"])
            self.assertEqual(item["duplicate_siblings"], [])
            self.assertNotIn(audit.LABEL_DUPLICATE_PR, item["desired_labels"])
            self.assertTrue(item["enable_auto_merge"])
            self.assertTrue(item["branch_updated"])

        # Non-canonical duplicates (#2853 and #2933) with open viable canonical siblings
        # receive duplicate-pr label, a triage comment, and have auto-merge, direct-merge,
        # and branch updates paused.
        for dup_num, canonical_num in ((2853, 2797), (2933, 2867)):
            item = by_num[dup_num]
            self.assertTrue(item["is_duplicate"])
            self.assertEqual(item["duplicate_of"], canonical_num)
            self.assertEqual(item["duplicate_siblings"], [canonical_num])
            self.assertIn("identical normalized title", item["duplicate_reason"])
            self.assertIn(audit.LABEL_DUPLICATE_PR, item["desired_labels"])
            self.assertFalse(item["enable_auto_merge"])
            self.assertFalse(item["direct_merge"])
            self.assertFalse(item["branch_updated"])

        # Only canonical PRs received update_branch calls.
        updated_prs = [call[1] for call in branch_client.calls if call[0] == "update_branch"]
        self.assertEqual(updated_prs, [2797, 2867])

        # Non-canonical duplicates received triage comments linking their canonical sibling.
        comments_by_pr = {
            call[1]: call[2] for call in client.calls if call[0] == "create_comment"
        }
        self.assertIn("#### Duplicate Pull Request Detected", comments_by_pr[2853])
        self.assertIn("#2797", comments_by_pr[2853])
        self.assertIn("identical normalized title", comments_by_pr[2853])
        self.assertIn("#### Duplicate Pull Request Detected", comments_by_pr[2933])
        self.assertIn("#2867", comments_by_pr[2933])

        # Step summary includes the Duplicate Pull Requests section.
        summary = audit.format_step_summary(results, dry_run=False)
        self.assertIn("### Duplicate Pull Requests", summary)
        self.assertIn("PR #2853 duplicates canonical PR #2797", summary)
        self.assertIn("PR #2933 duplicates canonical PR #2867", summary)

    def test_jaccard_file_overlap_detection_and_guards(self) -> None:
        shared_7 = tuple(f"app/src/main/kotlin/File{i}.kt" for i in range(7))
        # 7/10 = 0.70 Jaccard (exact threshold, >= 2 overlapping files) -> duplicate
        pr_a = make_pr(
            number=301,
            title="Refactor inventory filter layout",
            changed_files=shared_7 + ("app/src/main/kotlin/OnlyA.kt",),
            files_complete=True,
        )
        pr_b = make_pr(
            number=302,
            title="Update inventory screen spacing",
            changed_files=shared_7 + ("app/src/main/kotlin/OnlyB1.kt", "app/src/main/kotlin/OnlyB2.kt"),
            files_complete=True,
        )
        dup_map = audit.detect_duplicate_prs([pr_a, pr_b])
        self.assertNotIn(301, dup_map)
        self.assertIn(302, dup_map)
        self.assertEqual(dup_map[302].canonical_pr_number, 301)
        self.assertFalse(dup_map[302].matched_by_title)
        self.assertAlmostEqual(dup_map[302].file_overlap_ratio or 0.0, 0.70, places=4)
        self.assertEqual(dup_map[302].overlapping_file_count, 7)

        # Low overlap (< 0.70 Jaccard) and distinct titles -> NOT duplicate
        pr_low = make_pr(
            number=303,
            title="Unrelated chat drawer polish",
            changed_files=("app/src/main/kotlin/File0.kt", "app/src/main/kotlin/ChatA.kt", "app/src/main/kotlin/ChatB.kt"),
            files_complete=True,
        )
        self.assertEqual(audit.detect_duplicate_prs([pr_a, pr_low]), {})

        # Only 1 overlapping file even with 1.0 Jaccard -> NOT duplicate (requires >= 2 files)
        pr_single_1 = make_pr(
            number=304,
            title="Tweak README badge",
            changed_files=("README.md",),
            files_complete=True,
        )
        pr_single_2 = make_pr(
            number=305,
            title="Fix typo in README",
            changed_files=("README.md",),
            files_complete=True,
        )
        self.assertEqual(audit.detect_duplicate_prs([pr_single_1, pr_single_2]), {})

        # Truncated file list (files_complete=False) skips Jaccard but still matches identical title.
        pr_trunc_1 = make_pr(
            number=306,
            title="Big refactor alpha",
            changed_files=shared_7,
            files_complete=False,
        )
        pr_trunc_2 = make_pr(
            number=307,
            title="Big refactor beta",
            changed_files=shared_7,
            files_complete=True,
        )
        self.assertEqual(audit.detect_duplicate_prs([pr_trunc_1, pr_trunc_2]), {})

        pr_trunc_same_title = make_pr(
            number=308,
            title="Big refactor alpha",
            changed_files=shared_7,
            files_complete=False,
        )
        trunc_map = audit.detect_duplicate_prs([pr_trunc_1, pr_trunc_same_title])
        self.assertIn(308, trunc_map)
        self.assertTrue(trunc_map[308].matched_by_title)
        self.assertIsNone(trunc_map[308].file_overlap_ratio)

        # Zero changed files skips Jaccard.
        pr_empty_1 = make_pr(number=309, title="Empty one", changed_files=(), files_complete=True)
        pr_empty_2 = make_pr(number=310, title="Empty two", changed_files=(), files_complete=True)
        self.assertEqual(audit.detect_duplicate_prs([pr_empty_1, pr_empty_2]), {})

    def test_base_branch_isolation_draft_exclusion_and_canonical_tie_breaking(self) -> None:
        files = ("app/A.kt", "app/B.kt", "app/C.kt")
        # Different base branches are never grouped.
        pr_main = make_pr(number=401, title="Shared title", base_ref_name="main", changed_files=files)
        pr_release = make_pr(number=402, title="Shared title", base_ref_name="release/1.0", changed_files=files)
        self.assertEqual(audit.detect_duplicate_prs([pr_main, pr_release]), {})

        # Draft PRs are ignored.
        pr_draft = make_pr(number=400, title="Shared title", is_draft=True, changed_files=files)
        self.assertEqual(audit.detect_duplicate_prs([pr_draft, pr_main]), {})

        # Canonical tie-breaking prefers in_merge_queue over lower PR number, and lists all other siblings.
        pr_low = make_pr(number=410, title="Fix crash on login", in_merge_queue=False, changed_files=files)
        pr_queued = make_pr(number=415, title="Fix crash on login", in_merge_queue=True, changed_files=files)
        pr_high = make_pr(number=420, title="Fix crash on login", in_merge_queue=False, changed_files=files)
        dup_map = audit.detect_duplicate_prs([pr_low, pr_queued, pr_high])
        self.assertNotIn(415, dup_map)
        self.assertEqual(dup_map[410].canonical_pr_number, 415)
        self.assertEqual(dup_map[410].sibling_pr_numbers, (415, 420))
        self.assertEqual(dup_map[420].canonical_pr_number, 415)
        self.assertEqual(dup_map[420].sibling_pr_numbers, (410, 415))

        decision_420 = audit.classify_pr(
            pr_high,
            required_checks=audit.DEFAULT_REQUIRED_CHECKS,
            sensitive_policy={},
            duplicate_info=dup_map[420],
        )
        comment_420 = audit.render_triage_comment(decision_420, pr_high)
        self.assertIn("- **Canonical PR**: #415", comment_420)
        self.assertIn("- **Other duplicate sibling(s)**: #410", comment_420)

    def test_viable_duplicate_is_preferred_over_conflicting_or_empty_older_pr(self) -> None:
        files = ("app/A.kt", "app/B.kt")
        # Model the old conflicting branch and newer rebased duplicate from Stitch.
        old = make_pr(number=410, title="Fix rail", changed_files=files, mergeable="CONFLICTING", merge_state_status="DIRTY")
        replacement = make_pr(number=415, title="Fix rail (Replaces #410)", changed_files=files)
        dup_map = audit.detect_duplicate_prs([old, replacement])
        self.assertEqual(dup_map[410].canonical_pr_number, 415)
        self.assertNotIn(415, dup_map)

        # A known empty old branch must not shadow a non-empty sibling with the same title.
        empty = make_pr(number=410, title="Fix rail", changed_files=())
        replacement = make_pr(number=415, title="Fix rail", changed_files=files)
        self.assertEqual(audit.detect_duplicate_prs([empty, replacement])[410].canonical_pr_number, 415)

        # Single-PR audits use lightweight sibling candidates; the result must
        # agree with a full sweep when mergeability and file lists agree.
        candidate = audit.DuplicatePrCandidate(
            number=410,
            title=old.title,
            base_ref_name=old.base_ref_name,
            is_draft=False,
            in_merge_queue=False,
            changed_files=files,
            files_complete=True,
            mergeable="CONFLICTING",
            merge_state_status="DIRTY",
        )
        self.assertEqual(audit.detect_duplicate_prs([candidate, replacement])[410].canonical_pr_number, 415)

        # Selecting a canonical PR does not make failing checks or requests for changes mergeable.
        blocked = make_pr(
            number=415,
            title="Fix rail",
            changed_files=files,
            review_decision="CHANGES_REQUESTED",
            check_contexts=(),
        )
        decision = audit.classify_pr(
            blocked,
            required_checks=audit.DEFAULT_REQUIRED_CHECKS,
            sensitive_policy={},
        )
        self.assertFalse(decision.should_direct_merge)
        self.assertFalse(decision.should_enable_auto_merge)

    def test_duplicate_suppresses_branch_updates_dependabot_rebase_and_disables_auto_merge(self) -> None:
        now = datetime(2026, 12, 22, 12, 0, tzinfo=timezone.utc)
        dup_info = audit.DuplicatePrInfo(
            canonical_pr_number=500,
            sibling_pr_numbers=(500,),
            matched_by_title=True,
        )
        dup_pr = make_pr(
            number=501,
            author_login="dependabot[bot]",
            behind_by=30,
            merge_state_status="CLEAN",
            auto_merge_enabled=True,
            check_contexts=make_passing_checks(),
        )
        decision = audit.classify_pr(
            dup_pr,
            required_checks=audit.DEFAULT_REQUIRED_CHECKS,
            sensitive_policy={},
            duplicate_info=dup_info,
        )
        self.assertTrue(decision.is_duplicate)
        self.assertIn(audit.LABEL_DUPLICATE_PR, decision.desired_labels)
        self.assertFalse(decision.should_enable_auto_merge)
        self.assertFalse(decision.should_direct_merge)
        self.assertTrue(decision.should_disable_auto_merge)
        self.assertFalse(
            audit.should_update_stale_branch(
                dup_pr,
                decision,
                now=now,
                branch_update_client_configured=True,
                recover_stalled=True,
            )
        )
        self.assertFalse(
            audit.should_request_dependabot_rebase(
                dup_pr,
                decision,
                now=now,
                use_update_branch=False,
            )
        )
        self.assertFalse(
            audit.should_request_dependabot_rebase(
                dup_pr,
                decision,
                now=now,
                use_update_branch=True,
            )
        )

        # Even a non-stale, clean duplicate with no other issues creates a triage comment.
        fresh_dup_pr = make_pr(
            number=502,
            behind_by=0,
            merge_state_status="CLEAN",
            auto_merge_enabled=False,
        )
        fresh_decision = audit.classify_pr(
            fresh_dup_pr,
            required_checks=audit.DEFAULT_REQUIRED_CHECKS,
            sensitive_policy={},
            duplicate_info=dup_info,
        )
        plan = audit.plan_actions(fresh_dup_pr, fresh_decision, now=now)
        self.assertEqual(plan.comment_action, "create")
        self.assertIn("#### Duplicate Pull Request Detected", plan.comment_body or "")
        self.assertFalse(plan.request_branch_update)
        self.assertFalse(plan.enable_auto_merge)
        self.assertFalse(plan.direct_merge)

    def test_closing_canonical_pr_removes_duplicate_label_and_restores_branch_updates(self) -> None:
        now = datetime(2026, 12, 22, 12, 0, tzinfo=timezone.utc)
        existing_dup_comment = audit.ExistingComment(
            database_id=9001,
            author_login="github-actions[bot]",
            created_at="2026-12-22T01:00:00Z",
            body=(
                f"{audit.COMMENT_MARKER}\n"
                "### Automated PR Conflict & Merge Queue Triage\n\n"
                "- **Status**: `waiting`\n"
                "- **Drift behind `main`**: 25 commit(s) (stale)\n\n"
                "#### Duplicate Pull Request Detected\n"
                "This PR appears to duplicate canonical PR #2797.\n"
            ),
        )
        surviving_pr = make_pr(
            number=2853,
            node_id="PR_2853",
            title="Track GPU frame duration per pass",
            labels=(audit.LABEL_DUPLICATE_PR, audit.LABEL_STALE_BRANCH),
            behind_by=25,
            merge_state_status="BEHIND",
            comments=(existing_dup_comment,),
        )

        client = RecordingClient()
        branch_client = RecordingClient()
        results = audit.audit_pull_requests(
            client=client,
            pull_requests=[surviving_pr],
            required_checks=audit.DEFAULT_REQUIRED_CHECKS,
            merge_method="MERGE",
            sensitive_policy={},
            now=now,
            branch_update_client=branch_client,
        )
        self.assertEqual(len(results), 1)
        item = results[0]
        self.assertFalse(item["is_duplicate"])
        self.assertIsNone(item["duplicate_of"])
        self.assertNotIn(audit.LABEL_DUPLICATE_PR, item["desired_labels"])
        self.assertTrue(item["branch_updated"])
        self.assertTrue(item["enable_auto_merge"])
        self.assertIn(("remove_label", 2853, audit.LABEL_DUPLICATE_PR), branch_client.calls)
        self.assertNotIn(("remove_label", 2853, audit.LABEL_DUPLICATE_PR), client.calls)
        self.assertIn(("update_branch", 2853, surviving_pr.head_ref_oid), branch_client.calls)
        updated_comments = [call[2] for call in client.calls if call[0] == "update_comment"]
        self.assertEqual(len(updated_comments), 1)
        self.assertNotIn("Duplicate Pull Request Detected", updated_comments[0])

    def test_single_pr_mode_uses_graphql_siblings_without_extra_api_calls_and_preserves_when_absent(self) -> None:
        # Part 1: GitHubClient.fetch_open_pull_requests(pr_number=2853) records sibling candidates
        # from the already-fetched GraphQL page with zero extra GraphQL or compare calls for siblings.
        graphql_calls: list[str] = []
        compare_calls: list[str] = []

        class SinglePrGraphQLClient(audit.GitHubClient):
            def __init__(self) -> None:
                super().__init__(repo="Kaleaon/Linkpoint-Android", token="test-token")

            def graphql(self, query: str, variables: dict[str, Any]) -> dict[str, Any]:
                graphql_calls.append(query)
                return {
                    "repository": {
                        "pullRequests": {
                            "pageInfo": {"hasNextPage": False, "endCursor": None},
                            "nodes": [
                                {
                                    "id": "PR_2797",
                                    "number": 2797,
                                    "title": "Track GPU frame duration per pass",
                                    "url": "https://github.com/Kaleaon/Linkpoint-Android/pull/2797",
                                    "author": {"login": "octocat"},
                                    "isDraft": False,
                                    "isCrossRepository": False,
                                    "mergeable": "MERGEABLE",
                                    "mergeStateStatus": "BEHIND",
                                    "reviewDecision": "",
                                    "baseRefName": "main",
                                    "baseRefOid": "1" * 40,
                                    "headRefName": "fix/gpu-1",
                                    "headRefOid": "a" * 40,
                                    "autoMergeRequest": None,
                                    "mergeQueueEntry": None,
                                    "labels": {"nodes": []},
                                    "files": {
                                        "pageInfo": {"hasNextPage": False, "endCursor": None},
                                        "nodes": [{"path": "world/A.kt"}, {"path": "world/B.kt"}],
                                    },
                                    "reviewThreads": {"pageInfo": {"hasNextPage": False, "endCursor": None}, "nodes": []},
                                    "latestReviews": {"pageInfo": {"hasNextPage": False, "endCursor": None}, "nodes": []},
                                    "comments": {"pageInfo": {"hasNextPage": False, "endCursor": None}, "nodes": []},
                                    "commits": {"nodes": []},
                                },
                                {
                                    "id": "PR_2853",
                                    "number": 2853,
                                    "title": "Track GPU frame duration per pass",
                                    "url": "https://github.com/Kaleaon/Linkpoint-Android/pull/2853",
                                    "author": {"login": "octocat"},
                                    "isDraft": False,
                                    "isCrossRepository": False,
                                    "mergeable": "MERGEABLE",
                                    "mergeStateStatus": "BEHIND",
                                    "reviewDecision": "",
                                    "baseRefName": "main",
                                    "baseRefOid": "1" * 40,
                                    "headRefName": "fix/gpu-2",
                                    "headRefOid": "b" * 40,
                                    "autoMergeRequest": None,
                                    "mergeQueueEntry": None,
                                    "labels": {"nodes": [{"name": audit.LABEL_DUPLICATE_PR}]},
                                    "files": {
                                        "pageInfo": {"hasNextPage": False, "endCursor": None},
                                        "nodes": [{"path": "world/A.kt"}, {"path": "world/B.kt"}],
                                    },
                                    "reviewThreads": {"pageInfo": {"hasNextPage": False, "endCursor": None}, "nodes": []},
                                    "latestReviews": {"pageInfo": {"hasNextPage": False, "endCursor": None}, "nodes": []},
                                    "comments": {"pageInfo": {"hasNextPage": False, "endCursor": None}, "nodes": []},
                                    "commits": {
                                        "nodes": [
                                            {
                                                "commit": {
                                                    "oid": "b" * 40,
                                                    "statusCheckRollup": {
                                                        "contexts": {
                                                            "pageInfo": {"hasNextPage": False, "endCursor": None},
                                                            "nodes": list(make_passing_checks()),
                                                        }
                                                    },
                                                }
                                            }
                                        ]
                                    },
                                },
                            ],
                        }
                    }
                }

            def fetch_compare_behind_by(self, base_ref: str, head_sha: str) -> int | None:
                compare_calls.append(head_sha)
                return 25

        gh_client = SinglePrGraphQLClient()
        fetched = gh_client.fetch_open_pull_requests(base_branch="main", pr_number=2853)
        self.assertEqual([p.number for p in fetched], [2853])
        self.assertEqual([c.number for c in gh_client.last_open_pr_candidates], [2797, 2853])
        self.assertEqual(len(graphql_calls), 1)
        self.assertEqual(compare_calls, ["b" * 40])

        rec_client = RecordingClient()
        branch_client = RecordingClient()
        results = audit.audit_pull_requests(
            client=rec_client,
            pull_requests=fetched,
            required_checks=audit.DEFAULT_REQUIRED_CHECKS,
            merge_method="MERGE",
            sensitive_policy={},
            branch_update_client=branch_client,
            all_open_prs=gh_client.last_open_pr_candidates,
        )
        self.assertEqual(len(results), 1)
        self.assertTrue(results[0]["is_duplicate"])
        self.assertEqual(results[0]["duplicate_of"], 2797)
        self.assertIn(audit.LABEL_DUPLICATE_PR, results[0]["desired_labels"])
        self.assertFalse(results[0]["branch_updated"])
        self.assertFalse(results[0]["enable_auto_merge"])
        self.assertNotIn(("remove_label", 2853, audit.LABEL_DUPLICATE_PR), rec_client.calls)

        # Part 2: When sibling data is absent in single-PR mode (preserve_duplicate_state=True),
        # existing duplicate-pr label and triage comment are preserved without flapping.
        existing_comment = audit.ExistingComment(
            database_id=777,
            author_login="github-actions[bot]",
            created_at="2026-12-22T01:00:00Z",
            body=(
                f"{audit.COMMENT_MARKER}\n"
                "### Automated PR Conflict & Merge Queue Triage\n\n"
                "- **Status**: `waiting`\n\n"
                "#### Duplicate Pull Request Detected\n"
                "This PR appears to duplicate canonical PR #2797.\n"
            ),
        )
        labeled_single_pr = make_pr(
            number=2853,
            labels=(audit.LABEL_DUPLICATE_PR,),
            behind_by=25,
            comments=(existing_comment,),
        )
        rec_client_2 = RecordingClient()
        branch_client_2 = RecordingClient()
        preserved_results = audit.audit_pull_requests(
            client=rec_client_2,
            pull_requests=[labeled_single_pr],
            required_checks=audit.DEFAULT_REQUIRED_CHECKS,
            merge_method="MERGE",
            sensitive_policy={},
            branch_update_client=branch_client_2,
            all_open_prs=None,
            preserve_duplicate_state=True,
        )
        self.assertTrue(preserved_results[0]["is_duplicate"])
        self.assertIn(audit.LABEL_DUPLICATE_PR, preserved_results[0]["desired_labels"])
        self.assertFalse(preserved_results[0]["branch_updated"])
        self.assertFalse(preserved_results[0]["enable_auto_merge"])
        self.assertNotIn(("remove_label", 2853, audit.LABEL_DUPLICATE_PR), rec_client_2.calls)
        self.assertEqual([c for c in rec_client_2.calls if c[0] == "update_comment"], [])


class SupersededPrAutoCloseAndDuplicateGateTest(unittest.TestCase):
    def test_parse_args_close_superseded_default_and_opt_out(self) -> None:
        self.assertTrue(audit.parse_args([]).close_superseded)
        self.assertFalse(audit.parse_args(["--no-close-superseded"]).close_superseded)

    def test_replaces_title_parsing_and_normalization(self) -> None:
        cases = (
            ("Fix HUD layout (Replaces #3908)", 3908, "fix hud layout"),
            ("Fix HUD layout [Replaces #3845]", 3845, "fix hud layout"),
            ("Fix HUD layout Replaces #3936", 3936, "fix hud layout"),
            ("Fix HUD layout - Replaces #410", 410, "fix hud layout"),
            ("[WIP] Fix HUD layout (replaces #3908)", 3908, "fix hud layout"),
            ("Draft: Fix HUD layout [Replaces #3845]", 3845, "fix hud layout"),
            ("Fix HUD layout (Supersedes #3908)", 3908, "fix hud layout"),
            ("Fix HUD layout [Supersedes #3845]", 3845, "fix hud layout"),
            ("Fix HUD layout Supersedes #3936", 3936, "fix hud layout"),
            ("Fix HUD layout - Supersedes #410", 410, "fix hud layout"),
            ("[WIP] Fix HUD layout (supersedes #3908)", 3908, "fix hud layout"),
            ("Draft: Fix HUD layout [Supersedes #3845]", 3845, "fix hud layout"),
        )
        for title, expected_num, expected_norm in cases:
            with self.subTest(title=title):
                self.assertEqual(audit.extract_replaces_pr_number(title), expected_num)
                self.assertEqual(audit.normalize_pr_title(title), expected_norm)

        # Non-trailing or non-PR phrases are not parsed or stripped.
        self.assertIsNone(audit.extract_replaces_pr_number("Replaces old renderer with Filament"))
        self.assertIsNone(audit.extract_replaces_pr_number("Replaces #123 in docs"))
        self.assertIsNone(audit.extract_replaces_pr_number("Supersedes old renderer with Filament"))
        self.assertIsNone(audit.extract_replaces_pr_number("Supersedes #123 in docs"))
        self.assertEqual(
            audit.normalize_pr_title("Replaces old renderer with Filament"),
            "replaces old renderer with filament",
        )
        self.assertEqual(
            audit.normalize_pr_title("Supersedes old renderer with Filament"),
            "supersedes old renderer with filament",
        )

        # Snapshots and candidates auto-populate replaces_pr_number and ignore self-references.
        snap = make_pr(number=3970, title="Fix HUD layout (Replaces #3936)")
        self.assertEqual(snap.replaces_pr_number, 3936)
        snap_sup = make_pr(number=3971, title="Fix HUD layout (Supersedes #3936)")
        self.assertEqual(snap_sup.replaces_pr_number, 3936)
        self_ref = make_pr(number=3970, title="Fix HUD layout (Replaces #3970)")
        self.assertIsNone(self_ref.replaces_pr_number)
        self_ref_sup = make_pr(number=3971, title="Fix HUD layout (Supersedes #3971)")
        self.assertIsNone(self_ref_sup.replaces_pr_number)

        cand = audit.DuplicatePrCandidate(
            number=3908,
            title="Improve chat scroll [Replaces #3845]",
            base_ref_name="main",
            is_draft=False,
            in_merge_queue=False,
            changed_files=("app/Chat.kt",),
            files_complete=True,
        )
        self.assertEqual(cand.replaces_pr_number, 3845)

        cand_sup = audit.DuplicatePrCandidate(
            number=3909,
            title="Improve chat scroll [Supersedes #3845]",
            base_ref_name="main",
            is_draft=False,
            in_merge_queue=False,
            changed_files=("app/Chat.kt",),
            files_complete=True,
        )
        self.assertEqual(cand_sup.replaces_pr_number, 3845)

    def test_detect_duplicate_prs_unions_replaces_target_and_shared_targets(self) -> None:
        # Viable replacement #3908 becomes canonical over open non-queued target #3845
        # even with different title & disjoint files.
        pr_3845 = make_pr(
            number=3845,
            title="Original chat scrolling fix",
            changed_files=("app/ChatA.kt",),
        )
        pr_3908 = make_pr(
            number=3908,
            title="Reworked chat scroll behavior (Replaces #3845)",
            changed_files=("app/ChatB.kt",),
        )
        dup_map = audit.detect_duplicate_prs([pr_3845, pr_3908])
        self.assertNotIn(3908, dup_map)
        self.assertIn(3845, dup_map)
        self.assertEqual(dup_map[3845].canonical_pr_number, 3908)
        self.assertTrue(dup_map[3845].matched_by_replaces)
        self.assertEqual(dup_map[3845].replaces_target_number, 3845)
        self.assertTrue(dup_map[3845].explicitly_superseded)
        self.assertIn("Replaces #3845", audit.format_duplicate_match_reason(dup_map[3845]))

        # Two PRs sharing the same Replaces #N target on the same base branch are unioned
        # and tie-break by PR number without marking either as explicitly superseded.
        pr_a = make_pr(number=4001, title="Attempt A (Replaces #3936)", changed_files=("app/A.kt",))
        pr_b = make_pr(number=4002, title="Attempt B [Replaces #3936]", changed_files=("app/B.kt",))
        shared_map = audit.detect_duplicate_prs([pr_a, pr_b])
        self.assertNotIn(4001, shared_map)
        self.assertIn(4002, shared_map)
        self.assertEqual(shared_map[4002].canonical_pr_number, 4001)
        self.assertTrue(shared_map[4002].matched_by_replaces)
        self.assertEqual(shared_map[4002].replaces_target_number, 3936)
        self.assertFalse(shared_map[4002].explicitly_superseded)

        # Different base branches are NOT unioned even with the same Replaces #N target.
        pr_other_base = make_pr(
            number=4003,
            title="Attempt C (Replaces #3936)",
            base_ref_name="release/1.0",
            changed_files=("app/C.kt",),
        )
        self.assertEqual(audit.detect_duplicate_prs([pr_a, pr_other_base]), {})

    def test_detect_duplicate_prs_honors_supersedes_merge_queue_health_chains_and_cycles(self) -> None:
        # 1. Viable Supersedes #N PR becomes canonical over non-queued target.
        pr_3621 = make_pr(number=3621, title="Refresh material caches", changed_files=("app/Mat.kt",))
        pr_3918 = make_pr(
            number=3918,
            title="Refresh material caches (Supersedes #3621)",
            changed_files=("app/Mat.kt",),
        )
        sup_map = audit.detect_duplicate_prs([pr_3621, pr_3918])
        self.assertNotIn(3918, sup_map)
        self.assertEqual(sup_map[3621].canonical_pr_number, 3918)
        self.assertTrue(sup_map[3621].explicitly_superseded)

        # 2. Merge-queue protection: an older target already in the merge queue stays canonical.
        queued_target = make_pr(
            number=3621,
            title="Refresh material caches",
            in_merge_queue=True,
            changed_files=("app/Mat.kt",),
        )
        queued_map = audit.detect_duplicate_prs([queued_target, pr_3918])
        self.assertNotIn(3621, queued_map)
        self.assertEqual(queued_map[3918].canonical_pr_number, 3621)
        self.assertFalse(queued_map[3918].explicitly_superseded)

        # 3. Empty or conflicting replacement must not dethrone a healthy older target.
        empty_replacement = make_pr(
            number=3918,
            title="Refresh material caches (Replaces #3621)",
            changed_files=(),
        )
        empty_map = audit.detect_duplicate_prs([pr_3621, empty_replacement])
        self.assertNotIn(3621, empty_map)
        self.assertEqual(empty_map[3918].canonical_pr_number, 3621)
        self.assertFalse(empty_map[3918].explicitly_superseded)

        conflicting_replacement = make_pr(
            number=3918,
            title="Refresh material caches (Supersedes #3621)",
            changed_files=("app/Mat.kt",),
            mergeable="CONFLICTING",
            merge_state_status="DIRTY",
        )
        conflict_map = audit.detect_duplicate_prs([pr_3621, conflicting_replacement])
        self.assertNotIn(3621, conflict_map)
        self.assertEqual(conflict_map[3918].canonical_pr_number, 3621)
        self.assertFalse(conflict_map[3918].explicitly_superseded)

        # 4. Replacement chain: #100 <- #200 (Replaces #100) <- #300 (Supersedes #200).
        chain_100 = make_pr(number=100, title="Old fix", changed_files=("app/A.kt",))
        chain_200 = make_pr(number=200, title="Mid fix (Replaces #100)", changed_files=("app/B.kt",))
        chain_300 = make_pr(number=300, title="Latest fix (Supersedes #200)", changed_files=("app/C.kt",))
        chain_map = audit.detect_duplicate_prs([chain_100, chain_200, chain_300])
        self.assertNotIn(300, chain_map)
        self.assertEqual(chain_map[200].canonical_pr_number, 300)
        self.assertTrue(chain_map[200].explicitly_superseded)
        self.assertEqual(chain_map[100].canonical_pr_number, 300)
        self.assertTrue(chain_map[100].explicitly_superseded)

        # 5. Contradictory replacement cycle tie-breaks by PR number without marking explicitly_superseded.
        cycle_a = make_pr(number=100, title="Cycle A (Replaces #200)", changed_files=("app/A.kt",))
        cycle_b = make_pr(number=200, title="Cycle B (Supersedes #100)", changed_files=("app/B.kt",))
        cycle_map = audit.detect_duplicate_prs([cycle_a, cycle_b])
        self.assertNotIn(100, cycle_map)
        self.assertEqual(cycle_map[200].canonical_pr_number, 100)
        self.assertFalse(cycle_map[200].explicitly_superseded)

        # 6. Heuristic title-only duplicate stays lowest-number canonical and is not explicitly superseded.
        heur_a = make_pr(number=500, title="Fix voice gain", changed_files=("app/V1.kt",))
        heur_b = make_pr(number=501, title="Fix voice gain", changed_files=("app/V2.kt",))
        heur_map = audit.detect_duplicate_prs([heur_a, heur_b])
        self.assertNotIn(500, heur_map)
        self.assertEqual(heur_map[501].canonical_pr_number, 500)
        self.assertFalse(heur_map[501].explicitly_superseded)

    def test_auto_close_when_replaces_target_merged_into_same_base_branch(self) -> None:
        existing_comment = audit.ExistingComment(
            database_id=8801,
            author_login="github-actions[bot]",
            created_at="2026-12-23T01:00:00Z",
            body=f"{audit.COMMENT_MARKER}\n### Automated PR Conflict & Merge Queue Triage\n\n- **Status**: `waiting`\n",
        )
        pr_3970 = make_pr(
            number=3970,
            node_id="PR_3970",
            title="Fix inventory sync (Replaces #3936)",
            changed_files=(),
            labels=(audit.LABEL_DUPLICATE_PR,),
            auto_merge_enabled=True,
            comments=(existing_comment,),
        )
        client = RecordingClient(
            merge_states={
                3936: audit.PullRequestMergeState(
                    number=3936,
                    state="MERGED",
                    merged=True,
                    base_ref_name="main",
                    merged_at="2026-12-24T00:28:33Z",
                )
            },
            active_run_ids_by_pr={3970: [51469539749]},
        )
        results = audit.audit_pull_requests(
            client=client,
            pull_requests=[pr_3970],
            required_checks=audit.DEFAULT_REQUIRED_CHECKS,
            merge_method="MERGE",
            sensitive_policy={},
        )
        self.assertEqual(len(results), 1)
        item = results[0]
        self.assertTrue(item["should_close"])
        self.assertTrue(item["closed"])
        self.assertIn("#3936", item["close_reason"] or "")
        self.assertFalse(item["enable_auto_merge"])
        self.assertFalse(item["direct_merge"])
        self.assertFalse(item["branch_updated"])
        self.assertIn(("disable_auto_merge", "PR_3970"), client.calls)
        self.assertIn(
            ("cancel_active_pr_workflow_runs", 3970, pr_3970.head_ref_oid),
            client.calls,
        )
        self.assertIn(("close_pull_request", "PR_3970"), client.calls)
        # Avoid removing duplicate-pr right before closing (prevents spurious unlabeled workflow fan-out).
        self.assertNotIn(("remove_label", 3970, audit.LABEL_DUPLICATE_PR), client.calls)
        updated_comments = [c[2] for c in client.calls if c[0] == "update_comment"]
        self.assertEqual(len(updated_comments), 1)
        self.assertIn("#### Closed as Superseded", updated_comments[0])
        self.assertIn(audit.AUTO_CLOSE_COMMENT_MARKER, updated_comments[0])
        self.assertIn("#3936", updated_comments[0])

    def test_auto_close_when_recorded_canonical_sibling_merged_into_main(self) -> None:
        bot_comment = audit.ExistingComment(
            database_id=8802,
            author_login="github-actions[bot]",
            created_at="2026-12-23T01:00:00Z",
            body=(
                f"{audit.COMMENT_MARKER}\n"
                "### Automated PR Conflict & Merge Queue Triage\n\n"
                "#### Duplicate Pull Request Detected\n"
                "- **Canonical PR**: #2797\n"
            ),
        )
        pr = make_pr(
            number=2853,
            node_id="PR_2853",
            title="Track GPU frame duration per pass",
            changed_files=(),
            labels=(audit.LABEL_DUPLICATE_PR,),
            comments=(bot_comment,),
        )
        client = RecordingClient(
            merge_states={
                2797: audit.PullRequestMergeState(
                    number=2797,
                    state="MERGED",
                    merged=True,
                    base_ref_name="main",
                )
            },
            active_run_ids_by_pr={2853: [900101]},
        )
        results = audit.audit_pull_requests(
            client=client,
            pull_requests=[pr],
            required_checks=audit.DEFAULT_REQUIRED_CHECKS,
            merge_method="MERGE",
            sensitive_policy={},
        )
        self.assertTrue(results[0]["should_close"])
        self.assertTrue(results[0]["closed"])
        self.assertIn("#2797", results[0]["close_reason"] or "")
        self.assertIn(("close_pull_request", "PR_2853"), client.calls)

        # Non-bot spoofed comment must never trigger closure.
        spoofed_comment = audit.ExistingComment(
            database_id=8803,
            author_login="random-user",
            created_at="2026-12-23T01:00:00Z",
            body=f"{audit.COMMENT_MARKER}\n- **Canonical PR**: #2797\n",
        )
        spoofed_pr = make_pr(number=2854, node_id="PR_2854", comments=(spoofed_comment,))
        client2 = RecordingClient(merge_states=client.merge_states)
        results2 = audit.audit_pull_requests(
            client=client2,
            pull_requests=[spoofed_pr],
            required_checks=audit.DEFAULT_REQUIRED_CHECKS,
            merge_method="MERGE",
            sensitive_policy={},
        )
        self.assertFalse(results2[0]["should_close"])
        self.assertNotIn(("close_pull_request", "PR_2854"), client2.calls)

    def test_merged_reference_does_not_close_residual_or_truncated_diff(self) -> None:
        merged = audit.PullRequestMergeState(number=3936, state="MERGED", merged=True, base_ref_name="main")
        comment = audit.ExistingComment(database_id=9901, author_login="github-actions[bot]", created_at="2026-12-23T01:00:00Z", body=f"{audit.COMMENT_MARKER}\n- **Canonical PR**: #3936\n")
        # Outbound Replaces #N still requires empty diff; truncated file lists always fail closed.
        for title, comments, files, complete in (
            ("Fix archive (Replaces #3936)", (), ("core/UniqueRegression.kt",), True),
            ("Fix archive (Replaces #3936)", (), (), False),
            ("Fix archive", (comment,), (), False),
        ):
            with self.subTest(title=title, files=files, complete=complete):
                pr = make_pr(title=title, changed_files=files, files_complete=complete, comments=comments)
                self.assertIsNone(audit.evaluate_superseded_closure(pr, None, lambda _: merged))
        # Recorded canonical sibling merged into main now qualifies even when changed_files is non-empty (files_complete=True).
        non_empty_canonical_pr = make_pr(
            title="Fix archive",
            changed_files=("core/UniqueRegression.kt",),
            files_complete=True,
            comments=(comment,),
        )
        reason = audit.evaluate_superseded_closure(non_empty_canonical_pr, None, lambda _: merged)
        self.assertIsNotNone(reason)
        self.assertIn("#3936", reason or "")

    def test_auto_close_zero_changed_files_when_labeled_duplicate_pr(self) -> None:
        empty_dup = make_pr(
            number=3990,
            node_id="PR_3990",
            labels=(audit.LABEL_DUPLICATE_PR,),
            changed_files=(),
            files_complete=True,
        )
        client = RecordingClient()
        results = audit.audit_pull_requests(
            client=client,
            pull_requests=[empty_dup],
            required_checks=audit.DEFAULT_REQUIRED_CHECKS,
            merge_method="MERGE",
            sensitive_policy={},
        )
        self.assertTrue(results[0]["should_close"])
        self.assertTrue(results[0]["closed"])
        self.assertIn(("close_pull_request", "PR_3990"), client.calls)

        # Truncated file list or missing duplicate-pr label must NOT close.
        for label, overrides in (
            ("truncated_files", {"labels": (audit.LABEL_DUPLICATE_PR,), "changed_files": (), "files_complete": False}),
            ("not_labeled_duplicate", {"labels": (), "changed_files": (), "files_complete": True}),
            ("preserve_duplicate_state_no_siblings", {"labels": (audit.LABEL_DUPLICATE_PR,), "changed_files": (), "files_complete": True}),
        ):
            with self.subTest(case=label):
                pr_guard = make_pr(number=3991, node_id="PR_3991", **overrides)
                c_guard = RecordingClient()
                res_guard = audit.audit_pull_requests(
                    client=c_guard,
                    pull_requests=[pr_guard],
                    required_checks=audit.DEFAULT_REQUIRED_CHECKS,
                    merge_method="MERGE",
                    sensitive_policy={},
                    preserve_duplicate_state=(label == "preserve_duplicate_state_no_siblings"),
                )
                self.assertFalse(res_guard[0]["should_close"])
                self.assertNotIn(("close_pull_request", "PR_3991"), c_guard.calls)

    def test_open_canonical_and_fail_closed_guards_prevent_closure(self) -> None:
        # 1. Canonical sibling still open -> NEVER close, even if labeled duplicate-pr with 0 files.
        canonical = make_pr(number=3936, node_id="PR_3936", title="Fix sync", changed_files=("app/A.kt", "app/B.kt"))
        dup_empty = make_pr(
            number=3970,
            node_id="PR_3970",
            title="Fix sync (Replaces #3936)",
            labels=(audit.LABEL_DUPLICATE_PR,),
            changed_files=(),
            files_complete=True,
        )
        client_open = RecordingClient(
            merge_states={
                3936: audit.PullRequestMergeState(number=3936, state="OPEN", merged=False, base_ref_name="main")
            }
        )
        res_open = audit.audit_pull_requests(
            client=client_open,
            pull_requests=[canonical, dup_empty],
            required_checks=audit.DEFAULT_REQUIRED_CHECKS,
            merge_method="MERGE",
            sensitive_policy={},
        )
        by_num = {r["number"]: r for r in res_open}
        self.assertFalse(by_num[3936]["should_close"])
        self.assertFalse(by_num[3970]["should_close"])
        self.assertEqual([c for c in client_open.calls if c[0] == "close_pull_request"], [])

        # 2. Target closed without merging, merged into different base, unverified (None), in merge queue, or --no-close-superseded.
        guard_cases = (
            (
                "target_closed_unmerged",
                make_pr(number=3970, node_id="PR_3970", title="Fix sync (Replaces #3936)"),
                {3936: audit.PullRequestMergeState(number=3936, state="CLOSED", merged=False, base_ref_name="main")},
                True,
            ),
            (
                "target_merged_different_base",
                make_pr(number=3970, node_id="PR_3970", title="Fix sync (Replaces #3936)", base_ref_name="main"),
                {3936: audit.PullRequestMergeState(number=3936, state="MERGED", merged=True, base_ref_name="release/1.0")},
                True,
            ),
            (
                "target_unverified_none",
                make_pr(number=3970, node_id="PR_3970", title="Fix sync (Replaces #3936)"),
                {},
                True,
            ),
            (
                "in_merge_queue",
                make_pr(number=3970, node_id="PR_3970", title="Fix sync (Replaces #3936)", in_merge_queue=True),
                {3936: audit.PullRequestMergeState(number=3936, state="MERGED", merged=True, base_ref_name="main")},
                True,
            ),
            (
                "no_close_superseded_flag",
                make_pr(number=3970, node_id="PR_3970", title="Fix sync (Replaces #3936)"),
                {3936: audit.PullRequestMergeState(number=3936, state="MERGED", merged=True, base_ref_name="main")},
                False,
            ),
        )
        for case_name, pr_case, states, close_flag in guard_cases:
            with self.subTest(case=case_name):
                c = RecordingClient(merge_states=states)
                res = audit.audit_pull_requests(
                    client=c,
                    pull_requests=[pr_case],
                    required_checks=audit.DEFAULT_REQUIRED_CHECKS,
                    merge_method="MERGE",
                    sensitive_policy={},
                    close_superseded=close_flag,
                )
                self.assertFalse(res[0]["should_close"])
                self.assertFalse(res[0]["closed"])
                self.assertEqual([call for call in c.calls if call[0] == "close_pull_request"], [])

    def test_run_cancellation_on_duplicate_label_and_github_client_filtering(self) -> None:
        # Explicitly superseded non-queued PR #3845 receives duplicate-pr and cancels active CI
        # even with non-empty diff, while viable replacement #3908 stays canonical, unlabeled,
        # and retains CI. Non-empty #3845 does not auto-close while #3908 is still open.
        pr_1 = make_pr(number=3845, node_id="PR_3845", title="Fix chat layout", changed_files=("app/A.kt", "app/B.kt"))
        pr_2 = make_pr(number=3908, node_id="PR_3908", title="Fix chat layout (Replaces #3845)", changed_files=("app/A.kt", "app/B.kt"))
        rec = RecordingClient(active_run_ids_by_pr={3845: [7001, 7002], 3908: [7003]})
        results = audit.audit_pull_requests(
            client=rec,
            pull_requests=[pr_1, pr_2],
            required_checks=audit.DEFAULT_REQUIRED_CHECKS,
            merge_method="MERGE",
            sensitive_policy={},
        )
        by_num = {r["number"]: r for r in results}
        self.assertTrue(by_num[3845]["is_duplicate"])
        self.assertEqual(by_num[3845]["duplicate_of"], 3908)
        self.assertFalse(by_num[3908]["is_duplicate"])
        self.assertIn(("cancel_active_pr_workflow_runs", 3845, pr_1.head_ref_oid), rec.calls)
        self.assertNotIn(("cancel_active_pr_workflow_runs", 3908, pr_2.head_ref_oid), rec.calls)
        self.assertIn(audit.LABEL_DUPLICATE_PR, by_num[3845]["desired_labels"])
        self.assertNotIn(audit.LABEL_DUPLICATE_PR, by_num[3908]["desired_labels"])
        self.assertFalse(by_num[3845]["should_close"])
        self.assertTrue(any("cancel 2 active pull_request workflow run(s)" in a for a in by_num[3845]["actions"]))
        self.assertFalse(any("cancel" in a and "workflow run" in a for a in by_num[3908]["actions"]))

        # Non-empty heuristic duplicate with an open viable canonical sibling receives duplicate-pr
        # and cancels competing CI runs while staying open; canonical #3850 stays unlabeled and keeps CI.
        heur_1 = make_pr(number=3850, node_id="PR_3850", title="Fix chat layout", changed_files=("app/A.kt", "app/B.kt"))
        heur_2 = make_pr(number=3910, node_id="PR_3910", title="Fix chat layout", changed_files=("app/A.kt", "app/B.kt"))
        rec_heur = RecordingClient(active_run_ids_by_pr={3850: [8001], 3910: [8002]})
        heur_results = audit.audit_pull_requests(
            client=rec_heur,
            pull_requests=[heur_1, heur_2],
            required_checks=audit.DEFAULT_REQUIRED_CHECKS,
            merge_method="MERGE",
            sensitive_policy={},
        )
        heur_by_num = {r["number"]: r for r in heur_results}
        self.assertTrue(heur_by_num[3910]["is_duplicate"])
        self.assertEqual(heur_by_num[3910]["duplicate_of"], 3850)
        self.assertIn(audit.LABEL_DUPLICATE_PR, heur_by_num[3910]["desired_labels"])
        self.assertNotIn(audit.LABEL_DUPLICATE_PR, heur_by_num[3850]["desired_labels"])
        self.assertIn(("cancel_active_pr_workflow_runs", 3910, heur_2.head_ref_oid), rec_heur.calls)
        self.assertNotIn(("cancel_active_pr_workflow_runs", 3850, heur_1.head_ref_oid), rec_heur.calls)
        self.assertFalse(heur_by_num[3910]["should_close"])
        self.assertTrue(any("cancel 1 active pull_request workflow run(s)" in a for a in heur_by_num[3910]["actions"]))
        self.assertFalse(any("cancel" in a and "workflow run" in a for a in heur_by_num[3850]["actions"]))

        # Supersedes #N cancels active CI on the superseded non-queued target, while a merge-queue
        # target stays canonical, unlabeled, and retains CI.
        sup_old = make_pr(number=3621, node_id="PR_3621", title="Refresh materials", changed_files=("app/M.kt",))
        sup_new = make_pr(number=3918, node_id="PR_3918", title="Refresh materials (Supersedes #3621)", changed_files=("app/M.kt",))
        rec_sup = RecordingClient(active_run_ids_by_pr={3621: [9001, 9002], 3918: [9003]})
        sup_results = audit.audit_pull_requests(
            client=rec_sup,
            pull_requests=[sup_old, sup_new],
            required_checks=audit.DEFAULT_REQUIRED_CHECKS,
            merge_method="MERGE",
            sensitive_policy={},
        )
        sup_by_num = {r["number"]: r for r in sup_results}
        self.assertTrue(sup_by_num[3621]["is_duplicate"])
        self.assertEqual(sup_by_num[3621]["duplicate_of"], 3918)
        self.assertIn(audit.LABEL_DUPLICATE_PR, sup_by_num[3621]["desired_labels"])
        self.assertNotIn(audit.LABEL_DUPLICATE_PR, sup_by_num[3918]["desired_labels"])
        self.assertIn(("cancel_active_pr_workflow_runs", 3621, sup_old.head_ref_oid), rec_sup.calls)
        self.assertNotIn(("cancel_active_pr_workflow_runs", 3918, sup_new.head_ref_oid), rec_sup.calls)

        queued_old = make_pr(
            number=3621,
            node_id="PR_3621",
            title="Refresh materials",
            in_merge_queue=True,
            changed_files=("app/M.kt",),
        )
        rec_queued = RecordingClient(active_run_ids_by_pr={3621: [9101], 3918: [9102]})
        queued_results = audit.audit_pull_requests(
            client=rec_queued,
            pull_requests=[queued_old, sup_new],
            required_checks=audit.DEFAULT_REQUIRED_CHECKS,
            merge_method="MERGE",
            sensitive_policy={},
        )
        queued_by_num = {r["number"]: r for r in queued_results}
        self.assertFalse(queued_by_num[3621]["is_duplicate"])
        self.assertTrue(queued_by_num[3918]["is_duplicate"])
        self.assertEqual(queued_by_num[3918]["duplicate_of"], 3621)
        self.assertNotIn(audit.LABEL_DUPLICATE_PR, queued_by_num[3621]["desired_labels"])
        self.assertIn(audit.LABEL_DUPLICATE_PR, queued_by_num[3918]["desired_labels"])
        self.assertNotIn(("cancel_active_pr_workflow_runs", 3621, queued_old.head_ref_oid), rec_queued.calls)
        self.assertIn(("cancel_active_pr_workflow_runs", 3918, sup_new.head_ref_oid), rec_queued.calls)

        # GitHubClient.cancel_active_pr_workflow_runs filters only active pull_request runs and ignores 409.
        requests_made: list[tuple[str, str]] = []

        class FakeActionsClient(audit.GitHubClient):
            def _request_json(self, method: str, url: str, payload: dict[str, Any] | None = None) -> Any:
                requests_made.append((method, url))
                if method == "GET":
                    return {
                        "workflow_runs": [
                            {"id": 101, "event": "pull_request", "status": "in_progress", "head_sha": "abc123",
                             "pull_requests": [{"number": 3970, "head": {"sha": "abc123"}}]},
                            {"id": 102, "event": "pull_request", "status": "queued", "head_sha": "abc123",
                             "pull_requests": [{"number": 3970, "head": {"sha": "abc123"}}]},
                            {"id": 103, "event": "pull_request", "status": "completed", "head_sha": "abc123",
                             "pull_requests": [{"number": 3970, "head": {"sha": "abc123"}}]},
                            {"id": 104, "event": "push", "status": "in_progress", "head_sha": "abc123",
                             "pull_requests": [{"number": 3970, "head": {"sha": "abc123"}}]},
                            {"id": 105, "event": "pull_request", "status": "waiting", "head_sha": "abc123",
                             "pull_requests": [{"number": 3970, "head": {"sha": "abc123"}}]},
                            {"id": 106, "event": "pull_request", "status": "queued", "head_sha": "abc123",
                             "pull_requests": [{"number": 3971, "head": {"sha": "abc123"}}]},
                            {"id": 107, "event": "pull_request", "status": "queued", "head_sha": "different",
                             "pull_requests": [{"number": 3970, "head": {"sha": "different"}}]},
                            {"id": 108, "event": "pull_request", "status": "queued", "head_sha": "abc123", "pull_requests": []},
                            {"id": 109, "event": "pull_request", "status": "queued", "head_sha": "abc123",
                             "pull_requests": [{"number": 3970, "head": {"sha": "abc123"}}, {"number": 3971, "head": {"sha": "abc123"}}]},
                        ]
                    }
                if url.endswith("/105/cancel"):
                    raise RuntimeError("GitHub API POST failed (409): Cannot cancel")
                return {}

        gh = FakeActionsClient(repo="Kaleaon/Linkpoint-Android", token="test-token")
        with redirect_stderr(io.StringIO()):
            cancelled = gh.cancel_active_pr_workflow_runs(3970, "abc123")
        self.assertEqual(cancelled, [101, 102])
        post_urls = [url for method, url in requests_made if method == "POST"]
        self.assertEqual(len(post_urls), 3)
        self.assertTrue(any(url.endswith("/101/cancel") for url in post_urls))
        self.assertTrue(any(url.endswith("/102/cancel") for url in post_urls))
        self.assertTrue(any(url.endswith("/105/cancel") for url in post_urls))

    def test_fork_title_and_file_overlap_cannot_suppress_same_repo_pr(self) -> None:
        files = ("app/A.kt", "app/B.kt", "app/C.kt")
        fork = make_pr(number=3969, title="Fix inventory sync", changed_files=files, is_cross_repository=True)
        target = make_pr(number=3970, title="Fix inventory sync", changed_files=files)
        candidate = audit.DuplicatePrCandidate(
            number=fork.number, title=fork.title, base_ref_name=fork.base_ref_name,
            is_draft=False, in_merge_queue=False, changed_files=fork.changed_files,
            files_complete=True, mergeable="MERGEABLE", is_cross_repository=True,
        )
        self.assertEqual(audit.detect_duplicate_prs([target, fork]), {})
        self.assertEqual(audit.detect_duplicate_prs([target, candidate]), {})
        same_repo = make_pr(number=3971, title="Fix inventory sync", changed_files=files)
        self.assertIn(same_repo.number, audit.detect_duplicate_prs([target, fork, same_repo]))

    def test_fork_replacement_title_cannot_supersede_unrelated_pr(self) -> None:
        target = make_pr(number=3970, title="Fix inventory sync", changed_files=("app/A.kt",))
        fork = make_pr(
            number=3990, title="Unrelated feature (Supersedes #3970)",
            changed_files=("app/B.kt",), is_cross_repository=True,
        )
        candidate = audit.DuplicatePrCandidate(
            number=fork.number, title=fork.title, base_ref_name=fork.base_ref_name,
            is_draft=False, in_merge_queue=False, changed_files=fork.changed_files,
            files_complete=True, mergeable="MERGEABLE", is_cross_repository=True,
        )
        self.assertEqual(audit.detect_duplicate_prs([target, fork]), {})
        self.assertEqual(audit.detect_duplicate_prs([target, candidate]), {})

    def test_apply_actions_executes_close_and_cancel_when_live_and_logs_only_when_dry_run(self) -> None:
        pr = make_pr(number=12345, node_id="PR_12345", changed_files=("app/Unique.kt",))
        plan = audit.AuditActionPlan(close_pr=True, close_reason="superseded by #999", cancel_workflow_runs=True)

        live_client = RecordingClient(active_run_ids_by_pr={12345: [99]})
        live_actions = audit.apply_actions(live_client, pr, plan, "MERGE", dry_run=False)
        self.assertIn(("cancel_active_pr_workflow_runs", 12345, pr.head_ref_oid), live_client.calls)
        self.assertIn(("close_pull_request", "PR_12345"), live_client.calls)
        self.assertTrue(any("cancel 1 active pull_request workflow run(s)" in a for a in live_actions))
        self.assertTrue(any("close PR (superseded by #999)" in a for a in live_actions))

        dry_client = RecordingClient(active_run_ids_by_pr={12345: [99]})
        dry_actions = audit.apply_actions(dry_client, pr, plan, "MERGE", dry_run=True)
        self.assertEqual(dry_client.calls, [])
        self.assertTrue(any("[dry-run] cancel active pull_request workflow runs" in a for a in dry_actions))
        self.assertTrue(any("[dry-run] close PR (superseded by #999)" in a for a in dry_actions))

    def test_dry_run_flags_duplicates_and_superseded_closure_without_mutating(self) -> None:
        pr_3845 = make_pr(number=3845, node_id="PR_3845", title="Refactor voice controls")
        pr_3908 = make_pr(number=3908, node_id="PR_3908", title="Refactor voice controls (Replaces #3845)")
        pr_3970 = make_pr(
            number=3970,
            node_id="PR_3970",
            title="Fix inventory sync (Replaces #3936)",
            changed_files=(),
            labels=(audit.LABEL_DUPLICATE_PR,),
        )
        client = RecordingClient(
            merge_states={
                3936: audit.PullRequestMergeState(number=3936, state="MERGED", merged=True, base_ref_name="main")
            }
        )
        results = audit.audit_pull_requests(
            client=client,
            pull_requests=[pr_3845, pr_3908, pr_3970],
            required_checks=audit.DEFAULT_REQUIRED_CHECKS,
            merge_method="MERGE",
            sensitive_policy={},
            dry_run=True,
        )
        by_num = {r["number"]: r for r in results}
        # #3845 is detected as explicitly superseded by canonical #3908; #3970 is flagged for closure because #3936 merged.
        self.assertTrue(by_num[3845]["is_duplicate"])
        self.assertEqual(by_num[3845]["duplicate_of"], 3908)
        self.assertFalse(by_num[3908]["is_duplicate"])
        self.assertTrue(any("[dry-run] cancel active pull_request workflow runs" in a for a in by_num[3845]["actions"]))
        self.assertFalse(any("cancel active pull_request workflow runs" in a for a in by_num[3908]["actions"]))
        self.assertTrue(by_num[3970]["should_close"])
        self.assertFalse(by_num[3970]["closed"])
        self.assertTrue(any("[dry-run] close PR (" in a for a in by_num[3970]["actions"]))
        self.assertTrue(any("[dry-run] cancel active pull_request workflow runs" in a for a in by_num[3970]["actions"]))
        # Zero mutating API calls were executed in dry-run mode.
        self.assertEqual(client.calls, [])

        summary = audit.format_step_summary(results, dry_run=True)
        self.assertIn("### Superseded Pull Requests (Dry-Run — Would Close)", summary)
        self.assertIn("PR #3970", summary)

        # #5127 added a distinct draft summary. Preserve it alongside live auto-closed superseded PRs.
        draft_result = {
            "number": 5050,
            "is_draft": True,
            "classification": "conflicting",
            "head_ref_name": "dot/draft",
            "desired_labels": [audit.LABEL_MERGE_CONFLICT, audit.LABEL_STALE_BRANCH],
        }
        mixed_summary = audit.format_step_summary([*results, draft_result], dry_run=False)
        self.assertIn("### Auto-Closed Superseded Pull Requests", mixed_summary)
        self.assertIn("### Draft Pull Requests", mixed_summary)
        self.assertIn("| `dot/` | 1 | 1 | 1 |", mixed_summary)
        self.assertIn("#5050", mixed_summary)

    def test_duplicate_ci_gating_workflows_fail_closed_and_preserve_guardrails(self) -> None:
        def load_wf(rel_path: str) -> dict[str, Any]:
            wf_path = REPO_ROOT / rel_path
            raw = wf_path.read_text(encoding="utf-8")
            self.assertNotIn("pull_request_target", raw)
            ruby_extract = subprocess.run(
                [
                    "ruby",
                    "-ryaml",
                    "-rjson",
                    "-e",
                    (
                        'wf = YAML.safe_load(File.read(ARGV[0], encoding: "UTF-8"), '
                        "permitted_classes: [Symbol], aliases: true); "
                        "puts JSON.generate(wf)"
                    ),
                    str(wf_path),
                ],
                capture_output=True,
                text=True,
                check=True,
            )
            parsed = json.loads(ruby_extract.stdout)
            self.assertIsInstance(parsed, dict)
            return parsed

        pr_audit_wf = load_wf(".github/workflows/pr-audit.yml")
        self.assertEqual(
            pr_audit_wf["jobs"]["audit-open-prs"]["permissions"].get("actions"),
            "write",
        )

        ci_wf = load_wf(".github/workflows/ci.yml")
        ci_on = ci_wf.get("on", ci_wf.get("true"))
        ci_event_types = ci_on["pull_request"]["types"]
        self.assertEqual(set(ci_event_types), {"opened", "synchronize", "reopened", "ready_for_review", "closed"})
        self.assertNotIn("concurrency", ci_wf)
        ci_jobs = ci_wf["jobs"]
        verify_if = str(ci_jobs["verify"].get("if") or "")
        self.assertNotIn("duplicate-pr", verify_if)
        self.assertNotIn("label", verify_if)
        ci_group_expr = str((ci_jobs["verify"].get("concurrency") or {}).get("group") or "")
        guardrails_conc = ci_jobs["main-static-guardrails"].get("concurrency") or {}
        self.assertIn("github.run_id", str(guardrails_conc.get("group") or ""))
        self.assertIs(guardrails_conc.get("cancel-in-progress"), False)
        eval_group = WorkflowConfigTest._eval_gha_concurrency_group

        # Label-only changes have no CI run and cannot take its concurrency slot.
        for action in ("labeled", "unlabeled"):
            self.assertNotIn(action, ci_event_types)
        # Every eligible code event verifies even if duplicate-pr is present;
        # dedicated Sensitive/OpenSim gates still reject duplicates below.
        for action in ("opened", "synchronize", "reopened", "ready_for_review"):
            with self.subTest(action=action):
                ctx = {
                    "github": {
                        "workflow": "CI",
                        "event_name": "pull_request",
                        "ref": "refs/pull/42/merge",
                        "event": {
                            "action": action,
                            "pull_request": {
                                "number": 42,
                                "draft": False,
                                "state": "open",
                                "merged": False,
                                "labels": [{"name": "duplicate-pr"}],
                            },
                        },
                    },
                }
                self.assertIn(action, ci_event_types)
                self.assertEqual(eval_group(ci_group_expr, ctx), "ci-CI-42")
                self.assertEqual(eval_group("${{ " + verify_if + " }}", ctx), "True")
        self.assertEqual(
            eval_group(
                ci_group_expr,
                {"github": {"workflow": "CI", "event_name": "workflow_dispatch", "run_id": 5006, "ref": "refs/heads/main", "event": {}}},
            ),
            "ci-dispatch-5006",
        )
        self.assertEqual(
            eval_group(
                ci_group_expr,
                {"github": {"workflow": "CI", "event_name": "push", "ref": "refs/heads/main", "event": {}}},
            ),
            "ci-CI-refs/heads/main",
        )

        opensim_wf = load_wf(".github/workflows/opensim-live.yml")
        opensim_on = opensim_wf.get("on", opensim_wf.get("true"))
        self.assertIn("labeled", opensim_on["pull_request"]["types"])
        self.assertIn("unlabeled", opensim_on["pull_request"]["types"])
        opensim_group_expr = str((opensim_wf.get("concurrency") or {}).get("group") or "")
        self.assertEqual(
            eval_group(
                opensim_group_expr,
                {
                    "github": {
                        "workflow": "OpenSim Live Tests",
                        "event_name": "pull_request",
                        "run_id": 6001,
                        "ref": "refs/pull/42/merge",
                        "event": {
                            "action": "labeled",
                            "label": {"name": "auto-merge-excluded"},
                            "pull_request": {"number": 42},
                        },
                    }
                },
            ),
            "opensim-live-noop-6001",
        )
        self.assertEqual(
            eval_group(
                opensim_group_expr,
                {
                    "github": {
                        "workflow": "OpenSim Live Tests",
                        "event_name": "pull_request",
                        "run_id": 6002,
                        "ref": "refs/pull/42/merge",
                        "event": {
                            "action": "labeled",
                            "label": {"name": "duplicate-pr"},
                            "pull_request": {"number": 42},
                        },
                    }
                },
            ),
            "opensim-live-OpenSim Live Tests-pull_request-42",
        )
        self.assertEqual(
            eval_group(
                opensim_group_expr,
                {
                    "github": {
                        "workflow": "OpenSim Live Tests",
                        "event_name": "pull_request",
                        "run_id": 6003,
                        "ref": "refs/pull/42/merge",
                        "event": {
                            "action": "labeled",
                            "label": {"name": "run-opensim-benchmarks"},
                            "pull_request": {"number": 42},
                        },
                    }
                },
            ),
            "opensim-live-OpenSim Live Tests-pull_request-42",
        )
        self.assertEqual(
            eval_group(
                opensim_group_expr,
                {
                    "github": {
                        "workflow": "OpenSim Live Tests",
                        "event_name": "merge_group",
                        "run_id": 6004,
                        "ref": "refs/heads/gh-readonly-queue/main/pr-42-abc",
                        "event": {},
                    }
                },
            ),
            "opensim-live-OpenSim Live Tests-merge_group-refs/heads/gh-readonly-queue/main/pr-42-abc",
        )
        opensim_caller = opensim_wf["jobs"]["opensim-live"]
        self.assertEqual(opensim_caller.get("uses"), "./.github/workflows/reusable-opensim-live.yml")
        opensim_caller_if = str(opensim_caller.get("if") or "")
        self.assertIn("github.event.action != 'labeled'", opensim_caller_if)
        self.assertIn("github.event.action != 'unlabeled'", opensim_caller_if)
        self.assertIn("github.event.label.name == 'duplicate-pr'", opensim_caller_if)
        self.assertIn("github.event.label.name == 'run-opensim-benchmarks'", opensim_caller_if)

        reusable_opensim_wf = load_wf(".github/workflows/reusable-opensim-live.yml")
        opensim_job = reusable_opensim_wf["jobs"]["opensim-live-gate"]
        self.assertNotIn("duplicate-pr", str(opensim_job.get("if") or ""))
        self.assertNotIn("labeled", str(opensim_job.get("if") or ""))
        first_opensim_step = opensim_job["steps"][0]
        self.assertIn("duplicate-pr", str(first_opensim_step.get("if") or ""))
        self.assertIn("exit 1", str(first_opensim_step.get("run") or ""))
        self.assertTrue(str(opensim_job["steps"][1].get("uses") or "").startswith("actions/checkout@"))

        sensitive_wf = load_wf(".github/workflows/sensitive-path-gate.yml")
        sensitive_on = sensitive_wf.get("on", sensitive_wf.get("true"))
        self.assertIn("labeled", sensitive_on["pull_request"]["types"])
        self.assertIn("unlabeled", sensitive_on["pull_request"]["types"])
        sensitive_group_expr = str((sensitive_wf.get("concurrency") or {}).get("group") or "")
        self.assertEqual(
            eval_group(
                sensitive_group_expr,
                {
                    "github": {
                        "event_name": "pull_request",
                        "run_id": 7001,
                        "ref": "refs/pull/42/merge",
                        "event": {
                            "action": "labeled",
                            "label": {"name": "merge-conflict"},
                            "pull_request": {"number": 42},
                        },
                    }
                },
            ),
            "sensitive-path-gate-noop-7001",
        )
        self.assertEqual(
            eval_group(
                sensitive_group_expr,
                {
                    "github": {
                        "event_name": "pull_request",
                        "run_id": 7002,
                        "ref": "refs/pull/42/merge",
                        "event": {
                            "action": "labeled",
                            "label": {"name": "duplicate-pr"},
                            "pull_request": {"number": 42},
                        },
                    }
                },
            ),
            "sensitive-path-gate-42",
        )
        self.assertEqual(
            eval_group(
                sensitive_group_expr,
                {
                    "github": {
                        "event_name": "pull_request_review",
                        "run_id": 7003,
                        "ref": "refs/pull/42/merge",
                        "event": {
                            "action": "submitted",
                            "pull_request": {"number": 42},
                        },
                    }
                },
            ),
            "sensitive-path-gate-42",
        )
        sensitive_caller = sensitive_wf["jobs"]["sensitive-path-gate"]
        self.assertEqual(sensitive_caller.get("uses"), "./.github/workflows/reusable-sensitive-path-gate.yml")
        sensitive_caller_if = str(sensitive_caller.get("if") or "")
        self.assertIn("github.event.action != 'labeled'", sensitive_caller_if)
        self.assertIn("github.event.action != 'unlabeled'", sensitive_caller_if)
        self.assertIn("github.event.label.name == 'duplicate-pr'", sensitive_caller_if)

        reusable_sensitive_wf = load_wf(".github/workflows/reusable-sensitive-path-gate.yml")
        sensitive_job = reusable_sensitive_wf["jobs"]["sensitive-path-gate"]
        self.assertNotIn("duplicate-pr", str(sensitive_job.get("if") or ""))
        self.assertNotIn("labeled", str(sensitive_job.get("if") or ""))
        first_sensitive_step = sensitive_job["steps"][0]
        self.assertIn("duplicate-pr", str(first_sensitive_step.get("if") or ""))
        self.assertIn("exit 1", str(first_sensitive_step.get("run") or ""))
        self.assertTrue(str(sensitive_job["steps"][1].get("uses") or "").startswith("actions/checkout@"))

    def test_fetch_recent_merged_pull_requests_bounded_pagination_and_fail_closed(self) -> None:
        pages_queried: list[str | None] = []

        class PagedMergedClient(audit.GitHubClient):
            def __init__(self, responses: list[Any]) -> None:
                super().__init__(repo="Kaleaon/Linkpoint-Android", token="test-token")
                self._responses = list(responses)

            def graphql(self, query: str, variables: dict[str, Any]) -> dict[str, Any]:
                pages_queried.append(variables.get("cursor"))
                nxt = self._responses.pop(0)
                if isinstance(nxt, Exception):
                    raise nxt
                return nxt

        page_1 = {
            "repository": {
                "pullRequests": {
                    "pageInfo": {"hasNextPage": True, "endCursor": "c1"},
                    "nodes": [
                        {
                            "number": 4941,
                            "title": "Fix avatar shader (Replaces #3912)",
                            "baseRefName": "main",
                            "merged": True,
                            "mergedAt": "2026-12-25T14:23:43Z",
                        },
                        {
                            "number": 4940,
                            "title": "Other branch fix (Replaces #3912)",
                            "baseRefName": "release/1.0",
                            "merged": True,
                            "mergedAt": "2026-12-25T15:00:00Z",
                        },
                    ],
                }
            }
        }
        page_2 = {
            "repository": {
                "pullRequests": {
                    "pageInfo": {"hasNextPage": True, "endCursor": "c2"},
                    "nodes": [
                        {
                            "number": 4930,
                            "title": "Fix hud sync [Supersedes #3800]",
                            "baseRefName": "main",
                            "merged": True,
                            "mergedAt": "2026-12-24T10:00:00Z",
                        },
                        {
                            "number": 4929,
                            "title": "Self ref (Replaces #4929)",
                            "baseRefName": "main",
                            "merged": True,
                            "mergedAt": "2026-12-24T09:00:00Z",
                        },
                    ],
                }
            }
        }
        client = PagedMergedClient([page_1, page_2])
        merged = client.fetch_recent_merged_pull_requests("main", max_pages=2)
        self.assertIsNotNone(merged)
        assert merged is not None
        self.assertEqual(pages_queried, [None, "c1"])
        self.assertEqual([m.number for m in merged], [4941, 4930, 4929])
        inbound = audit.build_inbound_merged_replacements(merged, base_branch="main")
        self.assertEqual(set(inbound.keys()), {3912, 3800})
        self.assertEqual(inbound[3912].number, 4941)
        self.assertEqual(inbound[3800].number, 4930)

        # Tie-breaking prefers latest merged_at then highest PR number.
        older = audit.PullRequestMergeState(
            number=4900,
            state="MERGED",
            merged=True,
            base_ref_name="main",
            merged_at="2026-12-24T00:00:00Z",
            title="Attempt 1 (Replaces #3912)",
        )
        newer = audit.PullRequestMergeState(
            number=4941,
            state="MERGED",
            merged=True,
            base_ref_name="main",
            merged_at="2026-12-25T14:23:43Z",
            title="Attempt 2 (Replaces #3912)",
        )
        inbound_tie = audit.build_inbound_merged_replacements([older, newer], base_branch="main")
        self.assertEqual(inbound_tie[3912].number, 4941)

        # Fail-closed cases: GraphQL error, missing repository, missing endCursor before max_pages.
        fail_cases = (
            ("graphql_error", [RuntimeError("502 Bad Gateway")]),
            ("missing_repo", [{"repository": None}]),
            (
                "truncated_cursor",
                [
                    {
                        "repository": {
                            "pullRequests": {
                                "pageInfo": {"hasNextPage": True, "endCursor": None},
                                "nodes": [],
                            }
                        }
                    }
                ],
            ),
            (
                "page_2_error",
                [page_1, RuntimeError("rate limited")],
            ),
        )
        for case_name, responses in fail_cases:
            with self.subTest(case=case_name):
                fail_client = PagedMergedClient(responses)
                with redirect_stderr(io.StringIO()):
                    self.assertIsNone(
                        fail_client.fetch_recent_merged_pull_requests("main", max_pages=2)
                    )

    def test_inbound_merged_replacement_closes_non_empty_pr_and_keeps_heuristic_sibling_open(self) -> None:
        # Real-world scenario: PR #4941 (Replaces #3912) merged into main, while #3912 (2 files)
        # and lower-numbered heuristic sibling #3436 (60 files) remain open.
        merged_4941 = audit.PullRequestMergeState(
            number=4941,
            state="MERGED",
            merged=True,
            base_ref_name="main",
            merged_at="2026-12-25T14:23:43Z",
            title="Fix world terrain rendering (Replaces #3912)",
        )
        pr_3436 = make_pr(
            number=3436,
            node_id="PR_3436",
            title="Fix world terrain rendering",
            changed_files=tuple(f"world/src/main/kotlin/Terrain{i}.kt" for i in range(60)),
        )
        pr_3912 = make_pr(
            number=3912,
            node_id="PR_3912",
            title="Fix world terrain rendering",
            changed_files=("world/src/main/kotlin/Terrain0.kt", "world/src/main/kotlin/Terrain1.kt"),
            auto_merge_enabled=True,
        )

        # Live mode: #3912 cancels runs, records #4941 in triage comment, closes, never deletes branches;
        # non-empty heuristic sibling #3436 stays open and unlabeled.
        client = RecordingClient(
            recent_merged_prs=[merged_4941],
            active_run_ids_by_pr={3912: [991201, 991202], 3436: [993436]},
        )
        results = audit.audit_pull_requests(
            client=client,
            pull_requests=[pr_3436, pr_3912],
            required_checks=audit.DEFAULT_REQUIRED_CHECKS,
            merge_method="MERGE",
            sensitive_policy={},
        )
        by_num = {r["number"]: r for r in results}
        self.assertTrue(by_num[3912]["should_close"])
        self.assertTrue(by_num[3912]["closed"])
        self.assertIn("#4941", by_num[3912]["close_reason"] or "")
        self.assertIn(("disable_auto_merge", "PR_3912"), client.calls)
        self.assertIn(("cancel_active_pr_workflow_runs", 3912, pr_3912.head_ref_oid), client.calls)
        self.assertIn(("close_pull_request", "PR_3912"), client.calls)
        self.assertEqual([c for c in client.calls if c[0] == "delete_branch"], [])
        comments_3912 = [c[2] for c in client.calls if c[0] == "create_comment" and c[1] == 3912]
        self.assertEqual(len(comments_3912), 1)
        self.assertIn("#### Closed as Superseded", comments_3912[0])
        self.assertIn(audit.AUTO_CLOSE_COMMENT_MARKER, comments_3912[0])
        self.assertIn("#4941", comments_3912[0])

        self.assertFalse(by_num[3436]["should_close"])
        self.assertFalse(by_num[3436]["closed"])
        self.assertNotIn(audit.LABEL_DUPLICATE_PR, by_num[3436]["desired_labels"])
        self.assertNotIn(("close_pull_request", "PR_3436"), client.calls)
        self.assertNotIn(("cancel_active_pr_workflow_runs", 3436, pr_3436.head_ref_oid), client.calls)

        # Dry-run mode reports closure and cancellation without mutating GitHub.
        dry_client = RecordingClient(recent_merged_prs=[merged_4941])
        dry_results = audit.audit_pull_requests(
            client=dry_client,
            pull_requests=[pr_3436, pr_3912],
            required_checks=audit.DEFAULT_REQUIRED_CHECKS,
            merge_method="MERGE",
            sensitive_policy={},
            dry_run=True,
        )
        dry_by_num = {r["number"]: r for r in dry_results}
        self.assertTrue(dry_by_num[3912]["should_close"])
        self.assertFalse(dry_by_num[3912]["closed"])
        self.assertIn("#4941", dry_by_num[3912]["close_reason"] or "")
        self.assertEqual(dry_client.calls, [])
        dry_summary = audit.format_step_summary(dry_results, dry_run=True)
        self.assertIn("### Superseded Pull Requests (Dry-Run — Would Close)", dry_summary)
        self.assertIn("#4941", dry_summary)

        # --no-close-superseded keeps #3912 open and skips merged-PR lookup.
        opt_out_client = RecordingClient(recent_merged_prs=[merged_4941])
        opt_out_results = audit.audit_pull_requests(
            client=opt_out_client,
            pull_requests=[pr_3436, pr_3912],
            required_checks=audit.DEFAULT_REQUIRED_CHECKS,
            merge_method="MERGE",
            sensitive_policy={},
            close_superseded=False,
        )
        opt_out_by_num = {r["number"]: r for r in opt_out_results}
        self.assertFalse(opt_out_by_num[3912]["should_close"])
        self.assertEqual(opt_out_client.recent_merged_lookups, [])
        self.assertNotIn(("close_pull_request", "PR_3912"), opt_out_client.calls)

    def test_merged_replacement_propagation_explicit_chain_and_empty_diff_sibling(self) -> None:
        # 1. Explicit supersession chain: merged #4941 -> open #3912 -> open #3436 (both non-empty).
        merged_4941 = audit.PullRequestMergeState(
            number=4941,
            state="MERGED",
            merged=True,
            base_ref_name="main",
            merged_at="2026-12-25T14:23:43Z",
            title="Fix world terrain rendering (Replaces #3912)",
        )
        pr_3912 = make_pr(
            number=3912,
            node_id="PR_3912",
            title="Fix world terrain rendering (Supersedes #3436)",
            changed_files=("world/A.kt", "world/B.kt"),
        )
        pr_3436 = make_pr(
            number=3436,
            node_id="PR_3436",
            title="Fix world terrain rendering",
            changed_files=("world/A.kt", "world/C.kt"),
        )
        chain_client = RecordingClient(
            recent_merged_prs=[merged_4941],
            active_run_ids_by_pr={3912: [1001], 3436: [1002]},
        )
        chain_results = audit.audit_pull_requests(
            client=chain_client,
            pull_requests=[pr_3436, pr_3912],
            required_checks=audit.DEFAULT_REQUIRED_CHECKS,
            merge_method="MERGE",
            sensitive_policy={},
        )
        chain_by_num = {r["number"]: r for r in chain_results}
        self.assertTrue(chain_by_num[3912]["should_close"])
        self.assertTrue(chain_by_num[3436]["should_close"])
        self.assertIn("#4941", chain_by_num[3436]["close_reason"] or "")
        self.assertIn("#3912", chain_by_num[3436]["close_reason"] or "")
        self.assertIn(("close_pull_request", "PR_3912"), chain_client.calls)
        self.assertIn(("close_pull_request", "PR_3436"), chain_client.calls)

        # 2. Empty-diff duplicate sibling closes when canonical is replaced by merged PR,
        #    while non-empty heuristic sibling stays open.
        pr_canon = make_pr(
            number=3912,
            node_id="PR_3912",
            title="Fix inventory filter",
            changed_files=("app/Filter.kt",),
        )
        pr_empty_sib = make_pr(
            number=3950,
            node_id="PR_3950",
            title="Fix inventory filter",
            changed_files=(),
            files_complete=True,
        )
        pr_non_empty_sib = make_pr(
            number=3951,
            node_id="PR_3951",
            title="Fix inventory filter",
            changed_files=("app/Filter.kt", "app/Extra.kt"),
            files_complete=True,
        )
        sib_client = RecordingClient(recent_merged_prs=[merged_4941])
        sib_results = audit.audit_pull_requests(
            client=sib_client,
            pull_requests=[pr_canon, pr_empty_sib, pr_non_empty_sib],
            required_checks=audit.DEFAULT_REQUIRED_CHECKS,
            merge_method="MERGE",
            sensitive_policy={},
        )
        sib_by_num = {r["number"]: r for r in sib_results}
        self.assertTrue(sib_by_num[3912]["should_close"])
        self.assertTrue(sib_by_num[3950]["should_close"])
        self.assertIn("#4941", sib_by_num[3950]["close_reason"] or "")
        self.assertFalse(sib_by_num[3951]["should_close"])
        self.assertNotIn(("close_pull_request", "PR_3951"), sib_client.calls)

        # 3. Shared outbound Replaces #3936 target merged -> both empty-diff siblings close.
        pr_4001 = make_pr(number=4001, node_id="PR_4001", title="Attempt A (Replaces #3936)", changed_files=())
        pr_4002 = make_pr(number=4002, node_id="PR_4002", title="Attempt B (Replaces #3936)", changed_files=())
        out_client = RecordingClient(
            merge_states={
                3936: audit.PullRequestMergeState(number=3936, state="MERGED", merged=True, base_ref_name="main")
            }
        )
        out_results = audit.audit_pull_requests(
            client=out_client,
            pull_requests=[pr_4001, pr_4002],
            required_checks=audit.DEFAULT_REQUIRED_CHECKS,
            merge_method="MERGE",
            sensitive_policy={},
        )
        out_by_num = {r["number"]: r for r in out_results}
        self.assertTrue(out_by_num[4001]["should_close"])
        self.assertTrue(out_by_num[4002]["should_close"])

        # 4. Replacement cycle among open PRs terminates safely without infinite loop.
        merged_300 = audit.PullRequestMergeState(
            number=300,
            state="MERGED",
            merged=True,
            base_ref_name="main",
            title="Cycle root (Replaces #200)",
        )
        cyc_100 = make_pr(number=100, node_id="PR_100", title="A (Replaces #200)", changed_files=("app/A.kt",))
        cyc_200 = make_pr(number=200, node_id="PR_200", title="B (Replaces #100)", changed_files=("app/B.kt",))
        cyc_client = RecordingClient(recent_merged_prs=[merged_300])
        cyc_results = audit.audit_pull_requests(
            client=cyc_client,
            pull_requests=[cyc_100, cyc_200],
            required_checks=audit.DEFAULT_REQUIRED_CHECKS,
            merge_method="MERGE",
            sensitive_policy={},
        )
        cyc_by_num = {r["number"]: r for r in cyc_results}
        self.assertTrue(cyc_by_num[200]["should_close"])
        self.assertTrue(cyc_by_num[100]["should_close"])

    def test_inbound_merged_replacement_fail_closed_guards(self) -> None:
        merged_main = audit.PullRequestMergeState(
            number=4941,
            state="MERGED",
            merged=True,
            base_ref_name="main",
            title="Fix shader (Replaces #3912)",
        )
        merged_other_base = audit.PullRequestMergeState(
            number=4942,
            state="MERGED",
            merged=True,
            base_ref_name="release/1.0",
            title="Fix shader (Replaces #3912)",
        )
        closed_unmerged = audit.PullRequestMergeState(
            number=4943,
            state="CLOSED",
            merged=False,
            base_ref_name="main",
            title="Fix shader (Replaces #3912)",
        )

        # Draft PR and merge-queued PR must NEVER close.
        draft_pr = make_pr(number=3912, is_draft=True, changed_files=("world/A.kt",))
        queued_pr = make_pr(number=3912, in_merge_queue=True, changed_files=("world/A.kt",))
        normal_pr = make_pr(number=3912, changed_files=("world/A.kt",))
        inbound_main = audit.build_inbound_merged_replacements([merged_main], base_branch="main")
        self.assertIsNone(
            audit.evaluate_superseded_closure(
                draft_pr, None, lambda _: None, inbound_merged_replacements=inbound_main
            )
        )
        self.assertIsNone(
            audit.evaluate_superseded_closure(
                queued_pr, None, lambda _: None, inbound_merged_replacements=inbound_main
            )
        )
        self.assertIsNone(
            audit.evaluate_superseded_closure(
                normal_pr,
                None,
                lambda _: None,
                inbound_merged_replacements=inbound_main,
                preserve_duplicate_state=True,
            )
        )

        # Different base branch, closed-unmerged replacement, None lookup, or GraphQL exception fail closed.
        for label, client in (
            ("different_base", RecordingClient(recent_merged_prs=[merged_other_base])),
            ("closed_unmerged", RecordingClient(recent_merged_prs=[closed_unmerged])),
            ("lookup_returned_none", RecordingClient(recent_merged_prs=None)),
            ("lookup_raised", RecordingClient(recent_merged_prs_error=RuntimeError("boom"))),
        ):
            with self.subTest(case=label):
                with redirect_stderr(io.StringIO()):
                    res = audit.audit_pull_requests(
                        client=client,
                        pull_requests=[normal_pr],
                        required_checks=audit.DEFAULT_REQUIRED_CHECKS,
                        merge_method="MERGE",
                        sensitive_policy={},
                    )
                self.assertFalse(res[0]["should_close"])
                self.assertEqual([c for c in client.calls if c[0] == "close_pull_request"], [])

    def test_non_empty_duplicate_pr_label_gating_non_viable_canonical_and_recovery(self) -> None:
        # 1. Non-viable canonical (both PRs conflicting) does NOT apply duplicate-pr to non-empty sibling.
        conflict_a = make_pr(
            number=4100,
            title="Fix texture cache",
            changed_files=("world/CacheA.kt", "world/CacheB.kt"),
            mergeable="CONFLICTING",
            merge_state_status="DIRTY",
        )
        conflict_b = make_pr(
            number=4101,
            title="Fix texture cache",
            changed_files=("world/CacheA.kt", "world/CacheB.kt"),
            mergeable="CONFLICTING",
            merge_state_status="DIRTY",
        )
        dup_map = audit.detect_duplicate_prs([conflict_a, conflict_b])
        self.assertIn(4101, dup_map)
        self.assertFalse(dup_map[4101].canonical_is_viable)
        dec_b = audit.classify_pr(
            conflict_b,
            required_checks=audit.DEFAULT_REQUIRED_CHECKS,
            sensitive_policy={},
            duplicate_info=dup_map[4101],
        )
        self.assertNotIn(audit.LABEL_DUPLICATE_PR, dec_b.desired_labels)

        # 2. Non-empty duplicate pair applies duplicate-pr to non-canonical sibling, then removes it
        #    when canonical closes unmerged on the next audit pass.
        pr_canon = make_pr(
            number=4200,
            node_id="PR_4200",
            title="Improve voice audio ducking",
            changed_files=("app/VoiceA.kt", "app/VoiceB.kt"),
        )
        pr_dup = make_pr(
            number=4201,
            node_id="PR_4201",
            title="Improve voice audio ducking",
            changed_files=("app/VoiceA.kt", "app/VoiceB.kt"),
        )
        pass1_client = RecordingClient(active_run_ids_by_pr={4200: [501], 4201: [502]})
        pass1 = audit.audit_pull_requests(
            client=pass1_client,
            pull_requests=[pr_canon, pr_dup],
            required_checks=audit.DEFAULT_REQUIRED_CHECKS,
            merge_method="MERGE",
            sensitive_policy={},
        )
        pass1_by_num = {r["number"]: r for r in pass1}
        self.assertNotIn(audit.LABEL_DUPLICATE_PR, pass1_by_num[4200]["desired_labels"])
        self.assertIn(audit.LABEL_DUPLICATE_PR, pass1_by_num[4201]["desired_labels"])
        self.assertIn(("add_labels", 4201, [audit.LABEL_DUPLICATE_PR]), pass1_client.calls)
        self.assertIn(("cancel_active_pr_workflow_runs", 4201, pr_dup.head_ref_oid), pass1_client.calls)

        # Pass 2: canonical #4200 closed unmerged; #4201 has duplicate-pr label and triage comment from pass 1.
        created_comment = next(
            c[2] for c in pass1_client.calls if c[0] == "create_comment" and c[1] == 4201
        )
        pr_dup_after_close = make_pr(
            number=4201,
            node_id="PR_4201",
            title="Improve voice audio ducking",
            changed_files=("app/VoiceA.kt", "app/VoiceB.kt"),
            labels=(audit.LABEL_DUPLICATE_PR,),
            comments=(
                audit.ExistingComment(
                    database_id=7777,
                    author_login="github-actions[bot]",
                    created_at="2026-12-25T15:00:00Z",
                    body=created_comment,
                ),
            ),
        )
        pass2_client = RecordingClient(
            merge_states={
                4200: audit.PullRequestMergeState(
                    number=4200, state="CLOSED", merged=False, base_ref_name="main"
                )
            }
        )
        pass2 = audit.audit_pull_requests(
            client=pass2_client,
            pull_requests=[pr_dup_after_close],
            required_checks=audit.DEFAULT_REQUIRED_CHECKS,
            merge_method="MERGE",
            sensitive_policy={},
        )
        self.assertFalse(pass2[0]["is_duplicate"])
        self.assertFalse(pass2[0]["should_close"])
        self.assertNotIn(audit.LABEL_DUPLICATE_PR, pass2[0]["desired_labels"])
        self.assertIn(("remove_label", 4201, audit.LABEL_DUPLICATE_PR), pass2_client.calls)

    def test_branch_slug_normalization_and_same_repo_duplicate_union(self) -> None:
        self.assertEqual(
            audit.extract_branch_slug(
                "stitch/ci-superseded-closure-and-merge-gate-jm1-a82b85a8-9be7-400e-815e-7e928419fa27"
            ),
            "ci-superseded-closure-and-merge-gate",
        )
        self.assertEqual(
            audit.extract_branch_slug(
                "refs/heads/stitch/Fix-HUD-Overlay-jm12-01234567-89ab-cdef-0123-456789abcdef"
            ),
            "fix-hud-overlay",
        )
        for non_stitch in (
            "",
            "main",
            "feature/hud-overlay",
            "stitch/pr-assets",
            "stitch/missing-uuid-jm1",
            "dependabot/gradle/foo",
        ):
            with self.subTest(branch=non_stitch):
                self.assertEqual(audit.extract_branch_slug(non_stitch), "")

        # Two same-repo PRs with completely different titles and files still union by shared stitch branch slug.
        pr_a = make_pr(
            number=6500,
            title="Implement HUD overlay layout",
            head_ref_name="stitch/hud-overlay-polish-jm1-11111111-2222-3333-4444-555555555555",
            changed_files=("app/src/main/kotlin/HudA.kt",),
        )
        pr_b = make_pr(
            number=6536,
            title="Polish HUD overlay sizing",
            head_ref_name="stitch/hud-overlay-polish-jm2-aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee",
            changed_files=("app/src/main/kotlin/HudB.kt",),
        )
        fork_pr = make_pr(
            number=6537,
            title="Fork attempt",
            head_ref_name="stitch/hud-overlay-polish-jm3-99999999-8888-7777-6666-555555555555",
            changed_files=("app/src/main/kotlin/HudC.kt",),
            is_cross_repository=True,
        )
        dup_map = audit.detect_duplicate_prs([pr_a, pr_b, fork_pr])
        self.assertNotIn(6500, dup_map)
        self.assertIn(6536, dup_map)
        self.assertNotIn(6537, dup_map)
        self.assertEqual(dup_map[6536].canonical_pr_number, 6500)
        self.assertTrue(dup_map[6536].matched_by_branch_slug)
        self.assertEqual(dup_map[6536].branch_slug, "hud-overlay-polish")
        self.assertIn("shared branch slug (hud-overlay-polish)", audit.format_duplicate_match_reason(dup_map[6536]))

        # DuplicatePrCandidate also supports head_ref_name for single-PR sweeps.
        cand_a = audit.DuplicatePrCandidate(
            number=6500,
            title=pr_a.title,
            base_ref_name="main",
            is_draft=False,
            in_merge_queue=False,
            changed_files=pr_a.changed_files,
            files_complete=True,
            head_ref_name=pr_a.head_ref_name,
        )
        dup_via_candidate = audit.detect_duplicate_prs([cand_a, pr_b])
        self.assertIn(6536, dup_via_candidate)
        self.assertTrue(dup_via_candidate[6536].matched_by_branch_slug)

    def test_recent_merged_query_includes_head_ref_name_and_closes_non_empty_branch_slug_sibling(self) -> None:
        self.assertIn("headRefName", audit.RECENT_MERGED_PRS_GRAPHQL_QUERY)
        self.assertIn("headRefName", audit.PR_MERGE_STATE_QUERY)

        merged_6506 = audit.PullRequestMergeState(
            number=6506,
            state="MERGED",
            merged=True,
            base_ref_name="main",
            merged_at="2026-12-28T20:00:00Z",
            title="Fix inventory search debounce",
            head_ref_name="stitch/inventory-search-debounce-jm1-11111111-2222-3333-4444-555555555555",
        )
        # Non-empty open sibling with matching branch slug closes and cancels CI.
        pr_6562 = make_pr(
            number=6562,
            node_id="PR_6562",
            title="Debounce inventory search input",
            head_ref_name="stitch/inventory-search-debounce-jm2-aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee",
            changed_files=("app/src/main/kotlin/InventorySearch.kt",),
            labels=(audit.LABEL_DUPLICATE_PR,),
        )
        client = RecordingClient(
            recent_merged_prs=[merged_6506],
            active_run_ids_by_pr={6562: [77001, 77002]},
        )
        results = audit.audit_pull_requests(
            client=client,
            pull_requests=[pr_6562],
            required_checks=audit.DEFAULT_REQUIRED_CHECKS,
            merge_method="MERGE",
            sensitive_policy={},
        )
        item = results[0]
        self.assertTrue(item["should_close"])
        self.assertTrue(item["closed"])
        self.assertIn("#6506", item["close_reason"] or "")
        self.assertIn("inventory-search-debounce", item["close_reason"] or "")
        self.assertIn(audit.LABEL_DUPLICATE_PR, item["desired_labels"])
        self.assertIn(("cancel_active_pr_workflow_runs", 6562, pr_6562.head_ref_oid), client.calls)
        self.assertIn(("close_pull_request", "PR_6562"), client.calls)
        self.assertNotIn(("remove_label", 6562, audit.LABEL_DUPLICATE_PR), client.calls)

        # Fork PR with identical branch slug must fail closed (never auto-closed).
        fork_6563 = make_pr(
            number=6563,
            node_id="PR_6563",
            head_ref_name=pr_6562.head_ref_name,
            changed_files=("app/src/main/kotlin/InventorySearch.kt",),
            is_cross_repository=True,
        )
        fork_client = RecordingClient(recent_merged_prs=[merged_6506])
        fork_results = audit.audit_pull_requests(
            client=fork_client,
            pull_requests=[fork_6563],
            required_checks=audit.DEFAULT_REQUIRED_CHECKS,
            merge_method="MERGE",
            sensitive_policy={},
        )
        self.assertFalse(fork_results[0]["should_close"])
        self.assertNotIn(("close_pull_request", "PR_6563"), fork_client.calls)

    def test_duplicate_label_preserved_after_canonical_merge_and_opt_out_or_reopen_blocks_closure(self) -> None:
        merged_6506 = audit.PullRequestMergeState(
            number=6506,
            state="MERGED",
            merged=True,
            base_ref_name="main",
            merged_at="2026-12-28T20:00:00Z",
            title="Fix inventory search",
            head_ref_name="stitch/inventory-search-jm1-11111111-2222-3333-4444-555555555555",
        )
        bot_dup_comment = audit.ExistingComment(
            database_id=9101,
            author_login="github-actions[bot]",
            created_at="2026-12-28T19:00:00Z",
            body=(
                f"{audit.COMMENT_MARKER}\n"
                "### Automated PR Conflict & Merge Queue Triage\n\n"
                "#### Duplicate Pull Request Detected\n"
                "- **Canonical PR**: #6506\n"
            ),
        )

        # 1. With --no-close-superseded, duplicate-pr is still preserved after recorded canonical merges into main.
        pr_no_close = make_pr(
            number=6562,
            node_id="PR_6562",
            title="Fix inventory search",
            changed_files=("app/Search.kt",),
            labels=(audit.LABEL_DUPLICATE_PR,),
            comments=(bot_dup_comment,),
        )
        no_close_client = RecordingClient(merge_states={6506: merged_6506})
        no_close_results = audit.audit_pull_requests(
            client=no_close_client,
            pull_requests=[pr_no_close],
            required_checks=audit.DEFAULT_REQUIRED_CHECKS,
            merge_method="MERGE",
            sensitive_policy={},
            close_superseded=False,
        )
        self.assertFalse(no_close_results[0]["should_close"])
        self.assertIn(audit.LABEL_DUPLICATE_PR, no_close_results[0]["desired_labels"])
        self.assertNotIn(("remove_label", 6562, audit.LABEL_DUPLICATE_PR), no_close_client.calls)

        # 2. Explicit human opt-out labels prevent auto-closure while keeping the PR open for manual review.
        for opt_out_label in ("keep-open", "do-not-close", "no-auto-close", "KEEP-OPEN"):
            with self.subTest(opt_out_label=opt_out_label):
                pr_opt_out = make_pr(
                    number=6564,
                    node_id="PR_6564",
                    head_ref_name="stitch/inventory-search-jm2-aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee",
                    changed_files=("app/Search.kt",),
                    labels=(opt_out_label,),
                    comments=(bot_dup_comment,),
                )
                opt_client = RecordingClient(
                    merge_states={6506: merged_6506},
                    recent_merged_prs=[merged_6506],
                )
                opt_results = audit.audit_pull_requests(
                    client=opt_client,
                    pull_requests=[pr_opt_out],
                    required_checks=audit.DEFAULT_REQUIRED_CHECKS,
                    merge_method="MERGE",
                    sensitive_policy={},
                )
                self.assertFalse(opt_results[0]["should_close"])
                self.assertFalse(opt_results[0]["closed"])
                self.assertNotIn(("close_pull_request", "PR_6564"), opt_client.calls)

        # 3. PR manually reopened after a bot auto-closure comment is never auto-closed again.
        reopened_comment = audit.ExistingComment(
            database_id=9102,
            author_login="github-actions[bot]",
            created_at="2026-12-28T20:15:00Z",
            body=(
                f"{audit.COMMENT_MARKER}\n"
                "### Automated PR Conflict & Merge Queue Triage\n\n"
                "#### Closed as Superseded\n"
                "Closing this superseded pull request: Recorded canonical sibling PR #6506 merged into `main`.\n"
                f"{audit.AUTO_CLOSE_COMMENT_MARKER}\n"
            ),
        )
        pr_reopened = make_pr(
            number=6565,
            node_id="PR_6565",
            head_ref_name="stitch/inventory-search-jm3-bbbbbbbb-cccc-dddd-eeee-ffffffffffff",
            changed_files=("app/Search.kt",),
            comments=(reopened_comment,),
        )
        reopen_client = RecordingClient(
            merge_states={6506: merged_6506},
            recent_merged_prs=[merged_6506],
        )
        reopen_results = audit.audit_pull_requests(
            client=reopen_client,
            pull_requests=[pr_reopened],
            required_checks=audit.DEFAULT_REQUIRED_CHECKS,
            merge_method="MERGE",
            sensitive_policy={},
        )
        self.assertFalse(reopen_results[0]["should_close"])
        self.assertFalse(reopen_results[0]["closed"])
        self.assertNotIn(("close_pull_request", "PR_6565"), reopen_client.calls)

    def test_duplicate_pr_labels_route_through_branch_update_client_for_workflow_triggering(self) -> None:
        pr = make_pr(number=6600, node_id="PR_6600", changed_files=("app/A.kt",))
        add_plan = audit.AuditActionPlan(
            labels_to_add=(audit.LABEL_DUPLICATE_PR, audit.LABEL_STALE_BRANCH),
        )
        default_client = RecordingClient()
        automation_client = RecordingClient()
        audit.apply_actions(
            client=default_client,
            pr=pr,
            plan=add_plan,
            merge_method="MERGE",
            dry_run=False,
            branch_update_client=automation_client,
        )
        self.assertIn(("add_labels", 6600, [audit.LABEL_STALE_BRANCH]), default_client.calls)
        self.assertNotIn(("add_labels", 6600, [audit.LABEL_DUPLICATE_PR]), default_client.calls)
        self.assertIn(("add_labels", 6600, [audit.LABEL_DUPLICATE_PR]), automation_client.calls)

        remove_plan = audit.AuditActionPlan(
            labels_to_remove=(audit.LABEL_DUPLICATE_PR, audit.LABEL_STALE_BRANCH),
        )
        default_client2 = RecordingClient()
        automation_client2 = RecordingClient()
        audit.apply_actions(
            client=default_client2,
            pr=pr,
            plan=remove_plan,
            merge_method="MERGE",
            dry_run=False,
            branch_update_client=automation_client2,
        )
        self.assertIn(("remove_label", 6600, audit.LABEL_STALE_BRANCH), default_client2.calls)
        self.assertNotIn(("remove_label", 6600, audit.LABEL_DUPLICATE_PR), default_client2.calls)
        self.assertIn(("remove_label", 6600, audit.LABEL_DUPLICATE_PR), automation_client2.calls)


class FairRefreshSchedulerAndTokenMintingTest(unittest.TestCase):
    @staticmethod
    def _failing_checks() -> tuple[dict[str, Any], ...]:
        return (
            {
                "__typename": "CheckRun",
                "name": "sensitive-path-gate / Sensitive Path Gate",
                "status": "COMPLETED",
                "conclusion": "SUCCESS",
                "startedAt": "2026-12-24T10:00:00Z",
                "completedAt": "2026-12-24T10:01:00Z",
            },
            {
                "__typename": "CheckRun",
                "name": "verify / Verify Gate",
                "status": "COMPLETED",
                "conclusion": "FAILURE",
                "startedAt": "2026-12-24T10:00:00Z",
                "completedAt": "2026-12-24T10:05:00Z",
            },
            {
                "__typename": "CheckRun",
                "name": "opensim-live / OpenSim Live Gate",
                "status": "COMPLETED",
                "conclusion": "SUCCESS",
                "startedAt": "2026-12-24T10:00:00Z",
                "completedAt": "2026-12-24T10:02:00Z",
            },
        )

    def test_readiness_tier_ordering_prioritizes_passing_stalled_failing_excluded(self) -> None:
        now = datetime(2026, 12, 24, 12, 0, tzinfo=timezone.utc)
        sensitive_policy = {"ci": [".github/workflows/**"]}

        # Deliberately assign lower PR numbers to lower-priority tiers to prove
        # ascending PR number does NOT starve higher-priority newer PRs.
        excluded_pr = make_pr(
            number=101,
            behind_by=40,
            head_ref_oid="1" * 40,
            changed_files=(".github/workflows/ci.yml",),
            check_contexts=(
                {
                    "__typename": "CheckRun",
                    "name": "sensitive-path-gate / Sensitive Path Gate",
                    "status": "COMPLETED",
                    "conclusion": "FAILURE",
                    "startedAt": "2026-12-24T10:00:00Z",
                    "completedAt": "2026-12-24T10:01:00Z",
                },
                {
                    "__typename": "CheckRun",
                    "name": "verify / Verify Gate",
                    "status": "COMPLETED",
                    "conclusion": "SUCCESS",
                    "startedAt": "2026-12-24T10:00:00Z",
                    "completedAt": "2026-12-24T10:02:00Z",
                },
                {
                    "__typename": "CheckRun",
                    "name": "opensim-live / OpenSim Live Gate",
                    "status": "COMPLETED",
                    "conclusion": "SUCCESS",
                    "startedAt": "2026-12-24T10:00:00Z",
                    "completedAt": "2026-12-24T10:02:00Z",
                },
            ),
        )
        failing_pr = make_pr(
            number=102,
            behind_by=40,
            head_ref_oid="2" * 40,
            check_contexts=self._failing_checks(),
        )
        stalled_pr = make_pr(
            number=103,
            behind_by=40,
            head_ref_oid="3" * 40,
            check_contexts=(),
            head_commit_committed_at="2026-12-24T11:00:00Z",
        )
        passing_pr = make_pr(
            number=104,
            behind_by=40,
            head_ref_oid="4" * 40,
            check_contexts=make_passing_checks(),
        )

        prs = (excluded_pr, failing_pr, stalled_pr, passing_pr)
        expected_order = [104, 103, 102, 101]

        for cap in (1, 2, 3, 4):
            with self.subTest(cap=cap):
                client = RecordingClient()
                branch_client = RecordingClient()
                stats: dict[str, int] = {}
                results = audit.audit_pull_requests(
                    client=client,
                    pull_requests=prs,
                    required_checks=audit.DEFAULT_REQUIRED_CHECKS,
                    merge_method="MERGE",
                    sensitive_policy=sensitive_policy,
                    max_branch_updates=cap,
                    now=now,
                    branch_update_client=branch_client,
                    auto_recover_stalled_max=3,
                    auto_recover_stalled_grace_minutes=15.0,
                    audit_stats=stats,
                )
                updated_order = [c[1] for c in branch_client.calls if c[0] == "update_branch"]
                self.assertEqual(updated_order, expected_order[:cap])
                # Results remain sorted deterministically by ascending PR number.
                self.assertEqual([r["number"] for r in results], [101, 102, 103, 104])
                self.assertEqual(stats["branch_updates_triggered"], cap)
                self.assertEqual(stats["stale_skipped_cap"], 4 - cap)

    def test_skipped_only_stalled_pr_qualifies_for_tier1_stall_recovery_and_respects_edge_cases(self) -> None:
        now = datetime(2026, 12, 26, 12, 0, tzinfo=timezone.utc)
        sensitive_policy = {"ci": [".github/workflows/**"]}
        skipped_draft_era_checks = (
            {
                "__typename": "CheckRun",
                "name": "sensitive-path-gate / Sensitive Path Gate",
                "status": "COMPLETED",
                "conclusion": "SKIPPED",
                "startedAt": "2026-12-26T10:00:00Z",
                "completedAt": "2026-12-26T10:00:01Z",
            },
            {
                "__typename": "CheckRun",
                "name": "opensim-live / OpenSim Live Gate",
                "status": "COMPLETED",
                "conclusion": "SKIPPED",
                "startedAt": "2026-12-26T10:00:00Z",
                "completedAt": "2026-12-26T10:00:01Z",
            },
        )

        # Non-draft PR with only draft-era SKIPPED checks qualifies for manual and automatic stall recovery.
        skipped_stalled_pr = make_pr(
            number=303,
            behind_by=40,
            head_ref_oid="3" * 40,
            changed_files=(".github/workflows/ci.yml",),
            check_contexts=skipped_draft_era_checks,
            head_commit_committed_at="2026-12-26T11:00:00Z",
        )
        skipped_decision = audit.classify_pr(
            skipped_stalled_pr,
            required_checks=audit.DEFAULT_REQUIRED_CHECKS,
            sensitive_policy=sensitive_policy,
        )
        self.assertFalse(skipped_decision.is_excluded)
        self.assertEqual(skipped_decision.classification, "waiting")
        self.assertTrue(
            audit.is_zero_check_stalled_pr(
                skipped_stalled_pr,
                skipped_decision,
                now=now,
                recover_stalled=True,
                allow_auto_recover=False,
            )
        )
        self.assertTrue(
            audit.is_zero_check_stalled_pr(
                skipped_stalled_pr,
                skipped_decision,
                now=now,
                grace_minutes=15.0,
                recover_stalled=False,
                allow_auto_recover=True,
            )
        )
        self.assertEqual(
            audit.branch_refresh_priority_key(
                skipped_stalled_pr,
                skipped_decision,
                is_zero_check_stalled=True,
            )[0],
            1,
        )

        # Edge cases that must NOT qualify as stalled: draft PR, SKIPPED + FAILURE, SKIPPED + IN_PROGRESS.
        draft_skipped_pr = make_pr(
            number=305,
            is_draft=True,
            behind_by=40,
            head_ref_oid="5" * 40,
            check_contexts=skipped_draft_era_checks,
            head_commit_committed_at="2026-12-26T11:00:00Z",
        )
        draft_decision = audit.classify_pr(draft_skipped_pr, audit.DEFAULT_REQUIRED_CHECKS)
        self.assertFalse(
            audit.is_zero_check_stalled_pr(
                draft_skipped_pr,
                draft_decision,
                now=now,
                recover_stalled=True,
                allow_auto_recover=True,
            )
        )

        mixed_failure_pr = make_pr(
            number=306,
            behind_by=40,
            head_ref_oid="6" * 40,
            check_contexts=(
                skipped_draft_era_checks[0],
                {
                    "__typename": "CheckRun",
                    "name": "verify / Verify Gate",
                    "status": "COMPLETED",
                    "conclusion": "FAILURE",
                    "startedAt": "2026-12-26T10:00:00Z",
                    "completedAt": "2026-12-26T10:05:00Z",
                },
            ),
            head_commit_committed_at="2026-12-26T11:00:00Z",
        )
        mixed_failure_decision = audit.classify_pr(mixed_failure_pr, audit.DEFAULT_REQUIRED_CHECKS)
        self.assertFalse(
            audit.is_zero_check_stalled_pr(
                mixed_failure_pr,
                mixed_failure_decision,
                now=now,
                recover_stalled=True,
                allow_auto_recover=True,
            )
        )

        mixed_active_pr = make_pr(
            number=307,
            behind_by=40,
            head_ref_oid="7" * 40,
            check_contexts=(
                skipped_draft_era_checks[0],
                {
                    "__typename": "CheckRun",
                    "name": "verify / Verify Gate",
                    "status": "IN_PROGRESS",
                    "conclusion": None,
                    "startedAt": "2026-12-26T11:55:00Z",
                    "completedAt": None,
                },
            ),
            head_commit_committed_at="2026-12-26T11:00:00Z",
        )
        mixed_active_decision = audit.classify_pr(mixed_active_pr, audit.DEFAULT_REQUIRED_CHECKS)
        self.assertFalse(
            audit.is_zero_check_stalled_pr(
                mixed_active_pr,
                mixed_active_decision,
                now=now,
                recover_stalled=True,
                allow_auto_recover=True,
            )
        )

        # End-to-end Tier 1 ordering in audit_pull_requests:
        # Tier 0 (passing #304) -> Tier 1 (skipped-check stalled #303) -> Tier 2 (failing #302) -> Tier 3 (excluded #301).
        excluded_pr = make_pr(
            number=301,
            behind_by=40,
            head_ref_oid="1" * 40,
            changed_files=(".github/workflows/ci.yml",),
            check_contexts=(
                {
                    "__typename": "CheckRun",
                    "name": "sensitive-path-gate / Sensitive Path Gate",
                    "status": "COMPLETED",
                    "conclusion": "FAILURE",
                    "startedAt": "2026-12-26T10:00:00Z",
                    "completedAt": "2026-12-26T10:01:00Z",
                },
                {
                    "__typename": "CheckRun",
                    "name": "verify / Verify Gate",
                    "status": "COMPLETED",
                    "conclusion": "SUCCESS",
                    "startedAt": "2026-12-26T10:00:00Z",
                    "completedAt": "2026-12-26T10:02:00Z",
                },
                {
                    "__typename": "CheckRun",
                    "name": "opensim-live / OpenSim Live Gate",
                    "status": "COMPLETED",
                    "conclusion": "SUCCESS",
                    "startedAt": "2026-12-26T10:00:00Z",
                    "completedAt": "2026-12-26T10:02:00Z",
                },
            ),
        )
        failing_pr = make_pr(
            number=302,
            behind_by=40,
            head_ref_oid="2" * 40,
            check_contexts=self._failing_checks(),
        )
        passing_pr = make_pr(
            number=304,
            behind_by=40,
            head_ref_oid="4" * 40,
            check_contexts=make_passing_checks(),
        )

        client = RecordingClient()
        branch_client = RecordingClient()
        stats: dict[str, int] = {}
        audit.audit_pull_requests(
            client=client,
            pull_requests=(excluded_pr, failing_pr, skipped_stalled_pr, passing_pr),
            required_checks=audit.DEFAULT_REQUIRED_CHECKS,
            merge_method="MERGE",
            sensitive_policy=sensitive_policy,
            max_branch_updates=4,
            now=now,
            branch_update_client=branch_client,
            auto_recover_stalled_max=3,
            auto_recover_stalled_grace_minutes=15.0,
            audit_stats=stats,
        )
        updated_order = [c[1] for c in branch_client.calls if c[0] == "update_branch"]
        self.assertEqual(updated_order, [304, 303, 302, 301])
        self.assertEqual(stats["branch_updates_triggered"], 4)

    def test_recency_fair_scheduling_within_equal_tier_avoids_starvation(self) -> None:
        now = datetime(2026, 12, 24, 12, 0, tzinfo=timezone.utc)
        # All three are Tier 0 (passing non-excluded) and past the 2-hour cooldown.
        # #201 refreshed 3h ago, #202 refreshed 8h ago, #203 never refreshed.
        pr_recent = make_pr(
            number=201,
            behind_by=30,
            head_ref_oid="a" * 40,
            check_contexts=make_passing_checks(),
            comments=(
                audit.ExistingComment(
                    database_id=1,
                    author_login="github-actions[bot]",
                    created_at="2026-12-24T09:00:00Z",
                    body=(
                        f"{audit.COMMENT_MARKER}\n"
                        f"{audit.format_branch_update_marker('0' * 40, datetime(2026, 12, 24, 9, 0, tzinfo=timezone.utc))}"
                    ),
                ),
            ),
        )
        pr_older_refresh = make_pr(
            number=202,
            behind_by=30,
            head_ref_oid="b" * 40,
            check_contexts=make_passing_checks(),
            comments=(
                audit.ExistingComment(
                    database_id=2,
                    author_login="github-actions[bot]",
                    created_at="2026-12-24T04:00:00Z",
                    body=(
                        f"{audit.COMMENT_MARKER}\n"
                        f"{audit.format_branch_update_marker('0' * 40, datetime(2026, 12, 24, 4, 0, tzinfo=timezone.utc))}"
                    ),
                ),
            ),
        )
        pr_never_refreshed = make_pr(
            number=203,
            behind_by=30,
            head_ref_oid="c" * 40,
            check_contexts=make_passing_checks(),
        )

        client = RecordingClient()
        branch_client = RecordingClient()
        audit.audit_pull_requests(
            client=client,
            pull_requests=(pr_recent, pr_older_refresh, pr_never_refreshed),
            required_checks=audit.DEFAULT_REQUIRED_CHECKS,
            merge_method="MERGE",
            sensitive_policy={},
            max_branch_updates=2,
            branch_update_cooldown_hours=2.0,
            now=now,
            branch_update_client=branch_client,
        )
        updated_order = [c[1] for c in branch_client.calls if c[0] == "update_branch"]
        self.assertEqual(updated_order, [203, 202])

    def test_bounded_unknown_mergeability_recheck_resolves_and_prioritizes(self) -> None:
        now = datetime(2026, 12, 24, 12, 0, tzinfo=timezone.utc)

        class RecheckClient(RecordingClient):
            def __init__(self, responses: dict[int, tuple[str, str]]) -> None:
                super().__init__()
                self.responses = responses
                self.rechecked: list[int] = []

            def fetch_pull_request_mergeability(
                self, pr_number: int, *, expected_head_oid: str = ""
            ) -> tuple[str, str] | None:
                self.rechecked.append(pr_number)
                return self.responses.get(pr_number)

        # #301 is failing UNKNOWN, #302 is passing UNKNOWN (resolves MERGEABLE),
        # #303 is passing UNKNOWN (resolves CONFLICTING).
        # With max_unknown_mergeable_rechecks=2, passing PRs #302 and #303 are rechecked
        # ahead of failing PR #301.
        pr_failing_unknown = make_pr(
            number=301,
            behind_by=30,
            head_ref_oid="1" * 40,
            mergeable="UNKNOWN",
            merge_state_status="UNKNOWN",
            check_contexts=self._failing_checks(),
        )
        pr_passing_becomes_mergeable = make_pr(
            number=302,
            behind_by=30,
            head_ref_oid="2" * 40,
            mergeable="UNKNOWN",
            merge_state_status="UNKNOWN",
            check_contexts=make_passing_checks(),
        )
        pr_passing_becomes_conflicting = make_pr(
            number=303,
            behind_by=30,
            head_ref_oid="3" * 40,
            mergeable="UNKNOWN",
            merge_state_status="UNKNOWN",
            check_contexts=make_passing_checks(),
        )

        client = RecheckClient(
            {
                301: ("MERGEABLE", "BEHIND"),
                302: ("MERGEABLE", "BEHIND"),
                303: ("CONFLICTING", "DIRTY"),
            }
        )
        branch_client = RecordingClient()
        stats: dict[str, int] = {}
        results = audit.audit_pull_requests(
            client=client,
            pull_requests=(
                pr_failing_unknown,
                pr_passing_becomes_mergeable,
                pr_passing_becomes_conflicting,
            ),
            required_checks=audit.DEFAULT_REQUIRED_CHECKS,
            merge_method="MERGE",
            sensitive_policy={},
            max_branch_updates=5,
            max_unknown_mergeable_rechecks=2,
            now=now,
            branch_update_client=branch_client,
            audit_stats=stats,
        )
        self.assertEqual(client.rechecked, [302, 303])
        self.assertEqual(stats["unknown_mergeable_rechecked"], 2)
        self.assertEqual(
            [c[1] for c in branch_client.calls if c[0] == "update_branch"],
            [302],
        )
        by_num = {r["number"]: r for r in results}
        self.assertTrue(by_num[302]["branch_updated"])
        self.assertFalse(by_num[303]["branch_updated"])
        self.assertEqual(by_num[303]["classification"], "conflicting")
        self.assertIn(audit.LABEL_MERGE_CONFLICT, by_num[303]["desired_labels"])
        self.assertFalse(by_num[301]["branch_updated"])

    def test_pass2a_rechecks_unknown_without_branch_update_client_and_includes_missing_checks(
        self,
    ) -> None:
        now = datetime(2026, 12, 24, 12, 0, tzinfo=timezone.utc)

        class RecheckClient(RecordingClient):
            def __init__(self, responses: dict[int, tuple[str, str]]) -> None:
                super().__init__()
                self.responses = responses
                self.rechecked: list[int] = []

            def fetch_pull_request_mergeability(
                self, pr_number: int, *, expected_head_oid: str = ""
            ) -> tuple[str, str] | None:
                self.rechecked.append(pr_number)
                return self.responses.get(pr_number)

        # #311: non-stale (behind_by=0), missing checks, UNKNOWN -> eligible for Pass 2a even with branch_update_client=None.
        pr_missing_checks = make_pr(
            number=311,
            behind_by=0,
            head_ref_oid="1" * 40,
            mergeable="UNKNOWN",
            merge_state_status="UNKNOWN",
            check_contexts=(),
        )
        # #312: non-stale (behind_by=2), passing checks, UNKNOWN -> resolves MERGEABLE + CLEAN.
        pr_passing_non_stale = make_pr(
            number=312,
            behind_by=2,
            head_ref_oid="2" * 40,
            mergeable="UNKNOWN",
            merge_state_status="UNKNOWN",
            check_contexts=make_passing_checks(),
        )
        # #313: actively pending check -> excluded from Pass 2a.
        pr_active_check = make_pr(
            number=313,
            behind_by=30,
            head_ref_oid="3" * 40,
            mergeable="UNKNOWN",
            merge_state_status="UNKNOWN",
            check_contexts=(
                {
                    "__typename": "CheckRun",
                    "name": "Build & Unit Tests",
                    "status": "IN_PROGRESS",
                    "conclusion": None,
                },
            ),
        )
        # #314: failing checks, UNKNOWN -> lower priority than passing/missing-check PRs.
        pr_failing = make_pr(
            number=314,
            behind_by=30,
            head_ref_oid="4" * 40,
            mergeable="UNKNOWN",
            merge_state_status="UNKNOWN",
            check_contexts=self._failing_checks(),
        )

        client = RecheckClient(
            {
                311: ("CONFLICTING", "DIRTY"),
                312: ("MERGEABLE", "CLEAN"),
                314: ("MERGEABLE", "BEHIND"),
            }
        )
        stats: dict[str, int] = {}
        results = audit.audit_pull_requests(
            client=client,
            pull_requests=(pr_missing_checks, pr_passing_non_stale, pr_active_check, pr_failing),
            required_checks=audit.DEFAULT_REQUIRED_CHECKS,
            merge_method="MERGE",
            sensitive_policy={},
            max_branch_updates=0,
            max_unknown_mergeable_rechecks=2,
            now=now,
            branch_update_client=None,
            audit_stats=stats,
        )
        # #311 and #312 (tier 0) prioritized ahead of #314 (tier 2); #313 excluded due to active check.
        self.assertEqual(client.rechecked, [311, 312])
        self.assertEqual(stats["unknown_mergeable_rechecked"], 2)
        by_num = {r["number"]: r for r in results}
        self.assertEqual(by_num[311]["classification"], "conflicting")
        self.assertIn(audit.LABEL_MERGE_CONFLICT, by_num[311]["desired_labels"])
        self.assertEqual(by_num[312]["classification"], "queue-eligible")

    def test_merge_conflict_label_preserved_when_unknown_persists_after_local_git_failure(
        self,
    ) -> None:
        # 1. Direct plan_actions check: UNKNOWN + local_conflict_check_clean=False keeps merge-conflict.
        pr_unknown = make_pr(
            number=5639,
            mergeable="UNKNOWN",
            merge_state_status="UNKNOWN",
            behind_by=0,
            labels=(audit.LABEL_MERGE_CONFLICT, audit.LABEL_STALE_BRANCH),
        )
        decision = audit.classify_pr(pr_unknown, audit.DEFAULT_REQUIRED_CHECKS, sensitive_policy={})
        self.assertNotIn(audit.LABEL_MERGE_CONFLICT, decision.desired_labels)

        plan_unverified = audit.plan_actions(
            pr_unknown,
            decision,
            local_conflict_check_clean=False,
        )
        self.assertNotIn(audit.LABEL_MERGE_CONFLICT, plan_unverified.labels_to_remove)
        self.assertIn(audit.LABEL_STALE_BRANCH, plan_unverified.labels_to_remove)

        plan_clean = audit.plan_actions(
            pr_unknown,
            decision,
            local_conflict_check_clean=True,
        )
        self.assertIn(audit.LABEL_MERGE_CONFLICT, plan_clean.labels_to_remove)

        # 2. End-to-end audit_pull_requests: local git fetch/merge-tree failure returns None -> label preserved.
        client = RecordingClient()
        with (
            mock.patch.object(audit, "_ensure_unshallow_git", return_value=True),
            mock.patch.object(audit, "_resolve_base_sha_git", return_value="a" * 40),
            mock.patch.object(audit, "detect_conflicting_files_git", return_value=None),
        ):
            audit.audit_pull_requests(
                client=client,
                pull_requests=(pr_unknown,),
                required_checks=audit.DEFAULT_REQUIRED_CHECKS,
                merge_method="MERGE",
                repo_root="/tmp/fake-repo",
                sensitive_policy={},
            )
        self.assertNotIn(("remove_label", 5639, audit.LABEL_MERGE_CONFLICT), client.calls)
        self.assertIn(("remove_label", 5639, audit.LABEL_STALE_BRANCH), client.calls)

    def test_automatic_zero_check_stall_recovery_grace_window_cap_and_cooldown(self) -> None:
        now = datetime(2026, 12, 24, 12, 0, tzinfo=timezone.utc)
        # #401: zero checks, committed 5m ago (within 15m grace window -> skip)
        pr_too_fresh = make_pr(
            number=401,
            behind_by=25,
            head_ref_oid="1" * 40,
            check_contexts=(),
            head_commit_committed_at="2026-12-24T11:55:00Z",
        )
        # #402: zero checks, committed 40m ago (past grace window -> eligible)
        pr_stalled_a = make_pr(
            number=402,
            behind_by=25,
            head_ref_oid="2" * 40,
            check_contexts=(),
            head_commit_committed_at="2026-12-24T11:20:00Z",
        )
        # #403: zero checks, committed 45m ago (past grace window -> eligible, but capped at 1)
        pr_stalled_b = make_pr(
            number=403,
            behind_by=25,
            head_ref_oid="3" * 40,
            check_contexts=(),
            head_commit_committed_at="2026-12-24T11:15:00Z",
        )
        # #404: zero checks, committed 45m ago, refreshed 30m ago (suppressed by 2h cooldown)
        pr_stalled_on_cooldown = make_pr(
            number=404,
            behind_by=25,
            head_ref_oid="4" * 40,
            check_contexts=(),
            head_commit_committed_at="2026-12-24T11:15:00Z",
            comments=(
                audit.ExistingComment(
                    database_id=4,
                    author_login="github-actions[bot]",
                    created_at="2026-12-24T11:30:00Z",
                    body=(
                        f"{audit.COMMENT_MARKER}\n"
                        f"{audit.format_branch_update_marker('0' * 40, datetime(2026, 12, 24, 11, 30, tzinfo=timezone.utc))}"
                    ),
                ),
            ),
        )

        client = RecordingClient()
        branch_client = RecordingClient()
        stats: dict[str, int] = {}
        audit.audit_pull_requests(
            client=client,
            pull_requests=(pr_too_fresh, pr_stalled_a, pr_stalled_b, pr_stalled_on_cooldown),
            required_checks=audit.DEFAULT_REQUIRED_CHECKS,
            merge_method="MERGE",
            sensitive_policy={},
            max_branch_updates=5,
            branch_update_cooldown_hours=2.0,
            auto_recover_stalled_max=1,
            auto_recover_stalled_grace_minutes=15.0,
            now=now,
            branch_update_client=branch_client,
            audit_stats=stats,
        )
        self.assertEqual(
            [c[1] for c in branch_client.calls if c[0] == "update_branch"],
            [402],
        )
        self.assertEqual(stats["auto_stalled_recovered"], 1)
        self.assertEqual(stats["stale_skipped_cap"], 1)

    def test_token_resolution_fallback_fail_closed_and_strict_enforcement(self) -> None:
        # 1. Explicit source (e.g. GitHub App) preserved when BRANCH_UPDATE_TOKEN set.
        tok, src = audit.resolve_branch_update_token(
            {"BRANCH_UPDATE_TOKEN": "app-tok"},
            gh_token="gh-tok",
            explicit_source="github-app",
        )
        self.assertEqual((tok, src), ("app-tok", "github-app"))

        # 2. Fallback to PR_AUTOMATION_TOKEN when BRANCH_UPDATE_TOKEN unset.
        tok, src = audit.resolve_branch_update_token(
            {"PR_AUTOMATION_TOKEN": "pat-tok"},
            gh_token="gh-tok",
        )
        self.assertEqual((tok, src), ("pat-tok", "PR_AUTOMATION_TOKEN"))

        # 3. Fail closed if candidate token matches GH_TOKEN.
        stderr_buf = io.StringIO()
        with redirect_stderr(stderr_buf):
            tok, src = audit.resolve_branch_update_token(
                {"BRANCH_UPDATE_TOKEN": "same-tok", "PR_AUTOMATION_TOKEN": "same-tok"},
                gh_token="same-tok",
            )
        self.assertEqual((tok, src), ("", "unset"))
        self.assertIn("fail-closed", stderr_buf.getvalue())

        # 4. --require-branch-update-token exits 1 after auditing & writing step summary.
        stale_pr = make_pr(
            number=501,
            behind_by=35,
            head_ref_oid="5" * 40,
            check_contexts=make_passing_checks(),
        )

        class StubClient:
            def __init__(self, repo: str, token: str, api_base: str = "https://api.github.com") -> None:
                self.repo = repo
                self.token = token

            def fetch_open_pull_requests(
                self,
                base_branch: str,
                pr_number: int | None = None,
                skip_compare: bool = False,
            ) -> list[Any]:
                return [stale_pr]

            def add_labels(self, pr_number: int, labels: Sequence[str]) -> None:
                pass

            def create_comment(self, pr_number: int, body: str) -> None:
                pass

        with tempfile.TemporaryDirectory() as tmpdir:
            summary_file = Path(tmpdir) / "summary.md"
            err = io.StringIO()
            with (
                mock.patch.dict(
                    "os.environ",
                    {"GH_TOKEN": "default-gh-token", "GITHUB_STEP_SUMMARY": str(summary_file)},
                    clear=True,
                ),
                mock.patch.object(audit, "GitHubClient", StubClient),
                contextlib.redirect_stdout(io.StringIO()),
                redirect_stderr(err),
            ):
                rc = audit.main(
                    [
                        "--repo",
                        "Kaleaon/Linkpoint-Android",
                        "--ruleset",
                        str(RULESET_PATH),
                        "--sensitive-paths",
                        str(SENSITIVE_PATHS_FILE),
                        "--max-branch-updates",
                        "10",
                        "--require-branch-update-token",
                        "--dry-run",
                    ]
                )
            self.assertEqual(rc, 1)
            summary_text = summary_file.read_text(encoding="utf-8")
            self.assertIn("`unset`", summary_text)
            self.assertIn("**0 / 10**", summary_text)
            self.assertIn("Stale PRs skipped (missing refresh credentials)**: **1**", summary_text)
            self.assertIn("--require-branch-update-token", err.getvalue())

    def test_format_step_summary_reports_token_source_budget_and_skips(self) -> None:
        summary = audit.format_step_summary(
            [
                {
                    "number": 601,
                    "classification": "waiting",
                    "behind_by": 25,
                    "auto_merge_action": "none",
                    "desired_labels": ["stale-branch"],
                    "actions": ["update branch via update-branch API (head=111111111111)"],
                    "branch_updated": True,
                }
            ],
            dry_run=False,
            branch_update_token_configured=True,
            branch_update_token_source="github-app",
            max_branch_updates=10,
            stale_skipped_missing_token=0,
            stale_skipped_cap=3,
            unknown_mergeable_rechecked=4,
        )
        self.assertIn("`GitHub App installation token`", summary)
        self.assertIn("**1 / 10**", summary)
        self.assertIn("Stale PRs skipped (per-run refresh cap)**: **3**", summary)
        self.assertIn("`UNKNOWN` mergeability re-checked**: **4**", summary)

        missing_token_summary = audit.format_step_summary(
            [],
            dry_run=False,
            branch_update_token_configured=False,
            branch_update_token_source="unset",
            max_branch_updates=10,
            stale_skipped_missing_token=5,
        )
        self.assertIn("5 eligible stale PR(s) skipped", missing_token_summary)
        self.assertIn("`PR_AUDIT_APP_ID`", missing_token_summary)
        self.assertIn("`PR_AUDIT_APP_PRIVATE_KEY`", missing_token_summary)
        self.assertIn("`BRANCH_UPDATE_TOKEN`", missing_token_summary)

    def test_pr_audit_workflow_guardrail_compliance_and_pinned_app_token(self) -> None:
        ruby_extract = subprocess.run(
            [
                "ruby",
                "-ryaml",
                "-rjson",
                "-e",
                (
                    'wf = YAML.safe_load(File.read(ARGV[0], encoding: "UTF-8"), '
                    "permitted_classes: [Symbol], aliases: true); "
                    "puts JSON.generate(wf)"
                ),
                str(PR_AUDIT_WORKFLOW_PATH),
            ],
            capture_output=True,
            text=True,
            check=True,
        )
        wf = json.loads(ruby_extract.stdout)
        triggers = wf.get("on", wf.get("true"))
        self.assertNotIn("pull_request_target", triggers)
        self.assertNotIn("workflow_run", triggers)
        self.assertIn("schedule", triggers)
        self.assertIn("pull_request_review", triggers)
        self.assertIn("workflow_dispatch", triggers)

        job = wf["jobs"]["audit-open-prs"]
        self.assertIn("pr-automation", str(job.get("environment") or ""))
        self.assertIn("github.event.repository.default_branch", str(job.get("environment") or ""))
        steps = job["steps"]
        checkout_steps = [s for s in steps if str(s.get("uses") or "").startswith("actions/checkout@")]
        self.assertEqual(len(checkout_steps), 1)
        self.assertEqual(
            checkout_steps[0]["with"]["ref"],
            "${{ github.event.repository.default_branch }}",
        )
        self.assertFalse(checkout_steps[0]["with"]["persist-credentials"])

        mint_steps = [
            s
            for s in steps
            if str(s.get("uses") or "").strip() == "./.github/actions/mint-pr-automation-token"
        ]
        self.assertEqual(len(mint_steps), 1)
        mint_step = mint_steps[0]
        self.assertFalse(mint_step.get("continue-on-error", False))
        self.assertEqual(mint_step["with"]["app-id"], "${{ vars.PR_AUDIT_APP_ID || secrets.PR_AUDIT_APP_ID }}")
        self.assertEqual(mint_step["with"]["app-private-key"], "${{ secrets.PR_AUDIT_APP_PRIVATE_KEY }}")
        self.assertEqual(mint_step["with"]["branch-update-token"], "${{ secrets.BRANCH_UPDATE_TOKEN }}")
        self.assertEqual(mint_step["with"]["pr-automation-token"], "${{ secrets.PR_AUTOMATION_TOKEN }}")
        self.assertEqual(mint_step["with"]["default-github-token"], "${{ github.token }}")
        self.assertEqual(str(mint_step["with"]["fail-on-verification-error"]), "false")

        action_path = REPO_ROOT / ".github/actions/mint-pr-automation-token/action.yml"
        action_doc = json.loads(
            subprocess.run(
                [
                    "ruby",
                    "-ryaml",
                    "-rjson",
                    "-e",
                    (
                        'doc = YAML.safe_load(File.read(ARGV[0], encoding: "UTF-8"), '
                        "permitted_classes: [Symbol], aliases: true); "
                        "puts JSON.generate(doc)"
                    ),
                    str(action_path),
                ],
                capture_output=True,
                text=True,
                check=True,
            ).stdout
        )
        action_steps = action_doc["runs"]["steps"]
        app_token_steps = [
            s
            for s in action_steps
            if str(s.get("uses") or "").startswith("actions/create-github-app-token@")
        ]
        self.assertEqual(len(app_token_steps), 1)
        app_uses = str(app_token_steps[0]["uses"]).split("#", 1)[0].strip()
        self.assertRegex(
            app_uses,
            r"^actions/create-github-app-token@[0-9a-f]{40}$",
        )
        self.assertFalse(app_token_steps[0].get("continue-on-error", False))
        self.assertEqual(app_token_steps[0]["with"]["permission-contents"], "write")
        self.assertEqual(app_token_steps[0]["with"]["permission-pull-requests"], "write")

        resolve_script = str(action_steps[-1].get("run") or "")
        # Verify strict precedence order: App -> BRANCH_UPDATE_TOKEN -> PR_AUTOMATION_TOKEN.
        idx_app = resolve_script.index('RESOLVED_TOKEN="${APP_TOKEN}"')
        idx_branch = resolve_script.index('RESOLVED_TOKEN="${SECRET_BRANCH_UPDATE_TOKEN}"')
        idx_automation = resolve_script.index('RESOLVED_TOKEN="${SECRET_PR_AUTOMATION_TOKEN}"')
        self.assertLess(idx_app, idx_branch)
        self.assertLess(idx_branch, idx_automation)
        # Never fall back to GH_TOKEN / GITHUB_TOKEN for resolved automation token.
        self.assertNotIn('RESOLVED_TOKEN="${GH_TOKEN', resolve_script)
        self.assertNotIn('RESOLVED_TOKEN="${DEFAULT_GITHUB_TOKEN', resolve_script)
        self.assertNotIn('RESOLVED_TOKEN="${GITHUB_TOKEN', resolve_script)

        audit_step = steps[-1]
        run_script = str(audit_step.get("run") or "")
        self.assertEqual(audit_step["env"]["BRANCH_UPDATE_TOKEN"], "${{ steps.pr-token.outputs.token }}")
        self.assertEqual(audit_step["env"]["BRANCH_UPDATE_TOKEN_SOURCE"], "${{ steps.pr-token.outputs.token-source }}")
        self.assertNotIn('BRANCH_UPDATE_TOKEN="${GH_TOKEN', run_script)
        self.assertNotIn('BRANCH_UPDATE_TOKEN="${GITHUB_TOKEN', run_script)

    def test_pr_audit_workflow_strict_enforcement_resolution_across_triggers(self) -> None:
        ruby_extract = subprocess.run(
            [
                "ruby",
                "-ryaml",
                "-rjson",
                "-e",
                (
                    'wf = YAML.safe_load(File.read(ARGV[0], encoding: "UTF-8"), '
                    "permitted_classes: [Symbol], aliases: true); "
                    "puts JSON.generate(wf)"
                ),
                str(PR_AUDIT_WORKFLOW_PATH),
            ],
            capture_output=True,
            text=True,
            check=True,
        )
        wf = json.loads(ruby_extract.stdout)
        run_script = str(wf["jobs"]["audit-open-prs"]["steps"][-1]["run"])

        action_path = REPO_ROOT / ".github/actions/mint-pr-automation-token/action.yml"
        action_doc = json.loads(
            subprocess.run(
                [
                    "ruby",
                    "-ryaml",
                    "-rjson",
                    "-e",
                    (
                        'doc = YAML.safe_load(File.read(ARGV[0], encoding: "UTF-8"), '
                        "permitted_classes: [Symbol], aliases: true); "
                        "puts JSON.generate(doc)"
                    ),
                    str(action_path),
                ],
                capture_output=True,
                text=True,
                check=True,
            ).stdout
        )
        resolve_script = str(action_doc["runs"]["steps"][-1]["run"])

        def execute_workflow_script(
            *,
            event_name: str,
            var_require: str = "",
            dry_run: str = "false",
            recover_stalled: str = "false",
            app_token: str = "",
            verify_exit_code: int = 0,
        ) -> tuple[subprocess.CompletedProcess[str], list[dict[str, Any]], str]:
            with tempfile.TemporaryDirectory() as tmpdir:
                tmp_path = Path(tmpdir)
                log_file = tmp_path / "invocations.jsonl"
                summary_file = tmp_path / "summary.md"
                output_file = tmp_path / "github_output"
                output_file.write_text("", encoding="utf-8")
                stub_bin = tmp_path / "bin"
                stub_bin.mkdir()
                stub_py = stub_bin / "python3"
                stub_py.write_text(
                    f"#!{sys.executable}\n"
                    "import json, os, sys\n"
                    f"log_path = {str(log_file)!r}\n"
                    "entry = {\n"
                    "    'argv': sys.argv[1:],\n"
                    "    'branch_token': os.environ.get('BRANCH_UPDATE_TOKEN', ''),\n"
                    "    'branch_source': os.environ.get('BRANCH_UPDATE_TOKEN_SOURCE', ''),\n"
                    "}\n"
                    "with open(log_path, 'a', encoding='utf-8') as fh:\n"
                    "    fh.write(json.dumps(entry) + '\\n')\n"
                    "if '--verify-refresh-token' in sys.argv[1:]:\n"
                    f"    sys.exit({verify_exit_code})\n"
                    "sys.exit(0)\n",
                    encoding="utf-8",
                )
                stub_py.chmod(0o755)
                base_path = f"{stub_bin}:{audit.os.environ.get('PATH', '/usr/bin:/bin')}"

                # Step 1: Run shared composite action resolve-and-verify step (fail-on-verification-error=false).
                resolve_proc = subprocess.run(
                    ["bash", "-c", resolve_script],
                    env={
                        "PATH": base_path,
                        "GITHUB_OUTPUT": str(output_file),
                        "GITHUB_STEP_SUMMARY": str(summary_file),
                        "APP_CONFIGURED": "true" if app_token else "false",
                        "APP_TOKEN": app_token,
                        "SECRET_BRANCH_UPDATE_TOKEN": "",
                        "SECRET_PR_AUTOMATION_TOKEN": "",
                        "DEFAULT_GITHUB_TOKEN": "gh-default-token",
                        "TARGET_REPO": "Kaleaon/Linkpoint-Android",
                        "FAIL_ON_VERIFICATION_ERROR": "false",
                        "CONTEXT_LABEL": "PR audit",
                    },
                    capture_output=True,
                    text=True,
                    check=False,
                )
                self.assertEqual(resolve_proc.returncode, 0, resolve_proc.stderr)
                outputs = dict(
                    line.split("=", 1)
                    for line in output_file.read_text(encoding="utf-8").splitlines()
                    if "=" in line
                )

                # Step 2: Run pr-audit.yml Audit open pull requests step with composite action outputs.
                env = {
                    "PATH": base_path,
                    "GITHUB_REPOSITORY": "Kaleaon/Linkpoint-Android",
                    "GITHUB_EVENT_NAME": event_name,
                    "GITHUB_STEP_SUMMARY": str(summary_file),
                    "GH_TOKEN": "gh-default-token",
                    "BRANCH_UPDATE_TOKEN": outputs.get("token", ""),
                    "BRANCH_UPDATE_TOKEN_SOURCE": outputs.get("token_source", "unset"),
                    "APP_CREDENTIAL_STATUS": outputs.get("app_credential_status", "unset"),
                    "BRANCH_UPDATE_TOKEN_SLOT_STATUS": outputs.get("branch_update_token_status", "unset"),
                    "PR_AUTOMATION_TOKEN_SLOT_STATUS": outputs.get("pr_automation_token_status", "unset"),
                    "DEPENDABOT_REBASE_TOKEN": "",
                    "MAX_BRANCH_UPDATES": "10",
                    "BRANCH_UPDATE_COOLDOWN_HOURS": "2",
                    "AUTO_RECOVER_STALLED_MAX": "3",
                    "AUTO_RECOVER_STALLED_GRACE_MINUTES": "15",
                    "UNKNOWN_MERGEABLE_RECHECK_MAX": "15",
                    "PR_AUDIT_REQUIRE_BRANCH_UPDATE_TOKEN": var_require,
                    "INPUT_DRY_RUN": dry_run,
                    "INPUT_PR_NUMBER": "",
                    "INPUT_RECOVER_STALLED": recover_stalled,
                }
                proc = subprocess.run(
                    ["bash", "-c", run_script],
                    env=env,
                    capture_output=True,
                    text=True,
                    check=False,
                )
                invocations = (
                    [json.loads(line) for line in log_file.read_text(encoding="utf-8").splitlines() if line.strip()]
                    if log_file.is_file()
                    else []
                )
                summary_text = summary_file.read_text(encoding="utf-8") if summary_file.is_file() else ""
                return proc, invocations, summary_text

        # 1. Scheduled run with unset or explicit false variable omits --require-branch-update-token (opt-in).
        for opt_out in ("", "false", "FALSE", " false "):
            proc, calls, _ = execute_workflow_script(event_name="schedule", var_require=opt_out)
            self.assertEqual(proc.returncode, 0, proc.stderr)
            self.assertEqual(len(calls), 1)
            self.assertNotIn("--require-branch-update-token", calls[0]["argv"])
            self.assertEqual(calls[0]["branch_token"], "")
            self.assertEqual(calls[0]["branch_source"], "unset")

        # 2. Scheduled run with explicit true opt-in (case-insensitive) passes --require-branch-update-token.
        for opt_in in ("true", "TRUE", " true "):
            proc, calls, _ = execute_workflow_script(event_name="schedule", var_require=opt_in)
            self.assertEqual(proc.returncode, 0, proc.stderr)
            self.assertEqual(len(calls), 1)
            self.assertIn("--require-branch-update-token", calls[0]["argv"])

        # 3. pull_request_review is non-blocking when unset, blocking when var is true.
        proc, calls, _ = execute_workflow_script(event_name="pull_request_review", var_require="")
        self.assertEqual(proc.returncode, 0, proc.stderr)
        self.assertNotIn("--require-branch-update-token", calls[0]["argv"])

        proc, calls, _ = execute_workflow_script(event_name="pull_request_review", var_require="true")
        self.assertEqual(proc.returncode, 0, proc.stderr)
        self.assertIn("--require-branch-update-token", calls[0]["argv"])

        # 4. workflow_dispatch with dry_run=true is non-blocking when unset, blocking when var is true.
        proc, calls, _ = execute_workflow_script(
            event_name="workflow_dispatch", var_require="", dry_run="true"
        )
        self.assertEqual(proc.returncode, 0, proc.stderr)
        self.assertIn("--dry-run", calls[0]["argv"])
        self.assertNotIn("--require-branch-update-token", calls[0]["argv"])

        proc, calls, _ = execute_workflow_script(
            event_name="workflow_dispatch", var_require="true", dry_run="true"
        )
        self.assertEqual(proc.returncode, 0, proc.stderr)
        self.assertIn("--dry-run", calls[0]["argv"])
        self.assertIn("--require-branch-update-token", calls[0]["argv"])

        # 5. workflow_dispatch with recover_stalled=true still fails closed when no token is configured.
        proc, calls, summary = execute_workflow_script(
            event_name="workflow_dispatch", var_require="", recover_stalled="true"
        )
        self.assertEqual(proc.returncode, 1)
        self.assertEqual(calls, [])
        self.assertIn("recover_stalled=true", summary)

        # 6. Configured App token runs --verify-refresh-token first, then passes token to audit.
        proc, calls, _ = execute_workflow_script(
            event_name="schedule", app_token="ghs_app_token_123", verify_exit_code=0
        )
        self.assertEqual(proc.returncode, 0, proc.stderr)
        self.assertEqual(len(calls), 2)
        self.assertIn("--verify-refresh-token", calls[0]["argv"])
        self.assertEqual(calls[0]["branch_token"], "ghs_app_token_123")
        self.assertEqual(calls[0]["argv"][calls[0]["argv"].index("--branch-update-token-source") + 1], "github-app")
        self.assertNotIn("--verify-refresh-token", calls[1]["argv"])
        self.assertEqual(calls[1]["branch_token"], "ghs_app_token_123")
        self.assertNotIn("--require-branch-update-token", calls[1]["argv"])

        proc, calls, _ = execute_workflow_script(
            event_name="schedule",
            var_require="true",
            app_token="ghs_app_token_123",
            verify_exit_code=0,
        )
        self.assertEqual(proc.returncode, 0, proc.stderr)
        self.assertEqual(len(calls), 2)
        self.assertIn("--require-branch-update-token", calls[1]["argv"])

        # 7. If --verify-refresh-token fails, token is cleared (fail closed, never falls back to GH_TOKEN)
        # and audit still runs for triage, honoring opt-in strict mode.
        proc, calls, _ = execute_workflow_script(
            event_name="schedule", app_token="ghs_expired_token", verify_exit_code=1
        )
        self.assertEqual(proc.returncode, 0, proc.stderr)
        self.assertEqual(len(calls), 2)
        self.assertIn("--verify-refresh-token", calls[0]["argv"])
        self.assertEqual(calls[1]["branch_token"], "")
        self.assertEqual(calls[1]["branch_source"], "unset")
        self.assertNotIn("--require-branch-update-token", calls[1]["argv"])

        proc, calls, _ = execute_workflow_script(
            event_name="schedule",
            var_require="true",
            app_token="ghs_expired_token",
            verify_exit_code=1,
        )
        self.assertEqual(proc.returncode, 0, proc.stderr)
        self.assertEqual(len(calls), 2)
        self.assertEqual(calls[1]["branch_token"], "")
        self.assertEqual(calls[1]["branch_source"], "unset")
        self.assertIn("--require-branch-update-token", calls[1]["argv"])

    def test_verify_refresh_token_mode_read_only_and_fail_closed(self) -> None:
        recorded_requests: list[tuple[str, str, str]] = []

        class StubVerifyClient:
            def __init__(self, repo: str, token: str, api_base: str = "https://api.github.com") -> None:
                self.repo = repo
                self.owner, self.name = repo.split("/", 1)
                self.token = token
                self.api_base = api_base.rstrip("/")

            def verify_repository_access(self) -> dict[str, Any]:
                recorded_requests.append(("GET", f"{self.api_base}/repos/{self.owner}/{self.name}", self.token))
                if self.token == "bad-token":
                    raise RuntimeError("GitHub API GET ... failed (401): synthetic-response-body")
                return {"full_name": self.repo, "permissions": {"push": True}}

        # 1. Valid non-GITHUB_TOKEN succeeds with a single read-only GET.
        out = io.StringIO()
        err = io.StringIO()
        with (
            mock.patch.dict(
                "os.environ",
                {"GH_TOKEN": "default-gh", "BRANCH_UPDATE_TOKEN": "valid-app-token"},
                clear=True,
            ),
            mock.patch.object(audit, "GitHubClient", StubVerifyClient),
            contextlib.redirect_stdout(out),
            redirect_stderr(err),
        ):
            rc = audit.main(
                [
                    "--repo",
                    "Kaleaon/Linkpoint-Android",
                    "--branch-update-token-source",
                    "github-app",
                    "--verify-refresh-token",
                ]
            )
        self.assertEqual(rc, 0)
        self.assertIn("Verified refresh credential (source=github-app)", out.getvalue())
        self.assertEqual(
            recorded_requests,
            [("GET", "https://api.github.com/repos/Kaleaon/Linkpoint-Android", "valid-app-token")],
        )

        # 2. Missing token returns 1 without making any API requests.
        recorded_requests.clear()
        err = io.StringIO()
        with (
            mock.patch.dict("os.environ", {"GH_TOKEN": "default-gh"}, clear=True),
            mock.patch.object(audit, "GitHubClient", StubVerifyClient),
            redirect_stderr(err),
        ):
            rc = audit.main(["--repo", "Kaleaon/Linkpoint-Android", "--verify-refresh-token"])
        self.assertEqual(rc, 1)
        self.assertEqual(recorded_requests, [])
        self.assertIn("no valid non-GITHUB_TOKEN", err.getvalue())

        # 3. Token matching GH_TOKEN fails closed and makes zero API requests.
        recorded_requests.clear()
        err = io.StringIO()
        with (
            mock.patch.dict(
                "os.environ",
                {"GH_TOKEN": "same-tok", "BRANCH_UPDATE_TOKEN": "same-tok"},
                clear=True,
            ),
            mock.patch.object(audit, "GitHubClient", StubVerifyClient),
            redirect_stderr(err),
        ):
            rc = audit.main(["--repo", "Kaleaon/Linkpoint-Android", "--verify-refresh-token"])
        self.assertEqual(rc, 1)
        self.assertEqual(recorded_requests, [])
        self.assertIn("fail-closed", err.getvalue())

        # 4. Rejected token returns 1 and logs error without leaking secret.
        recorded_requests.clear()
        err = io.StringIO()
        with (
            mock.patch.dict(
                "os.environ",
                {"GH_TOKEN": "default-gh", "BRANCH_UPDATE_TOKEN": "bad-token"},
                clear=True,
            ),
            mock.patch.object(audit, "GitHubClient", StubVerifyClient),
            redirect_stderr(err),
        ):
            rc = audit.main(["--repo", "Kaleaon/Linkpoint-Android", "--verify-refresh-token"])
        self.assertEqual(rc, 1)
        self.assertIn("unable to verify exact repository and explicit write permission", err.getvalue())
        self.assertNotIn("synthetic-response-body", err.getvalue())
        self.assertNotIn("bad-token", err.getvalue())

        # 5. Real GitHubClient.verify_repository_access rejects permissions.push == False.
        client = audit.GitHubClient(repo="Kaleaon/Linkpoint-Android", token="read-only-tok")
        with mock.patch.object(
            client,
            "_request_json",
            return_value={"full_name": "Kaleaon/Linkpoint-Android", "permissions": {"push": False}},
        ):
            with self.assertRaisesRegex(RuntimeError, "push/write permission"):
                client.verify_repository_access()

    def test_require_branch_update_token_completes_triage_before_exit_1(self) -> None:
        conflict_pr = make_pr(
            number=701,
            mergeable="CONFLICTING",
            merge_state_status="DIRTY",
            behind_by=0,
            head_ref_oid="7" * 40,
            check_contexts=make_passing_checks(),
        )
        stale_pr = make_pr(
            number=702,
            mergeable="MERGEABLE",
            merge_state_status="BEHIND",
            behind_by=40,
            head_ref_oid="8" * 40,
            check_contexts=make_passing_checks(),
        )
        recorded_calls: list[tuple[Any, ...]] = []

        class RecordingMainClient:
            def __init__(self, repo: str, token: str, api_base: str = "https://api.github.com") -> None:
                self.repo = repo
                self.token = token

            def fetch_open_pull_requests(
                self,
                base_branch: str,
                pr_number: int | None = None,
                skip_compare: bool = False,
            ) -> list[Any]:
                return [conflict_pr, stale_pr]

            def add_labels(self, pr_number: int, labels: Sequence[str]) -> None:
                recorded_calls.append(("add_labels", pr_number, tuple(labels)))

            def remove_label(self, pr_number: int, label: str) -> None:
                recorded_calls.append(("remove_label", pr_number, label))

            def create_comment(self, pr_number: int, body: str) -> None:
                recorded_calls.append(("create_comment", pr_number))

            def update_comment(self, comment_id: int, body: str) -> None:
                recorded_calls.append(("update_comment", comment_id))

        with tempfile.TemporaryDirectory() as tmpdir:
            summary_file = Path(tmpdir) / "summary.md"
            err = io.StringIO()
            with (
                mock.patch.dict(
                    "os.environ",
                    {"GH_TOKEN": "default-gh-token", "GITHUB_STEP_SUMMARY": str(summary_file)},
                    clear=True,
                ),
                mock.patch.object(audit, "GitHubClient", RecordingMainClient),
                mock.patch.object(audit, "detect_conflicting_files_git", return_value=("README.md",)),
                contextlib.redirect_stdout(io.StringIO()),
                redirect_stderr(err),
            ):
                rc = audit.main(
                    [
                        "--repo",
                        "Kaleaon/Linkpoint-Android",
                        "--ruleset",
                        str(RULESET_PATH),
                        "--sensitive-paths",
                        str(SENSITIVE_PATHS_FILE),
                        "--max-branch-updates",
                        "10",
                        "--require-branch-update-token",
                    ]
                )
            self.assertEqual(rc, 1)
            # Conflict label, stale label, and triage comments completed before exit 1.
            self.assertIn(("add_labels", 701, (audit.LABEL_MERGE_CONFLICT,)), recorded_calls)
            self.assertIn(("add_labels", 702, (audit.LABEL_STALE_BRANCH,)), recorded_calls)
            self.assertIn(("create_comment", 701), recorded_calls)
            self.assertIn(("create_comment", 702), recorded_calls)
            summary_text = summary_file.read_text(encoding="utf-8")
            self.assertIn("Stale PRs skipped (missing refresh credentials)**: **1**", summary_text)
            self.assertIn("#701", summary_text)
            self.assertIn("#702", summary_text)
            self.assertIn("PR_AUDIT_REQUIRE_BRANCH_UPDATE_TOKEN=false", err.getvalue())

    def test_branch_hygiene_workflow_shares_pinned_github_app_token(self) -> None:
        branch_hygiene_path = REPO_ROOT / ".github/workflows/branch-hygiene.yml"
        ruby_extract = subprocess.run(
            [
                "ruby",
                "-ryaml",
                "-rjson",
                "-e",
                (
                    'wf = YAML.safe_load(File.read(ARGV[0], encoding: "UTF-8"), '
                    "permitted_classes: [Symbol], aliases: true); "
                    "puts JSON.generate(wf)"
                ),
                str(branch_hygiene_path),
            ],
            capture_output=True,
            text=True,
            check=True,
        )
        wf = json.loads(ruby_extract.stdout)
        job = wf["jobs"]["prune-branches"]
        self.assertEqual(job.get("environment"), "pr-automation")
        self.assertIn("github.ref == format('refs/heads/{0}', github.event.repository.default_branch)", job["if"])
        steps = job["steps"]

        checkout = steps[0]
        self.assertEqual(checkout["with"]["ref"], "${{ github.event.repository.default_branch }}")
        self.assertFalse(checkout["with"]["persist-credentials"])

        mint_steps = [
            s
            for s in steps
            if str(s.get("uses") or "").strip() == "./.github/actions/mint-pr-automation-token"
        ]
        self.assertEqual(len(mint_steps), 1)
        mint_step = mint_steps[0]
        self.assertFalse(mint_step.get("continue-on-error", False))
        self.assertEqual(mint_step["with"]["app-id"], "${{ vars.PR_AUDIT_APP_ID || secrets.PR_AUDIT_APP_ID }}")
        self.assertEqual(mint_step["with"]["app-private-key"], "${{ secrets.PR_AUDIT_APP_PRIVATE_KEY }}")
        self.assertEqual(mint_step["with"]["pr-automation-token"], "${{ secrets.PR_AUTOMATION_TOKEN }}")
        self.assertEqual(mint_step["with"]["default-github-token"], "${{ github.token }}")
        self.assertEqual(str(mint_step["with"]["fail-on-verification-error"]), "true")

        prune_step = steps[-1]
        self.assertEqual(prune_step["env"]["PR_CREATE_TOKEN"], "${{ steps.pr-token.outputs.token }}")
        self.assertEqual(prune_step["env"]["PR_CREATE_TOKEN_SOURCE"], "${{ steps.pr-token.outputs.token-source }}")

    def test_pr_branch_cleanup_workflow_shares_pinned_github_app_token(self) -> None:
        cleanup_path = REPO_ROOT / ".github/workflows/pr-branch-cleanup.yml"
        ruby_extract = subprocess.run(
            [
                "ruby",
                "-ryaml",
                "-rjson",
                "-e",
                (
                    'wf = YAML.safe_load(File.read(ARGV[0], encoding: "UTF-8"), '
                    "permitted_classes: [Symbol], aliases: true); "
                    "puts JSON.generate(wf)"
                ),
                str(cleanup_path),
            ],
            capture_output=True,
            text=True,
            check=True,
        )
        wf = json.loads(ruby_extract.stdout)
        self.assertIsNone(wf["jobs"]["pr-close-cleanup"].get("environment"))
        guard_job = wf["jobs"]["post-merge-push-guard"]
        self.assertEqual(guard_job.get("environment"), "pr-automation")
        steps = guard_job["steps"]

        checkout = steps[0]
        self.assertEqual(checkout["with"]["ref"], "${{ github.event.repository.default_branch }}")
        self.assertFalse(checkout["with"]["persist-credentials"])

        mint_steps = [
            s
            for s in steps
            if str(s.get("uses") or "").strip() == "./.github/actions/mint-pr-automation-token"
        ]
        self.assertEqual(len(mint_steps), 1)
        mint_step = mint_steps[0]
        self.assertFalse(mint_step.get("continue-on-error", False))
        self.assertEqual(mint_step["with"]["app-id"], "${{ vars.PR_AUDIT_APP_ID || secrets.PR_AUDIT_APP_ID }}")
        self.assertEqual(mint_step["with"]["app-private-key"], "${{ secrets.PR_AUDIT_APP_PRIVATE_KEY }}")
        self.assertEqual(mint_step["with"]["pr-automation-token"], "${{ secrets.PR_AUTOMATION_TOKEN }}")
        self.assertEqual(mint_step["with"]["default-github-token"], "${{ github.token }}")
        self.assertEqual(str(mint_step["with"]["fail-on-verification-error"]), "true")

        guard_step = steps[-1]
        self.assertEqual(guard_step["env"]["PR_CREATE_TOKEN"], "${{ steps.pr-token.outputs.token }}")
        self.assertEqual(guard_step["env"]["PR_CREATE_TOKEN_SOURCE"], "${{ steps.pr-token.outputs.token-source }}")


class RefreshCredentialVerificationTest(unittest.TestCase):
    def test_configured_app_cannot_silently_fallback_in_shared_composite_action(self) -> None:
        action_path = REPO_ROOT / ".github/actions/mint-pr-automation-token/action.yml"
        action_doc = json.loads(
            subprocess.run(
                [
                    "ruby",
                    "-ryaml",
                    "-rjson",
                    "-e",
                    (
                        'doc = YAML.safe_load(File.read(ARGV[0], encoding: "UTF-8"), '
                        "permitted_classes: [Symbol], aliases: true); "
                        "puts JSON.generate(doc)"
                    ),
                    str(action_path),
                ],
                capture_output=True,
                text=True,
                check=True,
            ).stdout
        )
        action_steps = action_doc["runs"]["steps"]
        app_creds_step = next(s for s in action_steps if s.get("id") == "app-creds")
        app_token_step = next(s for s in action_steps if s.get("id") == "app-token")
        resolve_step = next(s for s in action_steps if s.get("id") == "resolve-and-verify")

        self.assertFalse(app_token_step.get("continue-on-error", False))
        app_uses = str(app_token_step["uses"]).split("#", 1)[0].strip()
        self.assertRegex(app_uses, r"^actions/create-github-app-token@[0-9a-f]{40}$")
        self.assertEqual(app_token_step["with"]["owner"], "${{ github.repository_owner }}")
        self.assertEqual(app_token_step["with"]["repositories"], "${{ github.event.repository.name }}")
        self.assertEqual(app_token_step["with"]["permission-contents"], "write")
        self.assertEqual(app_token_step["with"]["permission-pull-requests"], "write")

        # 1. Partial GitHub App configuration fails closed with remediation in GITHUB_STEP_SUMMARY.
        for app_id, private_key, expected_rc, expected_out in (
            ("12345", "pem-key", 0, "configured=true"),
            ("", "", 0, "configured=false"),
            ("12345", "", 1, ""),
            ("", "pem-key", 1, ""),
        ):
            with self.subTest(phase="app-creds", app_id=bool(app_id), private_key=bool(private_key)):
                with tempfile.TemporaryDirectory() as tmpdir:
                    out_file = Path(tmpdir) / "github_output"
                    summary_file = Path(tmpdir) / "summary.md"
                    out_file.write_text("", encoding="utf-8")
                    summary_file.write_text("", encoding="utf-8")
                    proc = subprocess.run(
                        ["bash", "-c", app_creds_step["run"]],
                        env={
                            "PATH": audit.os.environ.get("PATH", "/usr/bin:/bin"),
                            "GITHUB_OUTPUT": str(out_file),
                            "GITHUB_STEP_SUMMARY": str(summary_file),
                            "PR_AUDIT_APP_ID": app_id,
                            "PR_AUDIT_APP_PRIVATE_KEY": private_key,
                            "CONTEXT_LABEL": "test-context",
                        },
                        capture_output=True,
                        text=True,
                        check=False,
                    )
                    self.assertEqual(proc.returncode, expected_rc, proc.stdout + proc.stderr)
                    if expected_rc == 0:
                        self.assertEqual(out_file.read_text(encoding="utf-8").strip(), expected_out)
                    else:
                        self.assertIn("Incomplete GitHub App configuration", proc.stdout + proc.stderr)
                        self.assertIn("pr-automation", summary_file.read_text(encoding="utf-8"))

        # 2. Configured App mint failure never falls back to PAT; unconfigured App falls back in strict order.
        for configured, app_token, branch_pat, automation_pat, verify_rc, fail_on_verify, expected_rc, expected_token, expected_source in (
            ("true", "", "branch-pat", "auto-pat", 0, "true", 1, "", ""),
            ("true", "dummy-app", "branch-pat", "auto-pat", 0, "true", 0, "dummy-app", "github-app"),
            ("false", "", "branch-pat", "auto-pat", 0, "true", 0, "branch-pat", "BRANCH_UPDATE_TOKEN"),
            ("false", "", "", "auto-pat", 0, "true", 0, "auto-pat", "PR_AUTOMATION_TOKEN"),
            ("false", "", "", "", 0, "true", 0, "", "unset"),
            ("true", "bad-app", "", "", 1, "true", 1, "", ""),
            ("true", "bad-app", "", "", 1, "false", 0, "", "unset"),
        ):
            with self.subTest(
                phase="resolve-and-verify",
                configured=configured,
                app_token=bool(app_token),
                branch_pat=bool(branch_pat),
                automation_pat=bool(automation_pat),
                verify_rc=verify_rc,
                fail_on_verify=fail_on_verify,
            ):
                with tempfile.TemporaryDirectory() as tmpdir:
                    tmp_path = Path(tmpdir)
                    out_file = tmp_path / "github_output"
                    summary_file = tmp_path / "summary.md"
                    out_file.write_text("", encoding="utf-8")
                    summary_file.write_text("", encoding="utf-8")
                    stub_bin = tmp_path / "bin"
                    stub_bin.mkdir()
                    stub_py = stub_bin / "python3"
                    stub_py.write_text(
                        f"#!{sys.executable}\nimport sys\nsys.exit({verify_rc})\n",
                        encoding="utf-8",
                    )
                    stub_py.chmod(0o755)
                    proc = subprocess.run(
                        ["bash", "-c", resolve_step["run"]],
                        env={
                            "PATH": f"{stub_bin}:{audit.os.environ.get('PATH', '/usr/bin:/bin')}",
                            "GITHUB_OUTPUT": str(out_file),
                            "GITHUB_STEP_SUMMARY": str(summary_file),
                            "APP_CONFIGURED": configured,
                            "APP_TOKEN": app_token,
                            "SECRET_BRANCH_UPDATE_TOKEN": branch_pat,
                            "SECRET_PR_AUTOMATION_TOKEN": automation_pat,
                            "DEFAULT_GITHUB_TOKEN": "default-github-token",
                            "TARGET_REPO": "Kaleaon/Linkpoint-Android",
                            "FAIL_ON_VERIFICATION_ERROR": fail_on_verify,
                            "CONTEXT_LABEL": "test-context",
                        },
                        capture_output=True,
                        text=True,
                        check=False,
                    )
                    self.assertEqual(proc.returncode, expected_rc, proc.stdout + proc.stderr)
                    if expected_rc == 0:
                        outputs = dict(
                            line.split("=", 1)
                            for line in out_file.read_text(encoding="utf-8").splitlines()
                            if "=" in line
                        )
                        self.assertEqual(outputs["token"], expected_token)
                        self.assertEqual(outputs["token_source"], expected_source)
                        self.assertNotEqual(outputs["token"], "default-github-token")
                        if verify_rc != 0 and fail_on_verify == "false":
                            self.assertEqual(outputs["app_credential_status"], "verification-failed")
                    else:
                        self.assertNotIn("branch-pat", proc.stdout + proc.stderr)
                        self.assertNotIn("auto-pat", proc.stdout + proc.stderr)

        # 3. All four maintenance workflows call the shared composite action.
        for wf_name in (
            "promote-device-baselines.yml",
            "pr-audit.yml",
            "branch-hygiene.yml",
            "pr-branch-cleanup.yml",
        ):
            source = (REPO_ROOT / ".github/workflows" / wf_name).read_text(encoding="utf-8")
            self.assertIn("uses: ./.github/actions/mint-pr-automation-token", source, wf_name)
            self.assertNotIn("actions/create-github-app-token@", source, wf_name)

    def test_exact_repository_positive_write_permission_is_required(self) -> None:
        client = audit.GitHubClient(repo="Kaleaon/Linkpoint-Android", token="dummy-token")
        valid = {"full_name": "Kaleaon/Linkpoint-Android", "permissions": {"push": True}}
        with mock.patch.object(client, "_request_json", return_value=valid) as request:
            client.verify_repository_access()
            request.assert_called_once_with("GET", "https://api.github.com/repos/Kaleaon/Linkpoint-Android")
        for payload in (
            {"full_name": "Other/Linkpoint-Android", "permissions": {"push": True}},
            {"full_name": "Kaleaon/Other", "permissions": {"push": True}},
            {"full_name": "Kaleaon/Linkpoint-Android"},
            {"full_name": "Kaleaon/Linkpoint-Android", "permissions": {}},
            {"full_name": "Kaleaon/Linkpoint-Android", "permissions": {"push": False}},
            {"full_name": "Kaleaon/Linkpoint-Android", "permissions": {"push": None}},
            {"full_name": "Kaleaon/Linkpoint-Android", "permissions": {"push": "true"}},
            {"full_name": "Kaleaon/Linkpoint-Android", "permissions": {"push": 1}},
        ):
            with self.subTest(payload=payload), mock.patch.object(client, "_request_json", return_value=payload):
                with self.assertRaises(RuntimeError):
                    client.verify_repository_access()

    def test_preflight_never_uses_job_credential_or_logs_api_response(self) -> None:
        args = ["--repo", "Kaleaon/Linkpoint-Android", "--verify-refresh-token"]
        for env in ({"GH_TOKEN": "dummy-job"}, {"GH_TOKEN": "dummy-job", "BRANCH_UPDATE_TOKEN": "dummy-job"}):
            with mock.patch.dict(audit.os.environ, env, clear=True), mock.patch.object(audit, "GitHubClient") as client:
                self.assertEqual(audit.main(args), 1)
                client.assert_not_called()
        with (
            mock.patch.dict(audit.os.environ, {"GH_TOKEN": "dummy-job", "BRANCH_UPDATE_TOKEN": "dummy-distinct"}, clear=True),
            mock.patch.object(audit.GitHubClient, "verify_repository_access", side_effect=RuntimeError("dummy-response-body")),
            contextlib.redirect_stderr(io.StringIO()) as err,
        ):
            self.assertEqual(audit.main(args), 1)
            self.assertNotIn("dummy-response-body", err.getvalue())
            self.assertNotIn("dummy-distinct", err.getvalue())


class DraftPullRequestAuditTests(unittest.TestCase):
    def test_fetch_open_pull_requests_retains_drafts_without_paginating_connections(self) -> None:
        client = audit.GitHubClient(repo="Kaleaon/Linkpoint-Android", token="test-token")
        graphql_calls: list[str] = []
        compare_calls: list[tuple[str, str]] = []

        def fake_graphql(query: str, variables: dict[str, Any]) -> dict[str, Any]:
            graphql_calls.append(query)
            if query != audit.OPEN_PRS_GRAPHQL_QUERY:
                raise AssertionError(f"Unexpected connection pagination query for draft PR: {query[:60]}")
            return {
                "repository": {
                    "pullRequests": {
                        "pageInfo": {"hasNextPage": False, "endCursor": None},
                        "nodes": [
                            {
                                "id": "PR_draft_5047",
                                "number": 5047,
                                "title": "Draft conflicting PR",
                                "url": "https://github.com/Kaleaon/Linkpoint-Android/pull/5047",
                                "updatedAt": "2026-12-20T00:00:00Z",
                                "author": {"login": "dot-bot"},
                                "isDraft": True,
                                "isCrossRepository": False,
                                "mergeable": "CONFLICTING",
                                "mergeStateStatus": "DIRTY",
                                "reviewDecision": "",
                                "baseRefName": "main",
                                "baseRefOid": "1" * 40,
                                "headRefName": "dot/conflict-5047",
                                "headRefOid": "2" * 40,
                                "autoMergeRequest": None,
                                "mergeQueueEntry": None,
                                "labels": {"nodes": [{"name": "keep-draft"}]},
                                # Intentionally mark hasNextPage=True to prove draft pass skips pagination.
                                "files": {"pageInfo": {"hasNextPage": True, "endCursor": "c1"}, "nodes": [{"path": "a.kt"}]},
                                "reviewThreads": {"pageInfo": {"hasNextPage": True, "endCursor": "c2"}, "nodes": []},
                                "latestReviews": {"pageInfo": {"hasNextPage": True, "endCursor": "c3"}, "nodes": []},
                                "comments": {"pageInfo": {"hasNextPage": True, "endCursor": "c4"}, "nodes": []},
                                "commits": {"nodes": []},
                            },
                            {
                                "id": "PR_ready_5048",
                                "number": 5048,
                                "title": "Ready PR",
                                "url": "https://github.com/Kaleaon/Linkpoint-Android/pull/5048",
                                "updatedAt": "2026-12-20T00:00:00Z",
                                "author": {"login": "octocat"},
                                "isDraft": False,
                                "isCrossRepository": False,
                                "mergeable": "MERGEABLE",
                                "mergeStateStatus": "CLEAN",
                                "reviewDecision": "APPROVED",
                                "baseRefName": "main",
                                "baseRefOid": "1" * 40,
                                "headRefName": "fix/ready-5048",
                                "headRefOid": "3" * 40,
                                "autoMergeRequest": None,
                                "mergeQueueEntry": None,
                                "labels": {"nodes": []},
                                "files": {"pageInfo": {"hasNextPage": False, "endCursor": None}, "nodes": [{"path": "b.kt"}]},
                                "reviewThreads": {"pageInfo": {"hasNextPage": False, "endCursor": None}, "nodes": []},
                                "latestReviews": {"pageInfo": {"hasNextPage": False, "endCursor": None}, "nodes": []},
                                "comments": {"pageInfo": {"hasNextPage": False, "endCursor": None}, "nodes": []},
                                "commits": {
                                    "nodes": [
                                        {
                                            "commit": {
                                                "oid": "3" * 40,
                                                "committedDate": "2026-12-20T00:00:00Z",
                                                "statusCheckRollup": {
                                                    "contexts": {
                                                        "pageInfo": {"hasNextPage": False, "endCursor": None},
                                                        "nodes": [],
                                                    }
                                                },
                                            }
                                        }
                                    ]
                                },
                            },
                        ],
                    }
                }
            }

        def fake_compare(base_ref: str, head_sha: str) -> int:
            compare_calls.append((base_ref, head_sha))
            return 45 if head_sha == "2" * 40 else 0

        with (
            mock.patch.object(client, "graphql", side_effect=fake_graphql),
            mock.patch.object(client, "fetch_compare_behind_by", side_effect=fake_compare),
        ):
            snapshots = client.fetch_open_pull_requests(base_branch="main")

        self.assertEqual(len(graphql_calls), 1)
        self.assertEqual([s.number for s in snapshots], [5047, 5048])
        draft_pr = snapshots[0]
        self.assertTrue(draft_pr.is_draft)
        self.assertEqual(draft_pr.head_ref_name, "dot/conflict-5047")
        self.assertEqual(draft_pr.behind_by, 45)
        self.assertEqual(draft_pr.labels, ("keep-draft",))
        self.assertEqual(draft_pr.changed_files, ())
        self.assertEqual(draft_pr.comments, ())
        # Draft PRs must be excluded from duplicate-PR candidate pool.
        self.assertEqual([c.number for c in client.last_open_pr_candidates], [5048])

    def test_draft_pr_label_reconciliation_only_manages_conflict_and_stale_labels(self) -> None:
        # Draft #5047: conflicting + stale -> add merge-conflict and stale-branch, leave keep-draft & auto-merge-excluded untouched.
        draft_conflict_stale = make_pr(
            number=5047,
            is_draft=True,
            mergeable="CONFLICTING",
            merge_state_status="DIRTY",
            behind_by=35,
            head_ref_name="dot/conflict-5047",
            labels=("keep-draft", audit.LABEL_AUTO_MERGE_EXCLUDED),
            check_contexts=make_passing_checks(),
        )
        decision = audit.classify_pr(draft_conflict_stale, audit.DEFAULT_REQUIRED_CHECKS)
        self.assertEqual(decision.classification, "conflicting")
        self.assertTrue(decision.is_conflicting)
        self.assertTrue(decision.is_stale)
        self.assertEqual(
            decision.desired_labels,
            frozenset({audit.LABEL_MERGE_CONFLICT, audit.LABEL_STALE_BRANCH}),
        )
        self.assertFalse(decision.should_enable_auto_merge)
        self.assertFalse(decision.should_direct_merge)
        self.assertFalse(decision.should_close)

        plan = audit.plan_actions(draft_conflict_stale, decision, allow_branch_update=True)
        self.assertEqual(plan.labels_to_add, (audit.LABEL_MERGE_CONFLICT, audit.LABEL_STALE_BRANCH))
        self.assertEqual(plan.labels_to_remove, ())
        self.assertEqual(plan.comment_action, "none")
        self.assertFalse(plan.enable_auto_merge)
        self.assertFalse(plan.direct_merge)
        self.assertFalse(plan.request_branch_update)
        self.assertFalse(plan.close_pr)

        # Draft #4997: clean and fresh, but still carries old merge-conflict & stale-branch + unrelated auto-merge-excluded.
        draft_resolved = make_pr(
            number=4997,
            is_draft=True,
            mergeable="MERGEABLE",
            merge_state_status="CLEAN",
            behind_by=2,
            head_ref_name="stitch/clean-4997",
            labels=(audit.LABEL_MERGE_CONFLICT, audit.LABEL_STALE_BRANCH, audit.LABEL_AUTO_MERGE_EXCLUDED),
            check_contexts=make_passing_checks(),
        )
        resolved_decision = audit.classify_pr(draft_resolved, audit.DEFAULT_REQUIRED_CHECKS)
        self.assertEqual(resolved_decision.classification, "draft")
        self.assertEqual(resolved_decision.desired_labels, frozenset())
        resolved_plan = audit.plan_actions(draft_resolved, resolved_decision, allow_branch_update=True)
        self.assertEqual(resolved_plan.labels_to_add, ())
        self.assertEqual(
            resolved_plan.labels_to_remove,
            (audit.LABEL_MERGE_CONFLICT, audit.LABEL_STALE_BRANCH),
        )
        self.assertEqual(resolved_plan.comment_action, "none")

    def test_audit_pull_requests_dry_run_reports_drafts_with_zero_mutations_and_step_summary(self) -> None:
        client = RecordingClient()
        branch_client = RecordingClient()
        prs = [
            make_pr(
                number=4997,
                is_draft=True,
                mergeable="CONFLICTING",
                merge_state_status="DIRTY",
                behind_by=50,
                head_ref_name="dot/pr-4997",
                labels=(),
            ),
            make_pr(
                number=5047,
                is_draft=True,
                mergeable="CONFLICTING",
                merge_state_status="DIRTY",
                behind_by=5,
                head_ref_name="dot/pr-5047",
                labels=(),
            ),
            make_pr(
                number=5050,
                is_draft=True,
                mergeable="MERGEABLE",
                merge_state_status="BEHIND",
                behind_by=25,
                head_ref_name="stitch/pr-5050",
                labels=(),
            ),
            make_pr(
                number=5051,
                is_draft=False,
                mergeable="MERGEABLE",
                merge_state_status="CLEAN",
                behind_by=0,
                head_ref_name="fix/pr-5051",
                check_contexts=make_passing_checks(),
            ),
        ]

        results = audit.audit_pull_requests(
            client=client,
            pull_requests=prs,
            required_checks=audit.DEFAULT_REQUIRED_CHECKS,
            merge_method="MERGE",
            dry_run=True,
            branch_update_client=branch_client,
            max_branch_updates=5,
        )

        # Zero mutations in dry-run.
        self.assertEqual(client.calls, [])
        self.assertEqual(branch_client.calls, [])

        by_num = {r["number"]: r for r in results}
        self.assertTrue(by_num[4997]["is_draft"])
        self.assertEqual(by_num[4997]["classification"], "conflicting")
        self.assertEqual(by_num[4997]["desired_labels"], ["merge-conflict", "stale-branch"])
        self.assertTrue(by_num[5047]["is_draft"])
        self.assertEqual(by_num[5047]["classification"], "conflicting")
        self.assertEqual(by_num[5047]["desired_labels"], ["merge-conflict"])
        self.assertTrue(by_num[5050]["is_draft"])
        self.assertEqual(by_num[5050]["classification"], "draft")
        self.assertEqual(by_num[5050]["desired_labels"], ["stale-branch"])

        summary = audit.format_step_summary(results, dry_run=True)
        self.assertIn("Audited **1** open non-draft pull request(s).", summary)
        self.assertIn("### Draft Pull Requests", summary)
        self.assertIn("**Total open drafts**: **3**", summary)
        self.assertIn("**Conflicting drafts (`merge-conflict`)**: **2**", summary)
        self.assertIn("**Stale drafts (`stale-branch`)**: **2**", summary)
        self.assertIn("| `dot/` | 2 | 2 | 1 |", summary)
        self.assertIn("| `stitch/` | 1 | 0 | 1 |", summary)
        self.assertIn("#4997, #5047", summary)

    def test_audit_pull_requests_live_drafts_only_mutate_conflict_and_stale_labels(self) -> None:
        client = RecordingClient()
        branch_client = RecordingClient()
        draft_pr = make_pr(
            number=5047,
            is_draft=True,
            mergeable="CONFLICTING",
            merge_state_status="DIRTY",
            behind_by=40,
            head_ref_name="dot/pr-5047",
            labels=(),
            check_contexts=make_passing_checks(),
        )
        results = audit.audit_pull_requests(
            client=client,
            pull_requests=[draft_pr],
            required_checks=audit.DEFAULT_REQUIRED_CHECKS,
            merge_method="MERGE",
            dry_run=False,
            branch_update_client=branch_client,
            max_branch_updates=5,
        )
        self.assertEqual(
            client.calls,
            [("add_labels", 5047, ["merge-conflict", "stale-branch"])],
        )
        self.assertEqual(branch_client.calls, [])
        self.assertEqual(len(results), 1)
        summary = audit.format_step_summary(results, dry_run=False)
        self.assertIn("No open non-draft pull requests found.", summary)
        self.assertIn("### Draft Pull Requests", summary)

    def test_refresh_credential_readiness_checklist_and_non_blocking_exit(self) -> None:
        summary = audit.format_step_summary(
            [],
            dry_run=False,
            branch_update_token_configured=False,
            branch_update_token_source="unset",
            stale_skipped_missing_token=42,
            require_branch_update_token=False,
            app_credential_status="unset",
            branch_update_token_status="unset",
            pr_automation_token_status="unset",
        )
        self.assertIn("### Refresh Credential Readiness", summary)
        self.assertIn("| `PR_AUDIT_APP_ID` / `PR_AUDIT_APP_PRIVATE_KEY` | 1 (Recommended — GitHub App) | `unset` |", summary)
        self.assertIn("| `BRANCH_UPDATE_TOKEN` | 2 (Fine-grained PAT fallback) | `unset` |", summary)
        self.assertIn("| `PR_AUTOMATION_TOKEN` | 3 (Legacy PAT fallback) | `unset` |", summary)
        self.assertIn("Eligible stale PRs skipped (`stale_skipped_missing_token`)**: **42**", summary)
        self.assertIn("disabled (non-blocking; `PR_AUDIT_REQUIRE_BRANCH_UPDATE_TOKEN=false`)", summary)
        self.assertIn("Onboarding checklist (`docs/AUTO-PUBLISH.md`)", summary)

        active_summary = audit.format_step_summary(
            [],
            dry_run=False,
            branch_update_token_configured=True,
            branch_update_token_source="github-app",
            stale_skipped_missing_token=0,
            require_branch_update_token=True,
            app_credential_status="configured",
            branch_update_token_status="unset",
            pr_automation_token_status="configured",
        )
        self.assertIn("| `PR_AUDIT_APP_ID` / `PR_AUDIT_APP_PRIVATE_KEY` | 1 (Recommended — GitHub App) | `active` |", active_summary)
        self.assertIn("| `PR_AUTOMATION_TOKEN` | 3 (Legacy PAT fallback) | `configured` |", active_summary)
        self.assertIn("enabled (`PR_AUDIT_REQUIRE_BRANCH_UPDATE_TOKEN=true`)", active_summary)
        self.assertNotIn("Onboarding checklist (`docs/AUTO-PUBLISH.md`)", active_summary)

        # Verify main() exits 0 without refresh credentials when --require-branch-update-token is omitted
        # and writes the structured readiness checklist with exact stale_skipped_missing_token count.
        stale_pr = make_pr(
            number=7001,
            is_draft=False,
            mergeable="MERGEABLE",
            merge_state_status="BEHIND",
            behind_by=25,
            head_ref_name="dot/stale-refresh",
            check_contexts=make_passing_checks(),
        )
        fake_client = RecordingClient()
        fake_client.fetch_open_pull_requests = lambda **kwargs: [stale_pr]  # type: ignore[method-assign]
        with tempfile.TemporaryDirectory() as tmpdir:
            summary_file = Path(tmpdir) / "step-summary.md"
            env = {
                "GH_TOKEN": "gh-default-token",
                "GITHUB_STEP_SUMMARY": str(summary_file),
            }
            with (
                mock.patch.dict(audit.os.environ, env, clear=True),
                mock.patch.object(audit, "GitHubClient", return_value=fake_client),
                contextlib.redirect_stdout(io.StringIO()),
                contextlib.redirect_stderr(io.StringIO()),
            ):
                rc = audit.main(
                    [
                        "--repo",
                        "Kaleaon/Linkpoint-Android",
                        "--ruleset",
                        str(REPO_ROOT / ".github/rulesets/main-protection.json"),
                        "--repo-root",
                        str(REPO_ROOT),
                        "--dry-run",
                        "--app-credential-status",
                        "unset",
                        "--branch-update-token-status",
                        "unset",
                        "--pr-automation-token-status",
                        "unset",
                    ]
                )
            self.assertEqual(rc, 0)
            written = summary_file.read_text(encoding="utf-8")
            self.assertIn("### Refresh Credential Readiness", written)
            self.assertIn("Eligible stale PRs skipped (`stale_skipped_missing_token`)**: **1**", written)

        wf_text = PR_AUDIT_WORKFLOW_PATH.read_text(encoding="utf-8")
        self.assertIn('--app-credential-status "${APP_CREDENTIAL_STATUS}"', wf_text)
        self.assertIn('--branch-update-token-status "${BRANCH_UPDATE_TOKEN_SLOT_STATUS}"', wf_text)
        self.assertIn('--pr-automation-token-status "${PR_AUTOMATION_TOKEN_SLOT_STATUS}"', wf_text)


class LocalCommitReuseAndQueueTelemetryTests(unittest.TestCase):
    def test_count_first_parent_behind_by_git_reuses_local_commit_without_git_fetch(self) -> None:
        recorded_cmds: list[list[str]] = []

        def fake_run(cmd: list[str], **kwargs: Any) -> subprocess.CompletedProcess[str]:
            recorded_cmds.append(list(cmd))
            if cmd[:3] == ["git", "cat-file", "-e"]:
                return subprocess.CompletedProcess(cmd, 0, stdout="", stderr="")
            if cmd[:2] == ["git", "merge-base"]:
                return subprocess.CompletedProcess(cmd, 0, stdout="c" * 40 + "\n", stderr="")
            if cmd[:2] == ["git", "rev-list"]:
                return subprocess.CompletedProcess(cmd, 0, stdout="7\n", stderr="")
            raise AssertionError(f"Unexpected git command (expected no fetch): {cmd}")

        with mock.patch.object(audit.subprocess, "run", side_effect=fake_run):
            behind = audit.count_first_parent_behind_by_git(
                repo_root="/tmp/fake-repo",
                base_sha="a" * 40,
                pr_number=4201,
                head_sha="b" * 40,
                base_ref="main",
                ensure_unshallow=False,
                resolved_base_sha="a" * 40,
                fetch_base_ref=False,
            )

        self.assertEqual(behind, 7)
        self.assertEqual(
            recorded_cmds,
            [
                ["git", "cat-file", "-e", f"{'b' * 40}^{{commit}}"],
                ["git", "merge-base", "a" * 40, "b" * 40],
                ["git", "rev-list", "--first-parent", "--count", f"{'c' * 40}..{'a' * 40}"],
            ],
        )

    def test_count_first_parent_behind_by_git_fetches_pr_head_when_missing_locally(self) -> None:
        recorded_cmds: list[list[str]] = []

        def fake_run(cmd: list[str], **kwargs: Any) -> subprocess.CompletedProcess[str]:
            recorded_cmds.append(list(cmd))
            if cmd[:3] == ["git", "cat-file", "-e"]:
                return subprocess.CompletedProcess(cmd, 1, stdout="", stderr="missing")
            if cmd[:2] == ["git", "fetch"]:
                return subprocess.CompletedProcess(cmd, 0, stdout="", stderr="")
            if cmd[:2] == ["git", "merge-base"]:
                return subprocess.CompletedProcess(cmd, 0, stdout="c" * 40 + "\n", stderr="")
            if cmd[:2] == ["git", "rev-list"]:
                return subprocess.CompletedProcess(cmd, 0, stdout="12\n", stderr="")
            raise AssertionError(f"Unexpected git command: {cmd}")

        with mock.patch.object(audit.subprocess, "run", side_effect=fake_run):
            behind = audit.count_first_parent_behind_by_git(
                repo_root="/tmp/fake-repo",
                base_sha="a" * 40,
                pr_number=4202,
                head_sha="b" * 40,
                base_ref="main",
                ensure_unshallow=False,
                resolved_base_sha="a" * 40,
                fetch_base_ref=False,
            )

        self.assertEqual(behind, 12)
        self.assertEqual(
            recorded_cmds,
            [
                ["git", "cat-file", "-e", f"{'b' * 40}^{{commit}}"],
                ["git", "fetch", "--no-tags", "origin", "pull/4202/head"],
                ["git", "merge-base", "a" * 40, "FETCH_HEAD"],
                ["git", "rev-list", "--first-parent", "--count", f"{'c' * 40}..{'a' * 40}"],
            ],
        )

    def test_fetch_open_pull_requests_skip_compare_skips_non_draft_and_keeps_draft(self) -> None:
        client = audit.GitHubClient(repo="Kaleaon/Linkpoint-Android", token="test-token")
        compare_calls: list[tuple[str, str]] = []

        def fake_graphql(query: str, variables: dict[str, Any]) -> dict[str, Any]:
            return {
                "repository": {
                    "pullRequests": {
                        "pageInfo": {"hasNextPage": False, "endCursor": None},
                        "nodes": [
                            {
                                "id": "PR_draft_7101",
                                "number": 7101,
                                "title": "Draft PR",
                                "url": "https://github.com/Kaleaon/Linkpoint-Android/pull/7101",
                                "updatedAt": "2026-12-20T00:00:00Z",
                                "author": {"login": "octocat"},
                                "isDraft": True,
                                "isCrossRepository": False,
                                "mergeable": "MERGEABLE",
                                "mergeStateStatus": "BEHIND",
                                "reviewDecision": "",
                                "baseRefName": "main",
                                "baseRefOid": "1" * 40,
                                "headRefName": "draft/7101",
                                "headRefOid": "2" * 40,
                                "autoMergeRequest": None,
                                "mergeQueueEntry": None,
                                "labels": {"nodes": []},
                                "files": {"pageInfo": {"hasNextPage": False, "endCursor": None}, "nodes": []},
                                "reviewThreads": {"pageInfo": {"hasNextPage": False, "endCursor": None}, "nodes": []},
                                "latestReviews": {"pageInfo": {"hasNextPage": False, "endCursor": None}, "nodes": []},
                                "comments": {"pageInfo": {"hasNextPage": False, "endCursor": None}, "nodes": []},
                                "commits": {"nodes": []},
                            },
                            {
                                "id": "PR_ready_7102",
                                "number": 7102,
                                "title": "Ready PR",
                                "url": "https://github.com/Kaleaon/Linkpoint-Android/pull/7102",
                                "updatedAt": "2026-12-20T00:00:00Z",
                                "author": {"login": "octocat"},
                                "isDraft": False,
                                "isCrossRepository": False,
                                "mergeable": "MERGEABLE",
                                "mergeStateStatus": "BEHIND",
                                "reviewDecision": "APPROVED",
                                "baseRefName": "main",
                                "baseRefOid": "1" * 40,
                                "headRefName": "fix/7102",
                                "headRefOid": "3" * 40,
                                "autoMergeRequest": None,
                                "mergeQueueEntry": None,
                                "labels": {"nodes": []},
                                "files": {"pageInfo": {"hasNextPage": False, "endCursor": None}, "nodes": [{"path": "a.kt"}]},
                                "reviewThreads": {"pageInfo": {"hasNextPage": False, "endCursor": None}, "nodes": []},
                                "latestReviews": {"pageInfo": {"hasNextPage": False, "endCursor": None}, "nodes": []},
                                "comments": {"pageInfo": {"hasNextPage": False, "endCursor": None}, "nodes": []},
                                "commits": {"nodes": []},
                            },
                        ],
                    }
                }
            }

        def fake_compare(base_ref: str, head_sha: str) -> int:
            compare_calls.append((base_ref, head_sha))
            return 25

        with (
            mock.patch.object(client, "graphql", side_effect=fake_graphql),
            mock.patch.object(client, "fetch_compare_behind_by", side_effect=fake_compare),
        ):
            snapshots = client.fetch_open_pull_requests(base_branch="main", skip_compare=True)

        self.assertEqual(len(snapshots), 2)
        self.assertEqual(snapshots[0].number, 7101)
        self.assertEqual(snapshots[0].behind_by, 25)
        self.assertEqual(snapshots[1].number, 7102)
        self.assertIsNone(snapshots[1].behind_by)
        # Only the draft PR called /compare; the non-draft PR skipped it.
        self.assertEqual(compare_calls, [("main", "2" * 40)])

    def test_audit_pull_requests_falls_back_to_compare_when_skipped_and_git_returns_none(self) -> None:
        compare_calls: list[tuple[str, str]] = []

        class FallbackClient(RecordingClient):
            def fetch_compare_behind_by(self, base_ref: str, head_sha: str) -> int | None:
                compare_calls.append((base_ref, head_sha))
                return 24

        client = FallbackClient()
        pr = make_pr(
            number=7103,
            mergeable="MERGEABLE",
            merge_state_status="BEHIND",
            behind_by=None,
            base_ref_name="main",
            base_ref_oid="1" * 40,
            head_ref_oid="4" * 40,
            check_contexts=make_passing_checks(),
        )
        with tempfile.TemporaryDirectory() as tmpdir:
            with redirect_stderr(io.StringIO()):
                results = audit.audit_pull_requests(
                    client=client,
                    pull_requests=(pr,),
                    required_checks=audit.DEFAULT_REQUIRED_CHECKS,
                    merge_method="MERGE",
                    repo_root=tmpdir,
                    sensitive_policy={},
                )
        self.assertEqual(compare_calls, [("main", "4" * 40)])
        self.assertEqual(results[0]["behind_by"], 24)
        self.assertIn(audit.LABEL_STALE_BRANCH, results[0]["desired_labels"])

    def test_main_passes_skip_compare_based_on_repo_root(self) -> None:
        captured_skip_compare: list[bool] = []

        class CaptureClient:
            def __init__(self, repo: str, token: str, api_base: str = "https://api.github.com") -> None:
                self.repo = repo
                self.token = token

            def fetch_open_pull_requests(
                self,
                base_branch: str,
                pr_number: int | None = None,
                skip_compare: bool = False,
            ) -> list[Any]:
                captured_skip_compare.append(skip_compare)
                return []

        base_argv = [
            "--repo",
            "Kaleaon/Linkpoint-Android",
            "--ruleset",
            str(RULESET_PATH),
            "--sensitive-paths",
            str(SENSITIVE_PATHS_FILE),
        ]
        with (
            mock.patch.dict("os.environ", {"GH_TOKEN": "tok"}, clear=True),
            mock.patch.object(audit, "GitHubClient", CaptureClient),
            contextlib.redirect_stdout(io.StringIO()),
        ):
            self.assertEqual(audit.main(base_argv), 0)
            self.assertEqual(audit.main([*base_argv, "--repo-root", ""]), 0)
        self.assertEqual(captured_skip_compare, [True, False])

    def test_dynamic_queue_telemetry_healthy_saturated_and_fail_open(self) -> None:
        class HealthyClient:
            def fetch_workflow_runs_by_status(self, status: str) -> list[dict[str, Any]]:
                if status == "queued":
                    return [
                        {"id": 1, "path": ".github/workflows/ci.yml"},
                        {"id": 2, "path": "dynamic/dependency-graph/auto-submission"},
                    ]
                return [{"id": 3, "path": ".github/workflows/pr-audit.yml"}]

        healthy = audit.collect_dynamic_queue_telemetry(HealthyClient(), warning_threshold=10)
        assert healthy is not None
        self.assertEqual(healthy.total_queued, 2)
        self.assertEqual(healthy.dynamic_queued, 1)
        self.assertFalse(healthy.queue_saturated)
        healthy_md = audit.format_step_summary([], dry_run=True, dynamic_queue_telemetry=healthy)
        self.assertIn("### Actions Queue Health (`dynamic/*` Workflows)", healthy_md)
        self.assertIn("`OK`", healthy_md)

        class SaturatedClient:
            def fetch_workflow_runs_by_status(self, status: str) -> list[dict[str, Any]]:
                if status == "queued":
                    return [
                        *[{"id": i, "path": "dynamic/dependency-graph/auto-submission"} for i in range(1, 8)],
                        *[{"id": i, "path": "dynamic/github-code-scanning/codeql"} for i in range(8, 13)],
                        {"id": 99, "path": ".github/workflows/ci.yml"},
                    ]
                return [{"id": 100, "path": "dynamic/dependency-graph/auto-submission"}]

        saturated = audit.collect_dynamic_queue_telemetry(SaturatedClient(), warning_threshold=10)
        assert saturated is not None
        self.assertEqual(saturated.total_queued, 13)
        self.assertEqual(saturated.dynamic_queued, 12)
        self.assertEqual(saturated.dynamic_in_progress, 1)
        self.assertTrue(saturated.queue_saturated)
        saturated_md = audit.format_step_summary([], dry_run=False, dynamic_queue_telemetry=saturated)
        self.assertIn("WARNING (queue saturated)", saturated_md)
        self.assertIn(audit.CUTOVER_RUNBOOK_PATH, saturated_md)
        self.assertIn(audit.DRAIN_WORKFLOW_PATH, saturated_md)

        class FailingClient:
            def fetch_workflow_runs_by_status(self, status: str) -> list[dict[str, Any]]:
                raise RuntimeError("transient 502")

        err_buf = io.StringIO()
        with redirect_stderr(err_buf):
            failed = audit.collect_dynamic_queue_telemetry(FailingClient(), warning_threshold=10)
        assert failed is not None
        self.assertIsNotNone(failed.error)
        self.assertFalse(failed.queue_saturated)
        failed_md = audit.format_step_summary([], dry_run=False, dynamic_queue_telemetry=failed)
        self.assertIn("unavailable (fail-open)", failed_md)

    def test_guarded_pre_merge_auto_closure_closes_automated_stitch_duplicates_when_canonical_mergeable(
        self,
    ) -> None:
        args_default = audit.parse_args(["--repo", "Kaleaon/Linkpoint-Android"])
        self.assertFalse(args_default.close_automated_duplicates)
        args_enabled = audit.parse_args(
            ["--repo", "Kaleaon/Linkpoint-Android", "--close-automated-duplicates"]
        )
        self.assertTrue(args_enabled.close_automated_duplicates)

        canon = make_pr(
            number=7400,
            node_id="PR_7400",
            title="Fix inventory filter debounce",
            head_ref_name="stitch/inventory-filter-debounce-jm0-11111111-2222-3333-4444-555555555555",
            changed_files=("app/src/main/kotlin/InventoryFilter.kt",),
            mergeable="MERGEABLE",
            merge_state_status="CLEAN",
        )
        dup_slug = make_pr(
            number=7401,
            node_id="PR_7401",
            title="Debounce inventory filter updates",
            head_ref_name="stitch/inventory-filter-debounce-jm1-aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee",
            changed_files=("app/src/main/kotlin/InventoryFilter.kt",),
            mergeable="MERGEABLE",
            comments=(
                audit.ExistingComment(
                    database_id=1,
                    author_login="github-actions[bot]",
                    body=f"{audit.COMMENT_MARKER}\n### Automated PR Conflict & Merge Queue Triage",
                ),
                audit.ExistingComment(
                    database_id=2,
                    author_login="coderabbitai[bot]",
                    body="Automated review summary",
                ),
            ),
            latest_reviews=(
                audit.PullRequestReview(author_login="coderabbitai[bot]", state="COMMENTED"),
            ),
        )
        # Default (flag disabled): duplicate stays open while canonical is open.
        rec_default = RecordingClient(active_run_ids_by_pr={7400: [101], 7401: [102]})
        res_default = audit.audit_pull_requests(
            client=rec_default,
            pull_requests=[canon, dup_slug],
            required_checks=audit.DEFAULT_REQUIRED_CHECKS,
            merge_method="MERGE",
            sensitive_policy={},
        )
        by_num_default = {r["number"]: r for r in res_default}
        self.assertTrue(by_num_default[7401]["is_duplicate"])
        self.assertFalse(by_num_default[7401]["should_close"])
        self.assertNotIn(("close_pull_request", "PR_7401"), rec_default.calls)

        # Opt-in enabled: automated stitch/* branch-slug duplicate closes, cancels CI, and links canonical.
        rec_enabled = RecordingClient(active_run_ids_by_pr={7400: [201], 7401: [202]})
        res_enabled = audit.audit_pull_requests(
            client=rec_enabled,
            pull_requests=[canon, dup_slug],
            required_checks=audit.DEFAULT_REQUIRED_CHECKS,
            merge_method="MERGE",
            sensitive_policy={},
            close_automated_duplicates=True,
        )
        by_num_enabled = {r["number"]: r for r in res_enabled}
        self.assertFalse(by_num_enabled[7400]["should_close"])
        self.assertTrue(by_num_enabled[7401]["should_close"])
        self.assertTrue(by_num_enabled[7401]["closed"])
        self.assertIn("#7400", by_num_enabled[7401]["close_reason"] or "")
        self.assertIn("inventory-filter-debounce", by_num_enabled[7401]["close_reason"] or "")
        self.assertIn(("cancel_active_pr_workflow_runs", 7401, dup_slug.head_ref_oid), rec_enabled.calls)
        self.assertIn(("close_pull_request", "PR_7401"), rec_enabled.calls)
        self.assertNotIn(("cancel_active_pr_workflow_runs", 7400, canon.head_ref_oid), rec_enabled.calls)
        self.assertNotIn(("close_pull_request", "PR_7400"), rec_enabled.calls)
        comment_body = next(
            c[2] for c in rec_enabled.calls if c[0] == "update_comment" and c[1] == 1
        )
        self.assertIn("#7400", comment_body)
        self.assertIn(audit.AUTO_CLOSE_COMMENT_MARKER, comment_body)

        # Exact normalized title match also closes in single-PR event-driven mode via DuplicatePrCandidate.
        canon_candidate = audit.DuplicatePrCandidate(
            number=7410,
            title="Harden avatar texture cache eviction",
            base_ref_name="main",
            is_draft=False,
            in_merge_queue=False,
            changed_files=("app/src/main/kotlin/TextureCache.kt",),
            files_complete=True,
            mergeable="MERGEABLE",
            merge_state_status="CLEAN",
            is_cross_repository=False,
            head_ref_name="feature/manual-canonical",
        )
        dup_title = make_pr(
            number=7411,
            node_id="PR_7411",
            title="[WIP] Harden avatar texture cache eviction",
            head_ref_name="stitch/texture-cache-eviction-jm1-12345678-1234-1234-1234-1234567890ab",
            changed_files=("app/src/main/kotlin/TextureCache.kt",),
            mergeable="MERGEABLE",
        )
        rec_single = RecordingClient(active_run_ids_by_pr={7411: [301]})
        res_single = audit.audit_pull_requests(
            client=rec_single,
            pull_requests=[dup_title],
            all_open_prs=[canon_candidate],
            required_checks=audit.DEFAULT_REQUIRED_CHECKS,
            merge_method="MERGE",
            sensitive_policy={},
            close_automated_duplicates=True,
        )
        self.assertTrue(res_single[0]["should_close"])
        self.assertTrue(res_single[0]["closed"])
        self.assertIn("#7410", res_single[0]["close_reason"] or "")
        self.assertIn(("cancel_active_pr_workflow_runs", 7411, dup_title.head_ref_oid), rec_single.calls)
        self.assertIn(("close_pull_request", "PR_7411"), rec_single.calls)

    def test_guarded_pre_merge_auto_closure_preserves_human_and_unsafe_prs(self) -> None:
        base_canon = make_pr(
            number=7420,
            node_id="PR_7420",
            title="Stabilize HUD status pills",
            head_ref_name="stitch/hud-status-pills-jm0-11111111-2222-3333-4444-555555555555",
            changed_files=("app/src/main/kotlin/HudStatus.kt", "app/src/main/kotlin/HudPills.kt"),
            mergeable="MERGEABLE",
            merge_state_status="CLEAN",
        )
        base_dup_kwargs: dict[str, Any] = {
            "number": 7421,
            "node_id": "PR_7421",
            "title": "Stabilize HUD status pills",
            "head_ref_name": "stitch/hud-status-pills-jm1-aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee",
            "changed_files": ("app/src/main/kotlin/HudStatus.kt", "app/src/main/kotlin/HudPills.kt"),
            "mergeable": "MERGEABLE",
        }

        cases: list[tuple[str, audit.PullRequestSnapshot, audit.PullRequestSnapshot]] = [
            (
                "human_branch_name",
                base_canon,
                make_pr(**{**base_dup_kwargs, "head_ref_name": "feature/hud-status-pills"}),
            ),
            (
                "human_comment",
                base_canon,
                make_pr(
                    **{
                        **base_dup_kwargs,
                        "comments": (
                            audit.ExistingComment(
                                database_id=10,
                                author_login="Kaleaon",
                                body="Hold on, keeping this branch for reference.",
                            ),
                        ),
                    }
                ),
            ),
            (
                "human_review_approval",
                base_canon,
                make_pr(
                    **{
                        **base_dup_kwargs,
                        "review_decision": "APPROVED",
                        "latest_reviews": (
                            audit.PullRequestReview(author_login="Kaleaon", state="APPROVED"),
                        ),
                    }
                ),
            ),
            (
                "human_review_comment",
                base_canon,
                make_pr(
                    **{
                        **base_dup_kwargs,
                        "latest_reviews": (
                            audit.PullRequestReview(author_login="reviewer1", state="COMMENTED"),
                        ),
                    }
                ),
            ),
            (
                "truncated_reviews",
                base_canon,
                make_pr(**{**base_dup_kwargs, "reviews_complete": False}),
            ),
            (
                "truncated_duplicate_files",
                base_canon,
                make_pr(**{**base_dup_kwargs, "files_complete": False}),
            ),
            (
                "truncated_canonical_files",
                make_pr(**{**base_canon.__dict__, "files_complete": False}),
                make_pr(**base_dup_kwargs),
            ),
            (
                "fork_duplicate",
                base_canon,
                make_pr(**{**base_dup_kwargs, "is_cross_repository": True}),
            ),
            (
                "non_main_base",
                make_pr(**{**base_canon.__dict__, "base_ref_name": "release/2.0"}),
                make_pr(**{**base_dup_kwargs, "base_ref_name": "release/2.0"}),
            ),
            (
                "canonical_empty_diff",
                make_pr(**{**base_canon.__dict__, "changed_files": ()}),
                make_pr(**base_dup_kwargs),
            ),
            (
                "canonical_dirty",
                make_pr(**{**base_canon.__dict__, "merge_state_status": "DIRTY"}),
                make_pr(**base_dup_kwargs),
            ),
            (
                "opt_out_label",
                base_canon,
                make_pr(**{**base_dup_kwargs, "labels": ("keep-open",)}),
            ),
            (
                "file_overlap_only_no_slug_or_title_match",
                base_canon,
                make_pr(
                    **{
                        **base_dup_kwargs,
                        "title": "Refactor HUD pill typography",
                        "head_ref_name": "stitch/hud-pill-typography-jm1-aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee",
                    }
                ),
            ),
        ]

        for case_name, canon_pr, dup_pr in cases:
            with self.subTest(case=case_name):
                rec = RecordingClient(active_run_ids_by_pr={7420: [401], 7421: [402]})
                results = audit.audit_pull_requests(
                    client=rec,
                    pull_requests=[canon_pr, dup_pr],
                    required_checks=audit.DEFAULT_REQUIRED_CHECKS,
                    merge_method="MERGE",
                    sensitive_policy={},
                    close_automated_duplicates=True,
                )
                by_num = {r["number"]: r for r in results}
                self.assertFalse(by_num[7421]["should_close"], msg=f"unexpected close for {case_name}")
                self.assertNotIn(("close_pull_request", "PR_7421"), rec.calls)

    def test_unknown_canonical_mergeability_defers_cancellation_and_pre_merge_closure(self) -> None:
        older_unknown = make_pr(
            number=7470,
            node_id="PR_7470",
            title="Fix voice telemetry reconnect",
            head_ref_name="stitch/voice-telemetry-reconnect-jm0-11111111-2222-3333-4444-555555555555",
            changed_files=("app/src/main/kotlin/VoiceTelemetry.kt",),
            mergeable="UNKNOWN",
            merge_state_status="UNKNOWN",
        )
        newer_healthy = make_pr(
            number=7479,
            node_id="PR_7479",
            title="Fix voice telemetry reconnect",
            head_ref_name="stitch/voice-telemetry-reconnect-jm1-aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee",
            changed_files=("app/src/main/kotlin/VoiceTelemetry.kt",),
            mergeable="MERGEABLE",
            merge_state_status="CLEAN",
            check_contexts=(
                {"__typename": "CheckRun", "name": "verify / Verify Gate", "status": "IN_PROGRESS", "conclusion": ""},
            ),
        )
        # Step 1: While older sibling #7470 is UNKNOWN, triage must NOT cancel #7479's runs or close #7479.
        rec_unknown = RecordingClient(active_run_ids_by_pr={7470: [5001], 7479: [5002]})
        res_unknown = audit.audit_pull_requests(
            client=rec_unknown,
            pull_requests=[older_unknown, newer_healthy],
            required_checks=audit.DEFAULT_REQUIRED_CHECKS,
            merge_method="MERGE",
            sensitive_policy={},
            close_automated_duplicates=True,
        )
        by_num_unknown = {r["number"]: r for r in res_unknown}
        self.assertTrue(by_num_unknown[7479]["is_duplicate"])
        self.assertEqual(by_num_unknown[7479]["duplicate_of"], 7470)
        self.assertFalse(by_num_unknown[7479]["should_close"])
        self.assertNotIn(("cancel_active_pr_workflow_runs", 7479, newer_healthy.head_ref_oid), rec_unknown.calls)
        self.assertNotIn(("close_pull_request", "PR_7479"), rec_unknown.calls)

        # Step 2a: If #7470 resolves to CONFLICTING, #7479 becomes canonical and retains its active runs.
        older_conflicting = make_pr(
            **{**older_unknown.__dict__, "mergeable": "CONFLICTING", "merge_state_status": "DIRTY"}
        )
        rec_flip = RecordingClient(active_run_ids_by_pr={7470: [5001], 7479: [5002]})
        res_flip = audit.audit_pull_requests(
            client=rec_flip,
            pull_requests=[older_conflicting, newer_healthy],
            required_checks=audit.DEFAULT_REQUIRED_CHECKS,
            merge_method="MERGE",
            sensitive_policy={},
            close_automated_duplicates=True,
        )
        by_num_flip = {r["number"]: r for r in res_flip}
        self.assertFalse(by_num_flip[7479]["is_duplicate"])
        self.assertTrue(by_num_flip[7470]["is_duplicate"])
        self.assertEqual(by_num_flip[7470]["duplicate_of"], 7479)
        self.assertNotIn(("cancel_active_pr_workflow_runs", 7479, newer_healthy.head_ref_oid), rec_flip.calls)
        self.assertIn(("cancel_active_pr_workflow_runs", 7470, older_conflicting.head_ref_oid), rec_flip.calls)
        self.assertIn(("close_pull_request", "PR_7470"), rec_flip.calls)

        # Step 2b: If #7470 resolves to MERGEABLE, triage cancels #7479's runs and closes #7479.
        older_mergeable = make_pr(
            **{**older_unknown.__dict__, "mergeable": "MERGEABLE", "merge_state_status": "CLEAN"}
        )
        rec_resolved = RecordingClient(active_run_ids_by_pr={7470: [5001], 7479: [5002]})
        res_resolved = audit.audit_pull_requests(
            client=rec_resolved,
            pull_requests=[older_mergeable, newer_healthy],
            required_checks=audit.DEFAULT_REQUIRED_CHECKS,
            merge_method="MERGE",
            sensitive_policy={},
            close_automated_duplicates=True,
        )
        by_num_resolved = {r["number"]: r for r in res_resolved}
        self.assertTrue(by_num_resolved[7479]["should_close"])
        self.assertIn(("cancel_active_pr_workflow_runs", 7479, newer_healthy.head_ref_oid), rec_resolved.calls)
        self.assertIn(("close_pull_request", "PR_7479"), rec_resolved.calls)

    def test_cancel_active_pr_workflow_runs_skips_current_github_run_id(self) -> None:
        cancelled_urls: list[str] = []

        class FakeSelfRunClient(audit.GitHubClient):
            def _request_json(self, method: str, url: str, payload: dict[str, Any] | None = None) -> Any:
                if method == "GET":
                    return {
                        "workflow_runs": [
                            {
                                "id": 999001,
                                "event": "pull_request",
                                "status": "in_progress",
                                "head_sha": "deadbeef",
                                "pull_requests": [{"number": 7479, "head": {"sha": "deadbeef"}}],
                            },
                            {
                                "id": 999002,
                                "event": "pull_request",
                                "status": "queued",
                                "head_sha": "deadbeef",
                                "pull_requests": [{"number": 7479, "head": {"sha": "deadbeef"}}],
                            },
                        ]
                    }
                cancelled_urls.append(url)
                return {}

        gh = FakeSelfRunClient(repo="Kaleaon/Linkpoint-Android", token="tok")
        with mock.patch.dict("os.environ", {"GITHUB_RUN_ID": "999001"}, clear=False):
            cancelled = gh.cancel_active_pr_workflow_runs(7479, "deadbeef")
        self.assertEqual(cancelled, [999002])
        self.assertEqual(len(cancelled_urls), 1)
        self.assertIn("/actions/runs/999002/cancel", cancelled_urls[0])

    def test_duplicate_pr_workflow_guards_and_event_driven_triage_contract(self) -> None:
        repo_root = Path(__file__).resolve().parents[2]
        pr_audit_text = (repo_root / ".github" / "workflows" / "pr-audit.yml").read_text(encoding="utf-8")
        self.assertNotIn("pull_request_target", pr_audit_text)
        self.assertIn("pull_request:", pr_audit_text)
        self.assertIn("types: [opened, synchronize, reopened, ready_for_review]", pr_audit_text)
        self.assertIn("--close-automated-duplicates", pr_audit_text)

        # Verify pr-audit.yml run script handles both default_branch scripts that lack
        # --close-automated-duplicates (during PR bootstrap) and scripts that support it.
        wf_doc = json.loads(
            subprocess.run(
                [
                    "ruby",
                    "-ryaml",
                    "-rjson",
                    "-e",
                    (
                        'doc = YAML.safe_load(File.read(ARGV[0], encoding: "UTF-8"), '
                        "permitted_classes: [Symbol], aliases: true); "
                        "puts JSON.generate(doc)"
                    ),
                    str(repo_root / ".github" / "workflows" / "pr-audit.yml"),
                ],
                capture_output=True,
                text=True,
                check=True,
            ).stdout
        )
        run_script = str(wf_doc["jobs"]["audit-open-prs"]["steps"][-1]["run"])
        for supports_flag in (False, True):
            with tempfile.TemporaryDirectory() as tmpdir:
                tmp_path = Path(tmpdir)
                tools_ci = tmp_path / "tools" / "ci"
                tools_ci.mkdir(parents=True)
                script_body = (
                    "# --close-automated-duplicates supported\n" if supports_flag else "# legacy main script\n"
                )
                (tools_ci / "audit_open_prs.py").write_text(script_body, encoding="utf-8")
                log_file = tmp_path / "argv.json"
                stub_bin = tmp_path / "bin"
                stub_bin.mkdir()
                stub_py = stub_bin / "python3"
                stub_py.write_text(
                    f"#!{sys.executable}\n"
                    "import json, sys\n"
                    f"with open({str(log_file)!r}, 'w', encoding='utf-8') as fh:\n"
                    "    json.dump(sys.argv[1:], fh)\n",
                    encoding="utf-8",
                )
                stub_py.chmod(0o755)
                proc = subprocess.run(
                    ["bash", "-c", run_script],
                    cwd=str(tmp_path),
                    env={
                        "PATH": f"{stub_bin}:{audit.os.environ.get('PATH', '/usr/bin:/bin')}",
                        "GITHUB_REPOSITORY": "Kaleaon/Linkpoint-Android",
                        "GITHUB_EVENT_NAME": "pull_request",
                        "MAX_BRANCH_UPDATES": "10",
                        "BRANCH_UPDATE_COOLDOWN_HOURS": "2",
                        "UNKNOWN_MERGEABLE_RECHECK_MAX": "15",
                        "INPUT_PR_NUMBER": "7481",
                    },
                    capture_output=True,
                    text=True,
                    check=False,
                )
                self.assertEqual(proc.returncode, 0, proc.stderr)
                recorded_argv = json.loads(log_file.read_text(encoding="utf-8"))
                self.assertIn("--max-branch-updates", recorded_argv)
                self.assertEqual(
                    recorded_argv[recorded_argv.index("--max-branch-updates") + 1],
                    "0",
                )
                if supports_flag:
                    self.assertIn("--close-automated-duplicates", recorded_argv)
                else:
                    self.assertNotIn("--close-automated-duplicates", recorded_argv)

        reusable_verify_text = (repo_root / ".github" / "workflows" / "reusable-verify.yml").read_text(
            encoding="utf-8"
        )
        self.assertIn("Fail closed on duplicate-pr label", reusable_verify_text)
        self.assertIn(
            "github.event_name == 'pull_request' && contains(github.event.pull_request.labels.*.name, 'duplicate-pr')",
            reusable_verify_text,
        )
        self.assertIn("DUPLICATE_PR: ${{ needs.detect-changes.outputs.duplicate_pr }}", reusable_verify_text)

        codeql_text = (repo_root / ".github" / "workflows" / "codeql.yml").read_text(encoding="utf-8")
        self.assertEqual(
            codeql_text.count(
                "(github.event_name != 'pull_request' || (github.event.action != 'closed' && !github.event.pull_request.draft && !contains(github.event.pull_request.labels.*.name, 'duplicate-pr')))"
            ),
            2,
        )

    def test_fetch_workflow_runs_by_status_and_telemetry_capture_exact_total_count_when_truncated(
        self,
    ) -> None:
        client = audit.GitHubClient(repo="Kaleaon/Linkpoint-Android", token="test-token")
        requested_urls: list[str] = []

        def fake_request_json(method: str, url: str, payload: Any = None) -> dict[str, Any]:
            self.assertEqual(method, "GET")
            requested_urls.append(url)
            if "status=queued" in url:
                page = int(url.rsplit("page=", 1)[-1])
                start = (page - 1) * 100
                page_runs = [
                    {
                        "id": start + idx + 1,
                        "path": (
                            "dynamic/dependency-graph/auto-submission"
                            if idx < 70
                            else "dynamic/github-code-scanning/codeql"
                            if idx < 95
                            else ".github/workflows/ci.yml"
                        ),
                    }
                    for idx in range(100)
                ]
                return {"total_count": 834, "workflow_runs": page_runs}
            if "status=in_progress" in url:
                return {
                    "total_count": 7,
                    "workflow_runs": [
                        {"id": 900 + idx, "path": "dynamic/dependency-graph/auto-submission"}
                        for idx in range(7)
                    ],
                }
            raise AssertionError(f"Unexpected URL: {url}")

        client._request_json = fake_request_json  # type: ignore[method-assign]

        queued_runs, queued_total = client.fetch_workflow_runs_by_status("queued", max_pages=5)
        self.assertEqual(len(queued_runs), 500)
        self.assertEqual(queued_total, 834)
        self.assertEqual(len(requested_urls), 5)

        requested_urls.clear()
        telemetry = audit.collect_dynamic_queue_telemetry(client, warning_threshold=10)
        assert telemetry is not None
        self.assertEqual(telemetry.total_queued, 834)
        self.assertEqual(telemetry.sampled_queued, 500)
        self.assertEqual(telemetry.dynamic_queued, 475)
        self.assertTrue(telemetry.queued_truncated)
        self.assertEqual(telemetry.total_in_progress, 7)
        self.assertEqual(telemetry.sampled_in_progress, 7)
        self.assertEqual(telemetry.dynamic_in_progress, 7)
        self.assertFalse(telemetry.in_progress_truncated)
        self.assertTrue(telemetry.queue_saturated)

        summary_md = audit.format_step_summary([], dry_run=False, dynamic_queue_telemetry=telemetry)
        self.assertIn(
            "- **Queued runs**: **475** `dynamic/*` sampled (from **500** of **834** total; truncated)",
            summary_md,
        )
        self.assertIn(
            "- **In-progress runs**: **7** `dynamic/*` of **7** total",
            summary_md,
        )
        self.assertIn(
            "- **Queued `dynamic/*` breakdown (sampled from 500 of 834 queued runs)**:",
            summary_md,
        )
        self.assertIn("`dynamic/dependency-graph/auto-submission`: 350", summary_md)
        self.assertIn("`dynamic/github-code-scanning/codeql`: 125", summary_md)


if __name__ == "__main__":
    unittest.main()
