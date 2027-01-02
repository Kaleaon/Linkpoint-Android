#!/usr/bin/env python3
"""Unit tests for tools/ci/sync_design_release.py."""

import contextlib
import hashlib
import io
import json
import os
import re
import stat
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import run_helper_tests  # noqa: E402
import sync_design_release  # noqa: E402

REPO_ROOT = Path(__file__).resolve().parents[2]
DISPATCH_WORKFLOW_PATH = REPO_ROOT / ".github" / "workflows" / "dispatch-design-upstream.yml"
DRIFT_WORKFLOW_PATH = REPO_ROOT / ".github" / "workflows" / "design-drift-check.yml"
SYNC_WORKFLOW_PATH = REPO_ROOT / ".github" / "workflows" / "sync-design-tokens.yml"
AGENTS_MD_PATH = REPO_ROOT / "AGENTS.md"
EXPECTED_SKIN_CONTROL_PATHS = (
    "viewer-ui-components/src/main/kotlin/app/linkpoint/viewer/ui/components/SkinCheckboxControl.kt",
    "viewer-ui-components/src/main/kotlin/app/linkpoint/viewer/ui/components/SkinNativeControlPalettes.kt",
    "viewer-ui-components/src/main/kotlin/app/linkpoint/viewer/ui/components/SkinProgressControl.kt",
    "viewer-ui-components/src/main/kotlin/app/linkpoint/viewer/ui/components/SkinRadioControl.kt",
    "viewer-ui-components/src/main/kotlin/app/linkpoint/viewer/ui/components/SkinSliderControl.kt",
    "viewer-ui-components/src/main/kotlin/app/linkpoint/viewer/ui/components/SkinSwitchControl.kt",
)


