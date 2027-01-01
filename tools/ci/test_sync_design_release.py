#!/usr/bin/env python3
"""Unit tests for tools/ci/sync_design_release.py."""

import contextlib
import hashlib
import io
import json
import re
import sys
import tempfile
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import run_helper_tests  # noqa: E402
import sync_design_release  # noqa: E402

REPO_ROOT = Path(__file__).resolve().parents[2]
DRIFT_WORKFLOW_PATH = REPO_ROOT / ".github" / "workflows" / "design-drift-check.yml"
SYNC_WORKFLOW_PATH = REPO_ROOT / ".github" / "workflows" / "sync-design-tokens.yml"
AGENTS_MD_PATH = REPO_ROOT / "AGENTS.md"


def _extract_run_blocks(workflow_text: str) -> list[str]:
    blocks: list[str] = []
    lines = workflow_text.splitlines()
    idx = 0
    while idx < len(lines):
        line = lines[idx]
        match = re.match(r"^(\s*)run:\s*\|\s*$", line)
        if not match:
            idx += 1
            continue
        base_indent = len(match.group(1))
        block_lines: list[str] = []
        idx += 1
        while idx < len(lines):
            candidate = lines[idx]
            if candidate.strip() == "":
                block_lines.append("")
                idx += 1
                continue
            indent = len(candidate) - len(candidate.lstrip(" "))
            if indent <= base_indent:
                break
            block_lines.append(candidate)
            idx += 1
        blocks.append("\n".join(block_lines))
    return blocks


