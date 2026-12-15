#!/usr/bin/env python3
"""Unit tests for tools/ci/audit_open_prs.py."""

from __future__ import annotations

import io
import json
import subprocess
import sys
import tempfile
import unittest
from contextlib import redirect_stderr
from pathlib import Path
from typing import Any

sys.path.insert(0, str(Path(__file__).resolve().parent))
import audit_open_prs as audit  # noqa: E402
import detect_ci_changes as detector  # noqa: E402
import sensitive_paths as sp  # noqa: E402

REPO_ROOT = Path(__file__).resolve().parents[2]
RULESET_PATH = REPO_ROOT / ".github/rulesets/main-protection.json"
SENSITIVE_PATHS_FILE = REPO_ROOT / ".github/sensitive-paths.json"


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
    defaults: dict[str, Any] = {
        "node_id": "PR_kwDO_test_1",
        "number": 101,
        "title": "Improve HUD layout spacing",
        "url": "https://github.com/Kaleaon/Linkpoint-Android/pull/101",
        "is_draft": False,
        "is_cross_repository": False,
        "mergeable": "MERGEABLE",
        "merge_state_status": "CLEAN",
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

    def __init__(self) -> None:
        self.calls: list[tuple[str, Any]] = []

    def add_labels(self, pr_number: int, labels: tuple[str, ...]) -> None:
        self.calls.append(("add_labels", pr_number, list(labels)))

    def remove_label(self, pr_number: int, label: str) -> None:
        self.calls.append(("remove_label", pr_number, label))

    def create_comment(self, pr_number: int, body: str) -> None:
        self.calls.append(("create_comment", pr_number, body))

    def update_comment(self, comment_id: int, body: str) -> None:
        self.calls.append(("update_comment", comment_id, body))

    def enable_auto_merge(self, pull_request_id: str, merge_method: str) -> None:
        self.calls.append(("enable_auto_merge", pull_request_id, merge_method))


class RulesetConfigTest(unittest.TestCase):
    def test_loads_required_checks_and_merge_method_from_repo_ruleset(self) -> None:
        checks, merge_method = audit.load_ruleset_config(RULESET_PATH)
        self.assertEqual(set(checks), set(audit.DEFAULT_REQUIRED_CHECKS))
        self.assertEqual(len(checks), 3)
        self.assertIn(merge_method, ("MERGE", "SQUASH"))


class ProtectedPathExclusionTest(unittest.TestCase):
    def test_no_hardcoded_protected_path_tuples_exist(self) -> None:
        self.assertFalse(hasattr(audit, "PROTECTED_PATH_PREFIXES"))
        self.assertFalse(hasattr(audit, "PROTECTED_PATH_GLOBS"))

    def test_all_required_protected_paths_are_excluded(self) -> None:
        protected_samples = (
            # core_protocol
            "core/src/main/kotlin/app/linkpoint/core/net/Circuit.kt",
            "core/src/main/kotlin/app/linkpoint/core/login/LoginClient.kt",
            "core/src/main/kotlin/app/linkpoint/core/sim/RegionSession.kt",
            "core/src/main/kotlin/app/linkpoint/core/voice/VoiceController.kt",
            "core/src/main/kotlin/app/linkpoint/core/inventory/InventoryStore.kt",
            "core/src/main/kotlin/app/linkpoint/core/appearance/AppearanceBaker.kt",
            "./core/src/main/kotlin/app/linkpoint/core/ViewerSession.kt",
            # filament_rendering (including previously uncovered world/ and cpp/)
            "app/src/main/kotlin/app/linkpoint/viewer/world/WorldRenderer.kt",
            "materials/pbr_standard.mat",
            "app/src/main/assets/materials/pbr_standard.filamat",
            "app/src/main/cpp/linkpoint_texcomp.cpp",
            # security (including all previously uncovered security patterns + keyring)
            "app/src/main/kotlin/app/linkpoint/viewer/security/CredentialStore.kt",
            ".github/workflows/ci.yml",
            ".github/rulesets/main-protection.json",
            "tools/ci/audit_open_prs.py",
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
            "core/src/main/kotlin/app/linkpoint/core/mcp/McpLocalServer.kt",
            "app/src/main/kotlin/app/linkpoint/viewer/McpBridgeService.kt",
        )
        for path in protected_samples:
            with self.subTest(path=path):
                self.assertTrue(audit.is_protected_path(path))

    def test_safe_paths_are_not_excluded(self) -> None:
        safe_samples = (
            "app/src/main/kotlin/app/linkpoint/viewer/ui/ChatScreen.kt",
            "app/src/test/kotlin/app/linkpoint/viewer/ui/ChatScreenTest.kt",
            "app/src/main/res/values/strings.xml",
            "docs/AUTO-PUBLISH.md",
            "README.md",
            "gradle/libs.versions.toml",
        )
        for path in safe_samples:
            with self.subTest(path=path):
                self.assertFalse(audit.is_protected_path(path))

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
        for rel_path in tracked_files:
            auditor_protected = audit.is_protected_path(rel_path, policy=policy)
            detector_sensitive = bool(detector.classify_sensitive_paths([rel_path], policy=policy)["sensitive"])
            if auditor_protected != detector_sensitive:
                mismatches.append(f"{rel_path}: audit={auditor_protected} detect={detector_sensitive}")
            if rel_path.startswith(("app/src/main/kotlin/app/linkpoint/viewer/world/", "app/src/main/cpp/")):
                world_and_cpp_count += 1
                self.assertTrue(auditor_protected, f"Expected Filament file to be protected: {rel_path}")

        self.assertEqual(mismatches, [])
        self.assertGreater(world_and_cpp_count, 0)


class ClassificationTest(unittest.TestCase):
    def test_clean_pr_is_queue_eligible_even_when_behind_main_without_conflicts(self) -> None:
        pr = make_pr(mergeable="MERGEABLE", merge_state_status="BEHIND", behind_by=5)
        decision = audit.classify_pr(pr, audit.DEFAULT_REQUIRED_CHECKS)

        self.assertEqual(decision.classification, "queue-eligible")
        self.assertTrue(decision.should_enable_auto_merge)
        self.assertEqual(decision.desired_labels, frozenset())
        self.assertEqual(decision.failing_checks, ())
        self.assertEqual(decision.pending_checks, ())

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

    def test_pending_or_missing_required_check_blocks_auto_merge(self) -> None:
        checks = list(make_passing_checks())
        checks[0] = {
            "__typename": "CheckRun",
            "name": "verify / Sensitive Path Gate",
            "status": "IN_PROGRESS",
            "conclusion": None,
            "startedAt": "2026-12-14T10:30:00Z",
            "completedAt": None,
        }
        # Also omit OpenSim Live Gate to test missing check detection
        checks = [c for c in checks if c["name"] != "OpenSim Live Gate"]
        pr = make_pr(check_contexts=tuple(checks))
        decision = audit.classify_pr(pr, audit.DEFAULT_REQUIRED_CHECKS)

        self.assertEqual(decision.classification, "waiting")
        self.assertFalse(decision.should_enable_auto_merge)
        self.assertEqual(
            set(decision.pending_checks),
            {"verify / Sensitive Path Gate", "OpenSim Live Gate"},
        )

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

    def test_excluded_protocol_filament_security_paths_never_auto_merge(self) -> None:
        for rel_path in (
            "core/src/main/kotlin/app/linkpoint/core/net/Protocol.kt",
            "app/src/main/kotlin/app/linkpoint/viewer/world/WorldRenderer.kt",
            "app/src/main/cpp/linkpoint_texcomp.cpp",
            "materials/water.mat",
            "app/src/main/assets/materials/water.filamat",
            "app/src/main/kotlin/app/linkpoint/viewer/security/TokenVault.kt",
            ".github/workflows/pr-audit.yml",
            ".github/rulesets/main-protection.json",
            "tools/ci/check_repo_guardrails.sh",
            "gradle/verification-metadata.xml",
            "gradle/verification-keyring.keys",
            ".github/CODEOWNERS",
            ".github/sensitive-paths.json",
            "app/src/main/AndroidManifest.xml",
            "app/src/main/res/xml/network_security_config.xml",
            "app/src/debug/res/xml/network_security_config.xml",
            "app/src/main/res/xml/data_extraction_rules.xml",
            "app/src/main/res/xml/file_paths.xml",
            "app/src/main/kotlin/app/linkpoint/viewer/data/SecretStore.kt",
            "app/src/main/kotlin/app/linkpoint/viewer/diagnostics/AutoBugReporter.kt",
            "app/src/main/kotlin/app/linkpoint/viewer/update/UpdateSigner.kt",
            "app/src/main/kotlin/app/linkpoint/viewer/update/UpdateChecker.kt",
            "app/src/main/kotlin/app/linkpoint/viewer/update/UpdateInstaller.kt",
            "app/src/main/kotlin/app/linkpoint/viewer/net/ParcelMediaHttpGuard.kt",
            "app/src/main/kotlin/app/linkpoint/viewer/McpBridgeService.kt",
        ):
            with self.subTest(rel_path=rel_path):
                pr = make_pr(changed_files=(rel_path,))
                decision = audit.classify_pr(pr, audit.DEFAULT_REQUIRED_CHECKS)
                self.assertEqual(decision.classification, "excluded")
                self.assertFalse(decision.should_enable_auto_merge)
                self.assertIn(audit.LABEL_AUTO_MERGE_EXCLUDED, decision.desired_labels)
                self.assertEqual(decision.protected_paths, (rel_path,))

    def test_conflicting_pr_touching_protected_path_gets_both_labels(self) -> None:
        pr = make_pr(
            mergeable="CONFLICTING",
            merge_state_status="DIRTY",
            behind_by=40,
            changed_files=("core/src/main/kotlin/app/linkpoint/core/login/Login.kt",),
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
                        any("Sensitive-path policy unavailable" in r for r in decision.exclusion_reasons)
                    )

                    client = RecordingClient()
                    results = audit.audit_pull_requests(
                        client=client,
                        pull_requests=[pr],
                        required_checks=audit.DEFAULT_REQUIRED_CHECKS,
                        merge_method="MERGE",
                        dry_run=False,
                        policy_path=bad_path,
                    )
                    self.assertEqual(results[0]["classification"], "excluded")
                    self.assertFalse(results[0]["auto_merge_action"])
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


class IdempotentActionsTest(unittest.TestCase):
    def test_clean_pr_enables_auto_merge_and_clears_stale_managed_labels_only(self) -> None:
        client = RecordingClient()
        pr = make_pr(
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
        self.assertEqual(
            client.calls,
            [
                ("remove_label", 101, audit.LABEL_MERGE_CONFLICT),
                ("remove_label", 101, audit.LABEL_STALE_BRANCH),
                ("enable_auto_merge", "PR_kwDO_test_1", "MERGE"),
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
            comments=(audit.ExistingComment(database_id=555, body=created_body),),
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

        # Third pass after conflict resolved -> updates existing comment #555 in place, removes label, enables auto-merge
        pr_resolved = make_pr(
            mergeable="MERGEABLE",
            merge_state_status="CLEAN",
            labels=(audit.LABEL_MERGE_CONFLICT,),
            comments=(audit.ExistingComment(database_id=555, body=created_body),),
        )
        client3 = RecordingClient()
        audit.audit_pull_requests(
            client=client3,
            pull_requests=[pr_resolved],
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


if __name__ == "__main__":
    unittest.main()