def _load_workflow_yaml(path: Path) -> dict:
    proc = subprocess.run(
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
    parsed = json.loads(proc.stdout)
    assert isinstance(parsed, dict)
    return parsed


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


_GRADLEW_CMD_RE = re.compile(r"(?:^|[\s'\"(&|;])\./gradlew(?=$|[\s'\"])")
_SPOTLESS_TASK_RE = re.compile(r"(?:^|[\s'\"(=:])spotless(?:Check|Apply)(?=$|[\s'\")])")


def _extract_gradlew_invocations(workflow_text: str) -> list[str]:
    invocations: list[str] = []
    for block in _extract_run_blocks(workflow_text):
        unfolded = re.sub(r"\\\r?\n", " ", block)
        for raw_line in unfolded.splitlines():
            stripped = raw_line.strip()
            if not stripped or stripped.startswith("#"):
                continue
            if _GRADLEW_CMD_RE.search(stripped):
                invocations.append(" ".join(stripped.split()))
    return invocations


class SyncDesignReleaseTest(unittest.TestCase):
    def _write_mock_bundle(
        self,
        bundle_dir: Path,
        tag: str = "v1.0.0",
        commit: str = "a" * 40,
        overrides: dict[str, dict] | None = None,
    ):
        bundles = {}
        overrides = overrides or {}
        for name in (
            "canonical-tokens.json",
            "icon-registry.v1.json",
            "skin-contracts.v1.json",
            "skin-contracts.v2.json",
            "navigation-taxonomy.v1.json",
            "declutter-contracts.v1.json",
            "screen-catalog.json",
            "android-overlay-allowlist.json",
        ):
            doc = overrides.get(name, {"schemaVersion": 1, "sourceCommit": commit, "name": name})
            payload = json.dumps(doc) + "\n"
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
            self.assertTrue((repo_dir / "app/src/main/design-tokens/skin-contracts.v2.json").is_file())
            self.assertTrue((repo_dir / "app/src/main/design-tokens/release-manifest.json").is_file())
            self.assertTrue(
                (repo_dir / "app/src/test/resources/navigation/navigation-taxonomy.v1.json").is_file()
            )
            self.assertTrue(
                (repo_dir / "app/src/test/resources/navigation/declutter-contracts.v1.json").is_file()
            )
            self.assertTrue((repo_dir / "app/src/test/resources/screen-catalog.json").is_file())
            self.assertTrue(
                (repo_dir / "app/src/test/resources/android-overlay-allowlist.json").is_file()
            )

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

    def test_verify_and_apply_rejects_overlay_allowlist_checksum_mismatch(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            bundle_dir = root / "bundle"
            repo_dir = root / "repo"
            bundle_dir.mkdir()
            repo_dir.mkdir()
            self._write_mock_bundle(bundle_dir)
            (bundle_dir / "android-overlay-allowlist.json").write_text(
                '{"tampered": true}\n', encoding="utf-8"
            )

            with self.assertRaises(ValueError) as ctx:
                sync_design_release.verify_and_apply(bundle_dir, repo_root=repo_dir)
            self.assertIn("android-overlay-allowlist.json", str(ctx.exception))

    def test_verify_and_apply_rejects_dropped_declutter_top_level_keys_unless_overridden(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            bundle_dir = root / "bundle"
            repo_dir = root / "repo"
            bundle_dir.mkdir()
            repo_dir.mkdir()

            existing_declutter = {
                "schemaVersion": 1,
                "sourceCommit": "a" * 40,
                "parcelAudioBar": {"defaultVisibleWhenIdle": False},
                "profileQuickActions": {"maxPrimaryResidentActions": 2},
                "merchantReplyTemplates": {"maxInlineRowActionButtons": 1},
            }
            declutter_dest = (
                repo_dir / "app/src/test/resources/navigation/declutter-contracts.v1.json"
            )
            declutter_dest.parent.mkdir(parents=True, exist_ok=True)
            declutter_dest.write_text(json.dumps(existing_declutter) + "\n", encoding="utf-8")

            tokens_dest = repo_dir / "app/src/main/design-tokens/canonical-tokens.json"
            tokens_dest.parent.mkdir(parents=True, exist_ok=True)
            tokens_dest.write_text('{"marker": "original"}\n', encoding="utf-8")

            incoming_dropping_keys = {
                "schemaVersion": 1,
                "sourceCommit": "b" * 40,
                "parcelAudioBar": {"defaultVisibleWhenIdle": False},
            }
            self._write_mock_bundle(
                bundle_dir,
                tag="v1.3.0",
                commit="b" * 40,
                overrides={"declutter-contracts.v1.json": incoming_dropping_keys},
            )

            with self.assertRaises(ValueError) as ctx:
                sync_design_release.verify_and_apply(bundle_dir, repo_root=repo_dir)
            err_msg = str(ctx.exception)
            self.assertIn("merchantReplyTemplates", err_msg)
            self.assertIn("profileQuickActions", err_msg)
            self.assertIn("--allow-dropped-declutter-keys", err_msg)
            # Fail-fast guard must not partially overwrite earlier bundles.
            self.assertEqual(json.loads(tokens_dest.read_text(encoding="utf-8")), {"marker": "original"})
            self.assertEqual(json.loads(declutter_dest.read_text(encoding="utf-8")), existing_declutter)

            # CLI apply without override must exit non-zero and report dropped keys on stderr.
            stdout = io.StringIO()
            stderr = io.StringIO()
            with contextlib.redirect_stdout(stdout), contextlib.redirect_stderr(stderr):
                rc = sync_design_release.main(
                    ["apply", "--bundle-dir", str(bundle_dir), "--repo-root", str(repo_dir)]
                )
            self.assertNotEqual(rc, 0)
            self.assertIn("merchantReplyTemplates", stderr.getvalue())
            self.assertIn("profileQuickActions", stderr.getvalue())

            # Explicit override allows the drop and completes apply.
            stdout = io.StringIO()
            stderr = io.StringIO()
            with contextlib.redirect_stdout(stdout), contextlib.redirect_stderr(stderr):
                rc = sync_design_release.main(
                    [
                        "apply",
                        "--bundle-dir",
                        str(bundle_dir),
                        "--repo-root",
                        str(repo_dir),
                        "--allow-dropped-declutter-keys",
                    ]
                )
            self.assertEqual(rc, 0, stderr.getvalue())
            self.assertEqual(
                json.loads(declutter_dest.read_text(encoding="utf-8")),
                incoming_dropping_keys,
            )

    def test_verify_and_apply_allows_additive_declutter_contract_updates(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            bundle_dir = root / "bundle"
            repo_dir = root / "repo"
            bundle_dir.mkdir()
            repo_dir.mkdir()

            existing_declutter = {
                "schemaVersion": 1,
                "sourceCommit": "a" * 40,
                "parcelAudioBar": {"defaultVisibleWhenIdle": False},
            }
            declutter_dest = (
                repo_dir / "app/src/test/resources/navigation/declutter-contracts.v1.json"
            )
            declutter_dest.parent.mkdir(parents=True, exist_ok=True)
            declutter_dest.write_text(json.dumps(existing_declutter) + "\n", encoding="utf-8")

            incoming_additive = {
                **existing_declutter,
                "sourceCommit": "c" * 40,
                "profileQuickActions": {"maxPrimaryResidentActions": 2},
            }
            self._write_mock_bundle(
                bundle_dir,
                tag="v1.4.0",
                commit="c" * 40,
                overrides={"declutter-contracts.v1.json": incoming_additive},
            )

            manifest = sync_design_release.verify_and_apply(bundle_dir, repo_root=repo_dir)
            self.assertEqual(manifest["releaseTag"], "v1.4.0")
            self.assertEqual(
                json.loads(declutter_dest.read_text(encoding="utf-8")),
                incoming_additive,
            )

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

    def test_check_drift_fail_on_drift_gates_on_published_releases(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            manifest_path = root / "release-manifest.json"
            tokens_path = root / "canonical-tokens.json"

            # 1. no_release_published (no published release tag yet, newer main HEAD) -> exit 0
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
            self.assertEqual(rc, 0)
            out = stdout.getvalue()
            self.assertIn("INFO: `no_release_published`", out)
            self.assertIn("No `linkpoint-design` release is published yet", out)
            self.assertNotIn("Sync Design Tokens", out)

            # 2. no_release_published with empty latest_tag even when sourceCommit matches -> exit 0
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
            out = stdout.getvalue()
            self.assertIn("INFO: `no_release_published`", out)
            self.assertNotIn("Sync Design Tokens", out)

            # 3. unpinned (no release-manifest.json, published latest_tag exists) -> exit 1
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
            out = stdout.getvalue()
            self.assertIn("DRIFT: `unpinned`", out)
            self.assertIn("`v1.0.0`", out)
            self.assertIn("Sync Design Tokens", out)

            # 4. in_sync (manifest tag and commit match latest published release and HEAD) -> exit 0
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
                        "v1.0.0",
                        "--latest-head",
                        "a" * 40,
                        "--fail-on-drift",
                    ]
                )
            self.assertEqual(rc, 0)
            out = stdout.getvalue()
            self.assertIn("PASS: `in_sync`", out)
            self.assertNotIn("Sync Design Tokens", out)

            # 5. stale_release (manifest tag behind latest_tag) -> exit 1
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
            out = stdout.getvalue()
            self.assertIn("DRIFT: `stale_release`", out)
            self.assertIn("`v1.1.0`", out)
            self.assertIn("Sync Design Tokens", out)

            # 6. behind_main_head (pinned releaseTag matches latest_tag, newer unreleased main HEAD) -> exit 0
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
            self.assertEqual(rc, 0)
            out = stdout.getvalue()
            self.assertIn("INFO: `behind_main_head`", out)
            self.assertIn("informational", out.lower())
            self.assertNotIn("Sync Design Tokens", out)

    def test_design_drift_workflow_exits_zero_when_no_release_is_published(self):
        workflow = _load_workflow_yaml(DRIFT_WORKFLOW_PATH)
        steps = workflow["jobs"]["check-drift"]["steps"]
        check_step = next(
            step
            for step in steps
            if isinstance(step, dict) and "sync_design_release.py check-drift" in str(step.get("run", ""))
        )

        with tempfile.TemporaryDirectory() as tmp:
            tmp_path = Path(tmp)
            summary_path = tmp_path / "step-summary.md"
            stub_gh = tmp_path / "gh"
            stub_gh.write_text(
                "#!/usr/bin/env python3\n"
                "import sys\n"
                "args = sys.argv[1:]\n"
                "if 'repos/Kaleaon/linkpoint-design/releases/latest' in args:\n"
                "    sys.stdout.write('HTTP/2 404\\r\\ncontent-type: application/json\\r\\n\\r\\n{\"message\":\"Not Found\"}\\n')\n"
                "    sys.exit(1)\n"
                "if 'repos/Kaleaon/linkpoint-design/commits/main' in args:\n"
                "    sys.stdout.write('b' * 40 + '\\n')\n"
                "    sys.exit(0)\n"
                "sys.stderr.write(f'Unexpected gh invocation: {args}\\n')\n"
                "sys.exit(2)\n",
                encoding="utf-8",
            )
            stub_gh.chmod(stub_gh.stat().st_mode | stat.S_IXUSR)

            env = os.environ.copy()
            env["PATH"] = f"{tmp_path}:{env.get('PATH', '')}"
            env["GH_TOKEN"] = "test-token"
            env["RUNNER_TEMP"] = str(tmp_path)
            env["GITHUB_STEP_SUMMARY"] = str(summary_path)

            proc = subprocess.run(
                ["bash", "-c", check_step["run"]],
                cwd=REPO_ROOT,
                env=env,
                capture_output=True,
                text=True,
                check=False,
            )
            self.assertEqual(
                proc.returncode,
                0,
                f"Expected exit 0 when no release is published, got {proc.returncode}:\n"
                f"STDOUT:\n{proc.stdout}\nSTDERR:\n{proc.stderr}",
            )
            self.assertIn("::notice::No published release found", proc.stdout)
            self.assertTrue(summary_path.is_file(), "GITHUB_STEP_SUMMARY must be written")
            summary_text = summary_path.read_text(encoding="utf-8")
            self.assertIn("INFO: `no_release_published`", summary_text)
            self.assertIn("No `linkpoint-design` release is published yet", summary_text)
            self.assertNotIn("Sync Design Tokens", summary_text)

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

        # Design drift check fails closed on commits/main, passes --fail-on-drift
        # on non-pull_request events (schedule/workflow_dispatch) while keeping PR drift
        # informational, watches generated Kotlin token files, and runs :app:verifyDesignTokensParity.
        self.assertIn("repos/Kaleaon/linkpoint-design/commits/main", drift_wf)
        self.assertIn("EVENT_NAME: ${{ github.event_name }}", drift_wf)
        self.assertIn('if [ "${EVENT_NAME:-}" != "pull_request" ]; then', drift_wf)
        self.assertIn("--fail-on-drift", drift_wf)
        self.assertIn("viewer-theme/src/main/kotlin/app/linkpoint/viewer/theme/**", drift_wf)
        self.assertIn("wear/src/main/kotlin/app/linkpoint/wear/ui/GeneratedWearDesignTokens.kt", drift_wf)
        self.assertIn(":app:verifyDesignTokensParity", drift_wf)
        self.assertIn(":app:testSkinContractsVerifier", drift_wf)
        self.assertIn("app/src/test/resources/navigation/declutter-contracts.v1.json", drift_wf)
        self.assertIn("app/src/test/resources/navigation/declutter-contracts.v1.json", sync_wf)

        # Sync design tokens keeps Spotless enabled on Spotless invocations while opting out on
        # non-Spotless Gradle invocations, mints verified PR token, uses GIT_ASKPASS,
        # and keeps echo-loop prevention trailers intact.
        sync_gradlew_invocations = _extract_gradlew_invocations(sync_wf)
        spotless_invocations = [
            inv for inv in sync_gradlew_invocations if _SPOTLESS_TASK_RE.search(inv)
        ]
        generate_invocations = [
            inv for inv in sync_gradlew_invocations if ":app:generateDesignTokens" in inv
        ]
        self.assertTrue(
            spotless_invocations,
            "sync-design-tokens.yml must include Spotless ./gradlew invocations",
        )
        self.assertTrue(
            generate_invocations,
            "sync-design-tokens.yml must include :app:generateDesignTokens ./gradlew invocation",
        )
        for invocation in spotless_invocations:
            self.assertNotIn("-Plinkpoint.enableSpotless=false", invocation)
        for invocation in generate_invocations:
            self.assertIn("-Plinkpoint.enableSpotless=false", invocation)
        self.assertIn(":viewer-theme:spotlessApply", sync_wf)
        self.assertIn(":wear:spotlessApply", sync_wf)
        self.assertIn(":viewer-theme:spotlessCheck", sync_wf)
        self.assertIn(":wear:spotlessCheck", sync_wf)
        self.assertIn(":app:verifyDesignTokensParity", sync_wf)
        self.assertIn("app/src/test/resources/navigation/declutter-contracts.v1.json", sync_wf)
        self.assertIn("app.linkpoint.viewer.ui.DeclutterContractsParityTest", sync_wf)
        self.assertLess(sync_wf.index("spotlessApply"), sync_wf.index("spotlessCheck"))
        self.assertLess(
            sync_wf.index("app.linkpoint.viewer.ui.DeclutterContractsParityTest"),
            sync_wf.index("git commit"),
        )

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


class DispatchDesignUpstreamWorkflowTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls) -> None:
        cls.workflow = _load_workflow_yaml(DISPATCH_WORKFLOW_PATH)
        cls.on_block = cls.workflow.get("on", cls.workflow.get("true"))
        assert isinstance(cls.on_block, dict)

    def _get_step_by_id(self, step_id: str) -> dict:
        steps = self.workflow["jobs"]["dispatch-upstream"]["steps"]
        for step in steps:
            if isinstance(step, dict) and step.get("id") == step_id:
                return step
        self.fail(f"Could not locate step '{step_id}' in dispatch-design-upstream.yml")

    def _get_dispatch_step(self) -> dict:
        steps = self.workflow["jobs"]["dispatch-upstream"]["steps"]
        for step in steps:
            if isinstance(step, dict) and "dispatches" in str(step.get("run", "")):
                return step
        self.fail("Could not locate dispatch step in dispatch-design-upstream.yml")

    def test_permissions_and_triggers(self) -> None:
        self.assertEqual(self.workflow.get("permissions"), {"contents": "read"})
        self.assertIn("push", self.on_block)
        self.assertIn("main", self.on_block["push"]["branches"])

        wf_dispatch = self.on_block.get("workflow_dispatch")
        self.assertIsInstance(wf_dispatch, dict, "workflow_dispatch trigger must be configured")
        ref_input = (wf_dispatch.get("inputs") or {}).get("ref")
        self.assertIsInstance(ref_input, dict, "workflow_dispatch must define optional 'ref' input")
        self.assertFalse(ref_input.get("required", False))

    def test_watched_paths_resolve_to_tracked_files_and_include_skin_controls(self) -> None:
        watched_paths = self.on_block["push"]["paths"]
        self.assertIsInstance(watched_paths, list)
        self.assertTrue(watched_paths, "on.push.paths must not be empty")

        self.assertNotIn(
            "app/src/main/kotlin/app/linkpoint/viewer/ui/components/SkinNativeControls.kt",
            watched_paths,
        )
        for expected_path in EXPECTED_SKIN_CONTROL_PATHS:
            self.assertIn(expected_path, watched_paths)
        self.assertIn(
            "app/src/test/resources/navigation/declutter-contracts.v1.json",
            watched_paths,
        )

        for pattern in watched_paths:
            proc = subprocess.run(
                ["git", "ls-files", "--", pattern],
                cwd=REPO_ROOT,
                capture_output=True,
                text=True,
                check=True,
            )
            matched = [line for line in proc.stdout.splitlines() if line.strip()]
            self.assertTrue(
                matched,
                f"Watched path '{pattern}' in {DISPATCH_WORKFLOW_PATH.name} does not match any tracked file",
            )

    def test_app_credential_validation_and_mint_step_configuration(self) -> None:
        app_creds_step = self._get_step_by_id("app-creds")
        self.assertEqual(app_creds_step.get("if"), "steps.echo.outputs.skip != 'true'")
        creds_env = app_creds_step.get("env") or {}
        self.assertEqual(
            creds_env.get("DESIGN_SYNC_APP_ID"),
            "${{ vars.DESIGN_SYNC_APP_ID || secrets.DESIGN_SYNC_APP_ID }}",
        )
        self.assertEqual(
            creds_env.get("DESIGN_SYNC_APP_PRIVATE_KEY"),
            "${{ secrets.DESIGN_SYNC_APP_PRIVATE_KEY }}",
        )

        app_token_step = self._get_step_by_id("app-token")
        self.assertEqual(
            app_token_step.get("if"),
            "steps.echo.outputs.skip != 'true' && steps.app-creds.outputs.configured == 'true'",
        )
        self.assertEqual(
            app_token_step.get("uses"),
            "actions/create-github-app-token@acaece7d8da19e4b5d04e168913c70a76932682e",
        )
        token_with = app_token_step.get("with") or {}
        self.assertEqual(
            token_with.get("app-id"),
            "${{ vars.DESIGN_SYNC_APP_ID || secrets.DESIGN_SYNC_APP_ID }}",
        )
        self.assertEqual(
            token_with.get("private-key"),
            "${{ secrets.DESIGN_SYNC_APP_PRIVATE_KEY }}",
        )
        self.assertEqual(token_with.get("owner"), "Kaleaon")
        self.assertEqual(token_with.get("repositories"), "linkpoint-design")
        self.assertEqual(token_with.get("permission-contents"), "write")

        run_script = app_creds_step["run"]
        # Both set -> configured=true
        with tempfile.TemporaryDirectory() as tmp:
            output_path = Path(tmp) / "github-output.txt"
            env = os.environ.copy()
            env.update(
                {
                    "DESIGN_SYNC_APP_ID": "123456",
                    "DESIGN_SYNC_APP_PRIVATE_KEY": "-----BEGIN RSA PRIVATE KEY-----\ntest\n-----END RSA PRIVATE KEY-----",
                    "GITHUB_OUTPUT": str(output_path),
                }
            )
            proc = subprocess.run(
                ["bash", "-c", run_script],
                cwd=REPO_ROOT,
                env=env,
                capture_output=True,
                text=True,
                check=False,
            )
            self.assertEqual(proc.returncode, 0, proc.stderr)
            self.assertIn("configured=true", output_path.read_text(encoding="utf-8"))

        # Neither set -> configured=false
        with tempfile.TemporaryDirectory() as tmp:
            output_path = Path(tmp) / "github-output.txt"
            env = os.environ.copy()
            env.update(
                {
                    "DESIGN_SYNC_APP_ID": "",
                    "DESIGN_SYNC_APP_PRIVATE_KEY": "",
                    "GITHUB_OUTPUT": str(output_path),
                }
            )
            proc = subprocess.run(
                ["bash", "-c", run_script],
                cwd=REPO_ROOT,
                env=env,
                capture_output=True,
                text=True,
                check=False,
            )
            self.assertEqual(proc.returncode, 0, proc.stderr)
            self.assertIn("configured=false", output_path.read_text(encoding="utf-8"))

        # Partial App config (either ID-only or key-only) must fail closed with exit 1
        for app_id, app_key in (("123456", ""), ("", "fake-private-key")):
            with tempfile.TemporaryDirectory() as tmp:
                output_path = Path(tmp) / "github-output.txt"
                summary_path = Path(tmp) / "step-summary.md"
                env = os.environ.copy()
                env.update(
                    {
                        "DESIGN_SYNC_APP_ID": app_id,
                        "DESIGN_SYNC_APP_PRIVATE_KEY": app_key,
                        "GITHUB_OUTPUT": str(output_path),
                        "GITHUB_STEP_SUMMARY": str(summary_path),
                    }
                )
                proc = subprocess.run(
                    ["bash", "-c", run_script],
                    cwd=REPO_ROOT,
                    env=env,
                    capture_output=True,
                    text=True,
                    check=False,
                )
                self.assertEqual(proc.returncode, 1, "Partial App config must fail closed with exit 1")
                combined_output = proc.stdout + proc.stderr
                self.assertIn("::error::", combined_output)
                self.assertTrue(summary_path.is_file(), "GITHUB_STEP_SUMMARY must be written on partial App config")
                summary_text = summary_path.read_text(encoding="utf-8")
                self.assertIn("DESIGN_SYNC_APP_ID", summary_text)
                self.assertIn("DESIGN_SYNC_APP_PRIVATE_KEY", summary_text)
                self.assertIn("Kaleaon/linkpoint-design", summary_text)

    def test_dispatch_step_warns_and_skips_on_push_when_credentials_unset(self) -> None:
        step = self._get_dispatch_step()
        run_script = step["run"]
        step_env = step.get("env") or {}
        self.assertEqual(step_env.get("APP_CONFIGURED"), "${{ steps.app-creds.outputs.configured }}")
        self.assertEqual(step_env.get("APP_TOKEN"), "${{ steps.app-token.outputs.token }}")
        self.assertEqual(
            step_env.get("FALLBACK_DISPATCH_TOKEN"),
            "${{ secrets.DESIGN_SYNC_DISPATCH_TOKEN }}",
        )
        self.assertEqual(step_env.get("EVENT_NAME"), "${{ github.event_name }}")
        self.assertEqual(step_env.get("COMMIT_SHA"), "${{ github.sha }}")
        self.assertEqual(step_env.get("INPUT_REF"), "${{ inputs.ref }}")

        with tempfile.TemporaryDirectory() as tmp:
            summary_path = Path(tmp) / "step-summary.md"
            env = os.environ.copy()
            env.update(
                {
                    "APP_CONFIGURED": "false",
                    "APP_TOKEN": "",
                    "FALLBACK_DISPATCH_TOKEN": "",
                    "EVENT_NAME": "push",
                    "COMMIT_SHA": "a" * 40,
                    "INPUT_REF": "",
                    "GITHUB_STEP_SUMMARY": str(summary_path),
                }
            )
            proc = subprocess.run(
                ["bash", "-c", run_script],
                cwd=REPO_ROOT,
                env=env,
                capture_output=True,
                text=True,
                check=False,
            )
            self.assertEqual(proc.returncode, 0, "Unset credentials on push must warn and exit 0")
            combined_output = proc.stdout + proc.stderr
            self.assertIn("::warning::", combined_output)
            self.assertNotIn("::error::", combined_output)
            self.assertIn("DESIGN_SYNC_DISPATCH_TOKEN", combined_output)
            self.assertIn("07:00 UTC", combined_output)
            self.assertTrue(summary_path.is_file(), "GITHUB_STEP_SUMMARY must be written on warn-skip")
            summary_text = summary_path.read_text(encoding="utf-8")
            self.assertIn("DESIGN_SYNC_APP_ID", summary_text)
            self.assertIn("DESIGN_SYNC_APP_PRIVATE_KEY", summary_text)
            self.assertIn("DESIGN_SYNC_DISPATCH_TOKEN", summary_text)
            self.assertIn("Kaleaon/linkpoint-design", summary_text)
            self.assertIn("07:00 UTC", summary_text)

    def test_dispatch_step_fails_fast_on_workflow_dispatch_when_credentials_unset(self) -> None:
        step = self._get_dispatch_step()
        run_script = step["run"]

        with tempfile.TemporaryDirectory() as tmp:
            summary_path = Path(tmp) / "step-summary.md"
            env = os.environ.copy()
            env.update(
                {
                    "APP_CONFIGURED": "false",
                    "APP_TOKEN": "",
                    "FALLBACK_DISPATCH_TOKEN": "",
                    "EVENT_NAME": "workflow_dispatch",
                    "COMMIT_SHA": "a" * 40,
                    "INPUT_REF": "",
                    "GITHUB_STEP_SUMMARY": str(summary_path),
                }
            )
            proc = subprocess.run(
                ["bash", "-c", run_script],
                cwd=REPO_ROOT,
                env=env,
                capture_output=True,
                text=True,
                check=False,
            )
            self.assertEqual(proc.returncode, 1, "Unset credentials on workflow_dispatch must exit 1")
            combined_output = proc.stdout + proc.stderr
            self.assertIn("::error::", combined_output)
            self.assertIn("DESIGN_SYNC_DISPATCH_TOKEN", combined_output)
            self.assertTrue(summary_path.is_file(), "GITHUB_STEP_SUMMARY must be written on missing token")
            summary_text = summary_path.read_text(encoding="utf-8")
            self.assertIn("DESIGN_SYNC_APP_ID", summary_text)
            self.assertIn("DESIGN_SYNC_APP_PRIVATE_KEY", summary_text)
            self.assertIn("DESIGN_SYNC_DISPATCH_TOKEN", summary_text)
            self.assertIn("Kaleaon/linkpoint-design", summary_text)

    def test_dispatch_step_fails_closed_when_app_configured_but_token_empty(self) -> None:
        step = self._get_dispatch_step()
        run_script = step["run"]

        with tempfile.TemporaryDirectory() as tmp:
            summary_path = Path(tmp) / "step-summary.md"
            env = os.environ.copy()
            env.update(
                {
                    "APP_CONFIGURED": "true",
                    "APP_TOKEN": "",
                    "FALLBACK_DISPATCH_TOKEN": "ghp_should_not_be_used",
                    "EVENT_NAME": "push",
                    "COMMIT_SHA": "a" * 40,
                    "INPUT_REF": "",
                    "GITHUB_STEP_SUMMARY": str(summary_path),
                }
            )
            proc = subprocess.run(
                ["bash", "-c", run_script],
                cwd=REPO_ROOT,
                env=env,
                capture_output=True,
                text=True,
                check=False,
            )
            self.assertEqual(
                proc.returncode,
                1,
                "Configured App with empty minted token must fail closed without falling back to PAT",
            )
            combined_output = proc.stdout + proc.stderr
            self.assertIn("::error::", combined_output)
            self.assertTrue(summary_path.is_file())
            summary_text = summary_path.read_text(encoding="utf-8")
            self.assertIn("DESIGN_SYNC_APP_ID", summary_text)
            self.assertIn("Kaleaon/linkpoint-design", summary_text)

    def test_dispatch_step_prefers_app_token_posts_payload_and_fails_on_curl_error(self) -> None:
        step = self._get_dispatch_step()
        run_script = step["run"]

        with tempfile.TemporaryDirectory() as tmp:
            tmp_path = Path(tmp)
            capture_file = tmp_path / "curl-capture.json"
            stub_curl = tmp_path / "curl"
            stub_curl.write_text(
                "#!/usr/bin/env python3\n"
                "import json, os, sys\n"
                "if os.environ.get('CURL_FAIL_CODE'):\n"
                "    sys.stderr.write('curl: (22) The requested URL returned error: 403\\n')\n"
                "    sys.exit(int(os.environ['CURL_FAIL_CODE']))\n"
                "args = sys.argv[1:]\n"
                "payload = None\n"
                "url = None\n"
                "headers = []\n"
                "i = 0\n"
                "while i < len(args):\n"
                "    if args[i] == '-d' and i + 1 < len(args):\n"
                "        payload = json.loads(args[i + 1])\n"
                "        i += 2\n"
                "    elif args[i] == '-H' and i + 1 < len(args):\n"
                "        headers.append(args[i + 1])\n"
                "        i += 2\n"
                "    elif args[i].startswith('https://'):\n"
                "        url = args[i]\n"
                "        i += 1\n"
                "    else:\n"
                "        i += 1\n"
                "with open(os.environ['CAPTURE_FILE'], 'w', encoding='utf-8') as fh:\n"
                "    json.dump({'url': url, 'payload': payload, 'headers': headers}, fh)\n",
                encoding="utf-8",
            )
            stub_curl.chmod(stub_curl.stat().st_mode | stat.S_IXUSR)

            base_env = os.environ.copy()
            base_env["PATH"] = f"{tmp_path}:{base_env.get('PATH', '')}"
            base_env["CAPTURE_FILE"] = str(capture_file)
            base_env["EVENT_NAME"] = "push"
            base_env["COMMIT_SHA"] = "1" * 40

            # App token takes precedence over fallback PAT
            env_app = dict(
                base_env,
                APP_CONFIGURED="true",
                APP_TOKEN="ghs_minted_app_token",
                FALLBACK_DISPATCH_TOKEN="ghp_fallback_token",
                INPUT_REF="",
            )
            proc = subprocess.run(
                ["bash", "-c", run_script],
                cwd=REPO_ROOT,
                env=env_app,
                capture_output=True,
                text=True,
                check=True,
            )
            self.assertEqual(proc.returncode, 0)
            captured = json.loads(capture_file.read_text(encoding="utf-8"))
            self.assertEqual(
                captured["url"],
                "https://api.github.com/repos/Kaleaon/linkpoint-design/dispatches",
            )
            self.assertIn("Authorization: Bearer ghs_minted_app_token", captured["headers"])
            self.assertEqual(captured["payload"]["event_type"], "android-contracts-updated")
            self.assertEqual(
                captured["payload"]["client_payload"],
                {
                    "source_repo": "Kaleaon/Linkpoint-Android",
                    "ref": "1" * 40,
                },
            )

            # Fallback PAT is used when App is unconfigured, and explicit INPUT_REF overrides COMMIT_SHA
            env_override = dict(
                base_env,
                APP_CONFIGURED="false",
                APP_TOKEN="",
                FALLBACK_DISPATCH_TOKEN="ghp_test_token_value",
                EVENT_NAME="workflow_dispatch",
                INPUT_REF="  2" + "2" * 39 + "  ",
            )
            subprocess.run(
                ["bash", "-c", run_script],
                cwd=REPO_ROOT,
                env=env_override,
                capture_output=True,
                text=True,
                check=True,
            )
            captured_override = json.loads(capture_file.read_text(encoding="utf-8"))
            self.assertIn("Authorization: Bearer ghp_test_token_value", captured_override["headers"])
            self.assertEqual(captured_override["payload"]["event_type"], "android-contracts-updated")
            self.assertEqual(
                captured_override["payload"]["client_payload"],
                {
                    "source_repo": "Kaleaon/Linkpoint-Android",
                    "ref": "2" * 40,
                },
            )

            # Genuine curl/API failure must still exit non-zero
            env_curl_fail = dict(env_app, CURL_FAIL_CODE="22")
            proc_fail = subprocess.run(
                ["bash", "-c", run_script],
                cwd=REPO_ROOT,
                env=env_curl_fail,
                capture_output=True,
                text=True,
                check=False,
            )
            self.assertEqual(proc_fail.returncode, 22, "Non-2xx API failure from curl must exit non-zero")
            self.assertIn("403", proc_fail.stderr)


if __name__ == "__main__":
    unittest.main()