class SyncDesignReleaseTest(unittest.TestCase):
    def _write_mock_bundle(self, bundle_dir: Path, tag: str = "v1.0.0", commit: str = "a" * 40):
        bundles = {}
        for name in (
            "canonical-tokens.json",
            "icon-registry.v1.json",
            "skin-contracts.v1.json",
            "navigation-taxonomy.v1.json",
            "screen-catalog.json",
        ):
            payload = json.dumps({"schemaVersion": 1, "sourceCommit": commit, "name": name}) + "\n"
            path = bundle_dir / name
            path.write_text(payload, encoding="utf-8")
            bundles[name] = {
                "file": name,
                "schemaVersion": 1,
                "sha256": hashlib.sha256(payload.encode("utf-8")).hexdigest(),
                "bytes": len(payload.encode("utf-8")),
            }
        manifest = {
            "schemaVersion": 1,
            "releaseTag": tag,
            "sourceRepository": "Kaleaon/linkpoint-design",
            "sourceCommit": commit,
            "bundles": bundles,
        }
        (bundle_dir / "manifest.json").write_text(json.dumps(manifest, indent=2) + "\n", encoding="utf-8")
        return manifest

    def test_verify_and_apply_copies_all_bundles_and_manifest(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            bundle_dir = root / "bundle"
            repo_dir = root / "repo"
            bundle_dir.mkdir()
            repo_dir.mkdir()
            self._write_mock_bundle(bundle_dir, tag="v1.2.0", commit="b" * 40)

            manifest = sync_design_release.verify_and_apply(bundle_dir, repo_root=repo_dir)
            self.assertEqual(manifest["releaseTag"], "v1.2.0")
            self.assertTrue((repo_dir / "app/src/main/design-tokens/canonical-tokens.json").is_file())
            self.assertTrue((repo_dir / "app/src/main/design-tokens/icon-registry.v1.json").is_file())
            self.assertTrue((repo_dir / "app/src/main/design-tokens/skin-contracts.v1.json").is_file())
            self.assertTrue((repo_dir / "app/src/main/design-tokens/release-manifest.json").is_file())
            self.assertTrue(
                (repo_dir / "app/src/test/resources/navigation/navigation-taxonomy.v1.json").is_file()
            )
            self.assertTrue((repo_dir / "app/src/test/resources/screen-catalog.json").is_file())

    def test_verify_and_apply_rejects_checksum_mismatch(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            bundle_dir = root / "bundle"
            repo_dir = root / "repo"
            bundle_dir.mkdir()
            repo_dir.mkdir()
            self._write_mock_bundle(bundle_dir)
            (bundle_dir / "canonical-tokens.json").write_text('{"tampered": true}\n', encoding="utf-8")

            with self.assertRaises(ValueError):
                sync_design_release.verify_and_apply(bundle_dir, repo_root=repo_dir)

    def test_evaluate_drift_detects_stale_release_and_in_sync(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            manifest_path = root / "release-manifest.json"
            tokens_path = root / "canonical-tokens.json"
            manifest_path.write_text(
                json.dumps({"releaseTag": "v1.0.0", "sourceCommit": "a" * 40}),
                encoding="utf-8",
            )
            stale = sync_design_release.evaluate_drift(
                manifest_path, tokens_path, latest_tag="v1.1.0", latest_head="b" * 40
            )
            self.assertEqual(stale["status"], "stale_release")
            self.assertTrue(stale["release_drifted"])

            in_sync = sync_design_release.evaluate_drift(
                manifest_path, tokens_path, latest_tag="v1.0.0", latest_head="a" * 40
            )
            self.assertEqual(in_sync["status"], "in_sync")
            self.assertFalse(in_sync["release_drifted"])

    def test_echo_loop_guard_blocks_bots_and_trailers(self):
        self.assertTrue(sync_design_release.is_echo_loop_commit("github-actions[bot]", "msg")[0])
        self.assertTrue(
            sync_design_release.is_echo_loop_commit(
                "Human", "chore(design): sync\n\nDesign-Sync-Origin: linkpoint-design\n"
            )[0]
        )
        self.assertFalse(
            sync_design_release.is_echo_loop_commit("Mobile Engineer", "feat(theme): adjust contrast")[0]
        )

    def test_evaluate_drift_and_cli_reject_empty_inputs(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            manifest_path = root / "release-manifest.json"
            tokens_path = root / "canonical-tokens.json"
            manifest_path.write_text(
                json.dumps({"releaseTag": "v1.0.0", "sourceCommit": "a" * 40}),
                encoding="utf-8",
            )

            with self.assertRaises(ValueError):
                sync_design_release.evaluate_drift(
                    manifest_path, tokens_path, latest_tag="", latest_head=""
                )

            stdout = io.StringIO()
            stderr = io.StringIO()
            with contextlib.redirect_stdout(stdout), contextlib.redirect_stderr(stderr):
                rc = sync_design_release.main(
                    [
                        "check-drift",
                        "--manifest",
                        str(manifest_path),
                        "--canonical-tokens",
                        str(tokens_path),
                        "--latest-tag",
                        "",
                        "--latest-head",
                        "",
                    ]
                )
            self.assertNotEqual(rc, 0)
            self.assertNotIn("PASS: `in_sync`", stdout.getvalue())
            self.assertNotIn("PASS: in_sync", stdout.getvalue())
            self.assertIn("--latest-head", stderr.getvalue())

    def test_evaluate_drift_and_cli_reject_malformed_tag_and_head_payloads(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            manifest_path = root / "release-manifest.json"
            tokens_path = root / "canonical-tokens.json"
            manifest_path.write_text(
                json.dumps({"releaseTag": "v1.0.0", "sourceCommit": "a" * 40}),
                encoding="utf-8",
            )

            for bad_tag in (
                '{"status":"404"}',
                '{"message":"Not Found"}',
                "[not-a-tag]",
                "-leading-dash",
                "v1.0.0\nextra",
                "v1.0..v2.0",
                "tag with spaces",
            ):
                with self.subTest(bad_tag=bad_tag):
                    with self.assertRaises(ValueError):
                        sync_design_release.evaluate_drift(
                            manifest_path, tokens_path, latest_tag=bad_tag, latest_head="a" * 40
                        )
                    stdout = io.StringIO()
                    stderr = io.StringIO()
                    with contextlib.redirect_stdout(stdout), contextlib.redirect_stderr(stderr):
                        rc = sync_design_release.main(
                            [
                                "check-drift",
                                "--manifest",
                                str(manifest_path),
                                "--canonical-tokens",
                                str(tokens_path),
                                f"--latest-tag={bad_tag}",
                                "--latest-head",
                                "a" * 40,
                            ]
                        )
                    self.assertNotEqual(rc, 0)
                    self.assertIn("--latest-tag", stderr.getvalue())

            for bad_head in ("", "   ", '{"message":"API rate limit exceeded"}', "not-a-sha", "abc123"):
                with self.subTest(bad_head=bad_head):
                    with self.assertRaises(ValueError):
                        sync_design_release.evaluate_drift(
                            manifest_path, tokens_path, latest_tag="", latest_head=bad_head
                        )

    def test_check_drift_fail_on_drift_exits_nonzero_for_all_drift_states(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            manifest_path = root / "release-manifest.json"
            tokens_path = root / "canonical-tokens.json"

            # 1. behind_main_head (no published release tag yet, newer main HEAD)
            tokens_path.write_text(json.dumps({"sourceCommit": "a" * 40}), encoding="utf-8")
            stdout = io.StringIO()
            with contextlib.redirect_stdout(stdout):
                rc = sync_design_release.main(
                    [
                        "check-drift",
                        "--manifest",
                        str(manifest_path),
                        "--canonical-tokens",
                        str(tokens_path),
                        "--latest-tag",
                        "",
                        "--latest-head",
                        "b" * 40,
                        "--fail-on-drift",
                    ]
                )
            self.assertEqual(rc, 1)
            self.assertIn("`behind_main_head`", stdout.getvalue())

            # 2. in_sync with empty latest_tag and matching sourceCommit
            stdout = io.StringIO()
            with contextlib.redirect_stdout(stdout):
                rc = sync_design_release.main(
                    [
                        "check-drift",
                        "--manifest",
                        str(manifest_path),
                        "--canonical-tokens",
                        str(tokens_path),
                        "--latest-tag",
                        "",
                        "--latest-head",
                        "a" * 40,
                        "--fail-on-drift",
                    ]
                )
            self.assertEqual(rc, 0)
            self.assertIn("`in_sync`", stdout.getvalue())

            # 3. unpinned (no release-manifest.json, published latest_tag exists)
            stdout = io.StringIO()
            with contextlib.redirect_stdout(stdout):
                rc = sync_design_release.main(
                    [
                        "check-drift",
                        "--manifest",
                        str(manifest_path),
                        "--canonical-tokens",
                        str(tokens_path),
                        "--latest-tag",
                        "v1.0.0",
                        "--latest-head",
                        "a" * 40,
                        "--fail-on-drift",
                    ]
                )
            self.assertEqual(rc, 1)
            self.assertIn("`unpinned`", stdout.getvalue())

            # 4. stale_release (manifest tag behind latest_tag)
            manifest_path.write_text(
                json.dumps({"releaseTag": "v1.0.0", "sourceCommit": "a" * 40}),
                encoding="utf-8",
            )
            stdout = io.StringIO()
            with contextlib.redirect_stdout(stdout):
                rc = sync_design_release.main(
                    [
                        "check-drift",
                        "--manifest",
                        str(manifest_path),
                        "--canonical-tokens",
                        str(tokens_path),
                        "--latest-tag",
                        "v1.1.0",
                        "--latest-head",
                        "b" * 40,
                        "--fail-on-drift",
                    ]
                )
            self.assertEqual(rc, 1)
            self.assertIn("`stale_release`", stdout.getvalue())

            # 5. behind_main_head even when pinned releaseTag matches latest_tag
            stdout = io.StringIO()
            with contextlib.redirect_stdout(stdout):
                rc = sync_design_release.main(
                    [
                        "check-drift",
                        "--manifest",
                        str(manifest_path),
                        "--canonical-tokens",
                        str(tokens_path),
                        "--latest-tag",
                        "v1.0.0",
                        "--latest-head",
                        "b" * 40,
                        "--fail-on-drift",
                    ]
                )
            self.assertEqual(rc, 1)
            self.assertIn("`behind_main_head`", stdout.getvalue())

    def test_design_workflows_fail_closed_and_obey_security_guardrails(self):
        drift_wf = DRIFT_WORKFLOW_PATH.read_text(encoding="utf-8")
        sync_wf = SYNC_WORKFLOW_PATH.read_text(encoding="utf-8")

        for wf_name, wf_text in (
            ("design-drift-check.yml", drift_wf),
            ("sync-design-tokens.yml", sync_wf),
        ):
            with self.subTest(workflow=wf_name):
                self.assertIn("permissions:\n  contents: read\n", wf_text)
                self.assertNotIn("2>/dev/null || true", wf_text)
                self.assertNotIn("http.https://github.com/.extraheader", wf_text)
                self.assertIn("repos/Kaleaon/linkpoint-design/releases/latest", wf_text)
                self.assertIn('RELEASE_STATUS}" = "404"', wf_text)
                self.assertIn("::notice::", wf_text)
                for block in _extract_run_blocks(wf_text):
                    self.assertNotIn("${{", block)

        # Design drift check fails closed on commits/main and passes --fail-on-drift.
        self.assertIn("repos/Kaleaon/linkpoint-design/commits/main", drift_wf)
        self.assertIn("--fail-on-drift", drift_wf)

        # Sync design tokens formats with Spotless, mints verified PR token, uses GIT_ASKPASS,
        # and keeps echo-loop prevention trailers intact.
        self.assertNotIn("-Plinkpoint.enableSpotless=false", sync_wf)
        self.assertIn(":viewer-theme:spotlessApply", sync_wf)
        self.assertIn(":wear:spotlessApply", sync_wf)
        self.assertIn(":viewer-theme:spotlessCheck", sync_wf)
        self.assertIn(":wear:spotlessCheck", sync_wf)
        self.assertLess(sync_wf.index("spotlessApply"), sync_wf.index("spotlessCheck"))

        self.assertIn("environment: pr-automation", sync_wf)
        self.assertIn("uses: ./.github/actions/mint-pr-automation-token", sync_wf)
        self.assertNotIn("DESIGN_SYNC_PR_TOKEN || github.token", sync_wf)
        self.assertIn("chmod 700", sync_wf)
        self.assertIn("GIT_ASKPASS=", sync_wf)
        self.assertIn("GIT_TERMINAL_PROMPT=0", sync_wf)
        self.assertIn("http.followRedirects", sync_wf)

        for trailer in sync_design_release.SYNC_TRAILERS:
            self.assertIn(trailer, sync_wf)

    def test_suite_is_discovered_by_run_helper_tests_and_documented_in_agents_md(self):
        discovered = run_helper_tests.discover_test_modules(
            REPO_ROOT, run_helper_tests.DEFAULT_SUITES
        )
        rel_paths = {mod.rel_path for mod in discovered}
        self.assertIn("tools/ci/test_sync_design_release.py", rel_paths)
        self.assertIn("tools/ci/test_sync_design_release.py", AGENTS_MD_PATH.read_text(encoding="utf-8"))


if __name__ == "__main__":
    unittest.main()
