#!/usr/bin/env python3
"""Unit tests for tools/ci/apply_main_ruleset.sh (--verify-effective and --dry-run)."""

from __future__ import annotations

import copy
import json
import os
import stat
import subprocess
import tempfile
import unittest
from pathlib import Path

REPO_ROOT = Path(__file__).resolve().parents[2]
SCRIPT_PATH = REPO_ROOT / "tools/ci/apply_main_ruleset.sh"
RULESET_PATH = REPO_ROOT / ".github/rulesets/main-protection.json"


def _build_matching_effective_rules() -> list[dict]:
    ruleset = json.loads(RULESET_PATH.read_text(encoding="utf-8"))
    effective = []
    for rule in ruleset["rules"]:
        entry = copy.deepcopy(rule)
        entry["ruleset_source_type"] = "Repository"
        entry["ruleset_source"] = "Kaleaon/Linkpoint-Android"
        entry["ruleset_id"] = 42
        effective.append(entry)
    return effective


class ApplyMainRulesetTest(unittest.TestCase):
    def _run_verify_effective(
        self,
        api_payload: object,
        repo: str = "Kaleaon/Linkpoint-Android",
    ) -> tuple[subprocess.CompletedProcess[str], str]:
        tmpdir = Path(self.enterContext(tempfile.TemporaryDirectory()))
        payload_file = tmpdir / "payload.json"
        payload_file.write_text(json.dumps(api_payload), encoding="utf-8")
        args_log = tmpdir / "gh_args.txt"

        fake_gh = tmpdir / "gh"
        fake_gh.write_text(
            "#!/usr/bin/env bash\n"
            "set -euo pipefail\n"
            f"printf '%s\\n' \"$@\" > \"{args_log}\"\n"
            f"cat \"{payload_file}\"\n",
            encoding="utf-8",
        )
        fake_gh.chmod(fake_gh.stat().st_mode | stat.S_IXUSR)

        env = os.environ.copy()
        env["PATH"] = f"{tmpdir}:{env.get('PATH', '')}"
        env["GITHUB_TOKEN"] = "fake-read-only-token"

        result = subprocess.run(
            [str(SCRIPT_PATH), "--repo", repo, "--verify-effective"],
            cwd=REPO_ROOT,
            env=env,
            capture_output=True,
            text=True,
            check=False,
        )
        logged_args = args_log.read_text(encoding="utf-8") if args_log.exists() else ""
        return result, logged_args

    def test_dry_run_passes_offline(self) -> None:
        result = subprocess.run(
            [str(SCRIPT_PATH), "--dry-run"],
            cwd=REPO_ROOT,
            capture_output=True,
            text=True,
            check=False,
        )
        self.assertEqual(
            result.returncode,
            0,
            msg=f"Expected exit 0.\nstdout:\n{result.stdout}\nstderr:\n{result.stderr}",
        )
        self.assertIn("Dry-run OK", result.stdout)

    def test_verify_effective_passes_when_all_rules_match(self) -> None:
        payload = _build_matching_effective_rules()
        result, logged_args = self._run_verify_effective(payload)
        self.assertEqual(
            result.returncode,
            0,
            msg=f"Expected exit 0.\nstdout:\n{result.stdout}\nstderr:\n{result.stderr}",
        )
        self.assertIn("Verified effective branch rules on Kaleaon/Linkpoint-Android (main).", result.stdout)
        self.assertIn("/repos/Kaleaon/Linkpoint-Android/rules/branches/main", logged_args)
        self.assertIn("Accept: application/vnd.github+json", logged_args)
        self.assertIn("X-GitHub-Api-Version: 2022-11-28", logged_args)

    def test_verify_effective_passes_with_additional_org_checks(self) -> None:
        payload = _build_matching_effective_rules()
        payload.append(
            {
                "type": "required_status_checks",
                "parameters": {
                    "strict_required_status_checks_policy": False,
                    "required_status_checks": [
                        {"context": "org-compliance-check", "integration_id": 99999}
                    ],
                },
            }
        )
        result, _ = self._run_verify_effective(payload)
        self.assertEqual(
            result.returncode,
            0,
            msg=f"Expected exit 0.\nstdout:\n{result.stdout}\nstderr:\n{result.stderr}",
        )

    def test_verify_effective_fails_when_rules_empty(self) -> None:
        result, _ = self._run_verify_effective([])
        self.assertEqual(result.returncode, 1)
        for rule_type in ("deletion", "non_fast_forward", "pull_request", "required_status_checks"):
            self.assertIn(f"missing effective rule type {rule_type}", result.stderr)
        self.assertIn("tools/ci/apply_main_ruleset.sh", result.stderr)

    def test_verify_effective_fails_when_required_rule_type_missing(self) -> None:
        for missing_type in ("deletion", "non_fast_forward", "pull_request", "required_status_checks"):
            with self.subTest(missing_type=missing_type):
                payload = [r for r in _build_matching_effective_rules() if r["type"] != missing_type]
                result, _ = self._run_verify_effective(payload)
                self.assertEqual(result.returncode, 1)
                self.assertIn(f"missing effective rule type {missing_type}", result.stderr)
                self.assertIn("tools/ci/apply_main_ruleset.sh", result.stderr)

    def test_verify_effective_fails_when_strict_policy_disabled(self) -> None:
        payload = _build_matching_effective_rules()
        for rule in payload:
            if rule["type"] == "required_status_checks":
                rule["parameters"]["strict_required_status_checks_policy"] = False
        result, _ = self._run_verify_effective(payload)
        self.assertEqual(result.returncode, 1)
        self.assertIn("strict_required_status_checks_policy must be true", result.stderr)
        self.assertIn("tools/ci/apply_main_ruleset.sh", result.stderr)

    def test_verify_effective_fails_when_status_check_context_missing(self) -> None:
        payload = _build_matching_effective_rules()
        removed_context = None
        for rule in payload:
            if rule["type"] == "required_status_checks":
                removed = rule["parameters"]["required_status_checks"].pop()
                removed_context = removed["context"]
        self.assertIsNotNone(removed_context)
        result, _ = self._run_verify_effective(payload)
        self.assertEqual(result.returncode, 1)
        self.assertIn(removed_context, result.stderr)
        self.assertIn("tools/ci/apply_main_ruleset.sh", result.stderr)

    def test_verify_effective_fails_when_integration_id_mismatches(self) -> None:
        payload = _build_matching_effective_rules()
        mutated_context = None
        for rule in payload:
            if rule["type"] == "required_status_checks":
                first_check = rule["parameters"]["required_status_checks"][0]
                mutated_context = first_check["context"]
                first_check["integration_id"] = None
        self.assertIsNotNone(mutated_context)
        result, _ = self._run_verify_effective(payload)
        self.assertEqual(result.returncode, 1)
        self.assertIn(mutated_context, result.stderr)
        self.assertIn("integration_id", result.stderr)
        self.assertIn("15368", result.stderr)
        self.assertIn("tools/ci/apply_main_ruleset.sh", result.stderr)


if __name__ == "__main__":
    unittest.main()
