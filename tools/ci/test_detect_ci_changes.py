#!/usr/bin/env python3
"""Unit tests for tools/ci/detect_ci_changes.py."""

from __future__ import annotations

import json
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import detect_ci_changes as detector  # noqa: E402


class ClassifyChangedFilesTest(unittest.TestCase):
    def test_empty_list_fails_open(self) -> None:
        self.assertEqual(detector.classify_changed_files([]), detector.ALL_TRUE_FLAGS)

    def test_docs_only_skips_everything(self) -> None:
        flags = detector.classify_changed_files(["README.md", "docs/AUTO-PUBLISH.md", "AGENTS.md"])
        self.assertTrue(all(not value for value in flags.values()), flags)

    def test_tools_and_unrelated_workflow_skip_all_gradle_and_sdk_jobs(self) -> None:
        flags = detector.classify_changed_files([
            "tools/ci/report_junit.py",
            "tools/opensim/live.py",
            ".github/workflows/opensim-live.yml",
        ])
        self.assertEqual(
            flags,
            {
                "code": True,
                "spotless": False,
                "core": False,
                "mockgrid": False,
                "jvm_gradle": False,
                "jvm_tests": False,
                "app": False,
                "filament_matc": False,
                "app_build": False,
                "app_instrumentation": False,
                "opensim": True,
            },
        )

    def test_test_vectors_triggers_core_only(self) -> None:
        flags = detector.classify_changed_files(["test-vectors/protocol/master_message_template_vectors.json"])
        self.assertEqual(
            flags,
            {
                "code": True,
                "spotless": False,
                "core": True,
                "mockgrid": False,
                "jvm_gradle": True,
                "jvm_tests": True,
                "app": False,
                "filament_matc": False,
                "app_build": False,
                "app_instrumentation": False,
                "opensim": False,
            },
        )

    def test_report_junit_sets_code_and_opensim_only(self) -> None:
        flags = detector.classify_changed_files(["tools/ci/report_junit.py"])
        self.assertEqual(
            flags,
            {
                "code": True,
                "spotless": False,
                "core": False,
                "mockgrid": False,
                "jvm_gradle": False,
                "jvm_tests": False,
                "app": False,
                "filament_matc": False,
                "app_build": False,
                "app_instrumentation": False,
                "opensim": True,
            },
        )

    def test_verify_apk_native_alignment_triggers_app_build(self) -> None:
        flags = detector.classify_changed_files(["tools/ci/verify_apk_native_alignment.py"])
        self.assertTrue(flags["code"])
        self.assertTrue(flags["app_build"])
        self.assertFalse(flags["app_instrumentation"])
        self.assertFalse(flags["opensim"])

    def test_audit_r8_outputs_and_allowlist_trigger_app_build(self) -> None:
        for path in ("tools/ci/audit_r8_outputs.py", "tools/ci/r8_audit_allowlist.json"):
            with self.subTest(path=path):
                flags = detector.classify_changed_files([path])
                self.assertTrue(flags["code"])
                self.assertTrue(flags["app_build"])
                self.assertFalse(flags["app_instrumentation"])
                self.assertFalse(flags["opensim"])

    def test_app_proguard_rules_triggers_app_build_and_instrumentation(self) -> None:
        flags = detector.classify_changed_files(["app/proguard-rules.pro"])
        self.assertTrue(flags["code"])
        self.assertTrue(flags["app"])
        self.assertTrue(flags["app_build"])
        self.assertTrue(flags["app_instrumentation"])
        self.assertFalse(flags["jvm_gradle"])
        self.assertFalse(flags["filament_matc"])
        self.assertFalse(flags["opensim"])

    def test_opensim_flag_matches_expected_paths_only(self) -> None:
        opensim_paths = [
            "core/src/test/kotlin/app/linkpoint/core/FooTest.kt",
            "mockgrid/src/main/kotlin/MockGridMain.kt",
            "tools/opensim/live.py",
            "tools/opensim/report_junit.py",
            "tools/ci/report_junit.py",
            "tools/ci/detect_ci_changes.py",
            "gradle/libs.versions.toml",
            "gradlew",
            "build.gradle.kts",
            "settings.gradle.kts",
            "gradle.properties",
            ".github/workflows/opensim-live.yml",
        ]
        for path in opensim_paths:
            with self.subTest(opensim_path=path):
                flags = detector.classify_changed_files([path])
                self.assertTrue(flags["opensim"], f"Expected opensim=True for {path}")

        non_opensim_paths = [
            "app/src/main/kotlin/app/linkpoint/viewer/ui/Hud.kt",
            ".github/workflows/ci.yml",
            ".github/workflows/reusable-verify.yml",
            "tools/ci/check_pinned_actions.sh",
            "docs/AUTO-PUBLISH.md",
        ]
        for path in non_opensim_paths:
            with self.subTest(non_opensim_path=path):
                flags = detector.classify_changed_files([path])
                self.assertFalse(flags["opensim"], f"Expected opensim=False for {path}")

    def test_core_test_only_runs_spotless_and_core_but_skips_mockgrid_and_app(self) -> None:
        flags = detector.classify_changed_files(["core/src/test/kotlin/app/linkpoint/core/FooTest.kt"])
        self.assertEqual(
            flags,
            {
                "code": True,
                "spotless": True,
                "core": True,
                "mockgrid": False,
                "jvm_gradle": True,
                "jvm_tests": True,
                "app": False,
                "filament_matc": False,
                "app_build": False,
                "app_instrumentation": False,
                "opensim": True,
            },
        )

    def test_protocol_test_vectors_trigger_core_without_spotless_mockgrid_or_app(self) -> None:
        flags = detector.classify_changed_files(["test-vectors/protocol/master_message_template_vectors.json"])
        self.assertEqual(
            flags,
            {
                "code": True,
                "spotless": False,
                "core": True,
                "mockgrid": False,
                "jvm_gradle": True,
                "jvm_tests": True,
                "app": False,
                "filament_matc": False,
                "app_build": False,
                "app_instrumentation": False,
                "opensim": False,
            },
        )

    def test_core_live_test_only_skips_mockgrid_and_app(self) -> None:
        flags = detector.classify_changed_files(["core/src/liveTest/kotlin/app/linkpoint/core/OpenSimLiveTest.kt"])
        self.assertTrue(flags["core"])
        self.assertTrue(flags["spotless"])
        self.assertFalse(flags["mockgrid"])
        self.assertFalse(flags["app"])
        self.assertFalse(flags["filament_matc"])
        self.assertFalse(flags["app_build"])
        self.assertFalse(flags["app_instrumentation"])

    def test_core_main_triggers_core_mockgrid_app_and_app_build_without_matc_or_instrumentation(self) -> None:
        flags = detector.classify_changed_files(["core/src/main/kotlin/app/linkpoint/core/Protocol.kt"])
        self.assertEqual(
            flags,
            {
                "code": True,
                "spotless": True,
                "core": True,
                "mockgrid": True,
                "jvm_gradle": True,
                "jvm_tests": True,
                "app": True,
                "filament_matc": False,
                "app_build": True,
                "app_instrumentation": False,
                "opensim": True,
            },
        )

    def test_core_test_fixtures_triggers_core_mockgrid_and_app_tests_but_not_release_build_or_instrumentation(self) -> None:
        flags = detector.classify_changed_files(["core/src/testFixtures/kotlin/app/linkpoint/core/FakeGrid.kt"])
        self.assertTrue(flags["core"])
        self.assertTrue(flags["mockgrid"])
        self.assertTrue(flags["app"])
        self.assertFalse(flags["app_build"])
        self.assertFalse(flags["app_instrumentation"])
        self.assertFalse(flags["filament_matc"])

    def test_mockgrid_only_skips_core_and_app(self) -> None:
        flags = detector.classify_changed_files(["mockgrid/src/main/kotlin/MockGridMain.kt"])
        self.assertEqual(
            flags,
            {
                "code": True,
                "spotless": True,
                "core": False,
                "mockgrid": True,
                "jvm_gradle": True,
                "jvm_tests": True,
                "app": False,
                "filament_matc": False,
                "app_build": False,
                "app_instrumentation": False,
                "opensim": True,
            },
        )

    def test_app_test_only_runs_spotless_and_app_tests_but_skips_core_mockgrid_matc_release_build_and_instrumentation(self) -> None:
        flags = detector.classify_changed_files(["app/src/test/kotlin/app/linkpoint/viewer/UiTest.kt"])
        self.assertEqual(
            flags,
            {
                "code": True,
                "spotless": True,
                "core": False,
                "mockgrid": False,
                "jvm_gradle": True,
                "jvm_tests": False,
                "app": True,
                "filament_matc": False,
                "app_build": False,
                "app_instrumentation": False,
                "opensim": False,
            },
        )

    def test_app_cpp_test_only_runs_app_tests_and_skips_release_build_and_instrumentation(self) -> None:
        flags = detector.classify_changed_files(["app/src/test/cpp/linkpoint_texcomp_test.cpp"])
        self.assertEqual(
            flags,
            {
                "code": True,
                "spotless": False,
                "core": False,
                "mockgrid": False,
                "jvm_gradle": False,
                "jvm_tests": False,
                "app": True,
                "filament_matc": False,
                "app_build": False,
                "app_instrumentation": False,
                "opensim": False,
            },
        )

    def test_app_main_cpp_runs_app_tests_release_build_and_instrumentation(self) -> None:
        flags = detector.classify_changed_files(["app/src/main/cpp/linkpoint_texcomp.cpp"])
        self.assertEqual(
            flags,
            {
                "code": True,
                "spotless": False,
                "core": False,
                "mockgrid": False,
                "jvm_gradle": False,
                "jvm_tests": False,
                "app": True,
                "filament_matc": False,
                "app_build": True,
                "app_instrumentation": True,
                "opensim": False,
            },
        )

    def test_app_android_test_only_runs_spotless_app_and_instrumentation_but_skips_release_build(self) -> None:
        flags = detector.classify_changed_files(["app/src/androidTest/kotlin/app/linkpoint/viewer/JniInstrumentedTest.kt"])
        self.assertEqual(
            flags,
            {
                "code": True,
                "spotless": True,
                "core": False,
                "mockgrid": False,
                "jvm_gradle": True,
                "jvm_tests": False,
                "app": True,
                "filament_matc": False,
                "app_build": False,
                "app_instrumentation": True,
                "opensim": False,
            },
        )

    def test_app_main_ui_runs_spotless_app_tests_and_release_build_but_skips_core_mockgrid_matc_and_instrumentation(self) -> None:
        flags = detector.classify_changed_files(["app/src/main/kotlin/app/linkpoint/viewer/ui/Hud.kt"])
        self.assertEqual(
            flags,
            {
                "code": True,
                "spotless": True,
                "core": False,
                "mockgrid": False,
                "jvm_gradle": True,
                "jvm_tests": False,
                "app": True,
                "filament_matc": False,
                "app_build": True,
                "app_instrumentation": False,
                "opensim": False,
            },
        )

    def test_app_xml_resource_only_skips_jvm_gradle_matc_and_instrumentation_but_runs_app_and_release_build(self) -> None:
        flags = detector.classify_changed_files(["app/src/main/res/values/strings.xml"])
        self.assertEqual(
            flags,
            {
                "code": True,
                "spotless": False,
                "core": False,
                "mockgrid": False,
                "jvm_gradle": False,
                "jvm_tests": False,
                "app": True,
                "filament_matc": False,
                "app_build": True,
                "app_instrumentation": False,
                "opensim": False,
            },
        )

    def test_materials_triggers_app_matc_and_release_build_without_core_mockgrid_or_instrumentation(self) -> None:
        flags = detector.classify_changed_files(["materials/prim_lit.mat"])
        self.assertEqual(
            flags,
            {
                "code": True,
                "spotless": False,
                "core": False,
                "mockgrid": False,
                "jvm_gradle": False,
                "jvm_tests": False,
                "app": True,
                "filament_matc": True,
                "app_build": True,
                "app_instrumentation": False,
                "opensim": False,
            },
        )

    def test_compiled_filamat_asset_triggers_matc_without_instrumentation(self) -> None:
        flags = detector.classify_changed_files(["app/src/main/assets/materials/prim_lit.filamat"])
        self.assertTrue(flags["app"])
        self.assertTrue(flags["filament_matc"])
        self.assertTrue(flags["app_build"])
        self.assertFalse(flags["app_instrumentation"])

    def test_manifest_jni_and_component_paths_trigger_instrumentation(self) -> None:
        instrumentation_paths = [
            "app/src/main/AndroidManifest.xml",
            "app/src/main/res/xml/file_paths.xml",
            "app/src/main/cpp/texcomp_jni.cpp",
            "app/build.gradle.kts",
            "app/src/main/kotlin/app/linkpoint/viewer/LinkpointApp.kt",
            "app/src/main/kotlin/app/linkpoint/viewer/MainActivity.kt",
            "app/src/main/kotlin/app/linkpoint/viewer/ViewerService.kt",
            "app/src/main/kotlin/app/linkpoint/viewer/LocalGridService.kt",
            "app/src/main/kotlin/app/linkpoint/viewer/McpBridgeService.kt",
            "app/src/main/kotlin/app/linkpoint/viewer/notifications/ChatDirectReplyReceiver.kt",
            "app/src/main/kotlin/app/linkpoint/viewer/tiles/LinkpointQuickSettingsTiles.kt",
            "app/src/main/kotlin/app/linkpoint/viewer/widgets/PresenceGlanceWidget.kt",
            "app/src/main/kotlin/app/linkpoint/viewer/voice/VoiceCallActionReceiver.kt",
            "app/src/main/kotlin/app/linkpoint/viewer/world/NativeTextureCompressor.kt",
            "app/src/main/kotlin/app/linkpoint/viewer/voice/NativeVoiceApmBridge.kt",
            "app/src/main/kotlin/app/linkpoint/viewer/voice/LinkpointAudioProcessingFactory.kt",
        ]
        for path in instrumentation_paths:
            with self.subTest(path=path):
                flags = detector.classify_changed_files([path])
                self.assertTrue(flags["app"], flags)
                self.assertTrue(flags["app_build"], flags)
                self.assertTrue(flags["app_instrumentation"], flags)
                self.assertFalse(flags["core"], flags)
                self.assertFalse(flags["mockgrid"], flags)
                self.assertFalse(flags["filament_matc"], flags)

    def test_shared_gradle_and_ci_files_trigger_all_modules(self) -> None:
        shared_files = [
            "gradle/libs.versions.toml",
            "gradle/verification-metadata.xml",
            "gradlew",
            "build.gradle.kts",
            "settings.gradle.kts",
            "gradle.properties",
            ".github/workflows/ci.yml",
            ".github/workflows/reusable-verify.yml",
            "tools/ci/detect_ci_changes.py",
        ]
        for path in shared_files:
            with self.subTest(path=path):
                flags = detector.classify_changed_files([path])
                self.assertTrue(flags["core"])
                self.assertTrue(flags["mockgrid"])
                self.assertTrue(flags["spotless"])
                self.assertTrue(flags["app"])
                self.assertTrue(flags["app_build"])
                self.assertTrue(flags["app_instrumentation"])
                if path in (
                    "gradle/libs.versions.toml",
                    ".github/workflows/ci.yml",
                    ".github/workflows/reusable-verify.yml",
                    "tools/ci/detect_ci_changes.py",
                ):
                    self.assertTrue(flags["filament_matc"])
                else:
                    self.assertFalse(flags["filament_matc"])

    def test_setup_actions_trigger_expected_jobs(self) -> None:
        sdk_flags = detector.classify_changed_files([".github/actions/setup-android-sdk/action.yml"])
        self.assertTrue(sdk_flags["app"])
        self.assertTrue(sdk_flags["app_build"])
        self.assertTrue(sdk_flags["app_instrumentation"])
        self.assertFalse(sdk_flags["filament_matc"])
        self.assertFalse(sdk_flags["jvm_gradle"])

        matc_flags = detector.classify_changed_files([".github/actions/setup-filament-matc/action.yml"])
        self.assertTrue(matc_flags["app"])
        self.assertTrue(matc_flags["filament_matc"])
        self.assertFalse(matc_flags["app_build"])
        self.assertFalse(matc_flags["app_instrumentation"])
        self.assertFalse(matc_flags["jvm_gradle"])

        gmd_flags = detector.classify_changed_files([".github/actions/setup-android-gmd/action.yml"])
        self.assertTrue(gmd_flags["app_instrumentation"])
        self.assertFalse(gmd_flags["app"])
        self.assertFalse(gmd_flags["app_build"])
        self.assertFalse(gmd_flags["filament_matc"])
        self.assertFalse(gmd_flags["jvm_gradle"])


class DetectFlagsGitIntegrationTest(unittest.TestCase):
    def _git(self, cwd: Path, *args: str) -> str:
        return subprocess.check_output(["git", *args], cwd=cwd, text=True).strip()

    def _create_shallow_pr_merge_repo(self, pr_files: dict[str, str]) -> Path:
        base = Path(self.enterContext(tempfile.TemporaryDirectory()))
        origin = base / "origin"
        origin.mkdir()
        self._git(origin, "init", "-b", "main")
        self._git(origin, "config", "user.email", "ci@example.com")
        self._git(origin, "config", "user.name", "CI")

        (origin / "README.md").write_text("base\n", encoding="utf-8")
        self._git(origin, "add", ".")
        self._git(origin, "commit", "-m", "initial")

        self._git(origin, "checkout", "-b", "feature")
        for rel_path, content in pr_files.items():
            target = origin / rel_path
            target.parent.mkdir(parents=True, exist_ok=True)
            target.write_text(content, encoding="utf-8")
        self._git(origin, "add", ".")
        self._git(origin, "commit", "-m", "pr change")

        self._git(origin, "checkout", "main")
        (origin / "main-only.txt").write_text("advance main\n", encoding="utf-8")
        self._git(origin, "add", ".")
        self._git(origin, "commit", "-m", "advance main")
        self._git(origin, "merge", "--no-ff", "feature", "-m", "Merge PR")

        shallow = base / "shallow"
        subprocess.check_call(
            ["git", "clone", "--depth=2", f"file://{origin}", str(shallow)],
            stdout=subprocess.DEVNULL,
            stderr=subprocess.DEVNULL,
        )
        return shallow

    def test_depth_2_clone_detects_pr_changes_and_writes_github_output(self) -> None:
        shallow = self._create_shallow_pr_merge_repo({"app/src/test/kotlin/SampleTest.kt": "class SampleTest\n"})
        out_file = shallow / "github_output.txt"

        rc = detector.main([
            "--event",
            "pull_request",
            "--job",
            "app-build",
            "--repo-root",
            str(shallow),
            "--github-output",
            str(out_file),
        ])
        self.assertEqual(rc, 0)
        outputs = dict(line.split("=", 1) for line in out_file.read_text(encoding="utf-8").splitlines())
        self.assertEqual(outputs["code"], "true")
        self.assertEqual(outputs["spotless"], "true")
        self.assertEqual(outputs["app"], "true")
        self.assertEqual(outputs["app_build"], "false")
        self.assertEqual(outputs["app_instrumentation"], "false")
        self.assertEqual(outputs["core"], "false")
        self.assertEqual(outputs["mockgrid"], "false")
        self.assertEqual(outputs["filament_matc"], "false")
        self.assertEqual(outputs["opensim"], "false")

    def _create_merge_group_repo(
        self,
        changed_files: dict[str, str],
        extra_commits: int = 0,
    ) -> tuple[Path, Path, str]:
        base = Path(self.enterContext(tempfile.TemporaryDirectory()))
        origin = base / "origin"
        origin.mkdir()
        self._git(origin, "init", "-b", "main")
        self._git(origin, "config", "user.email", "ci@example.com")
        self._git(origin, "config", "user.name", "CI")

        (origin / "README.md").write_text("base\n", encoding="utf-8")
        self._git(origin, "add", ".")
        self._git(origin, "commit", "-m", "base commit")
        base_sha = self._git(origin, "rev-parse", "HEAD")

        for idx in range(extra_commits):
            extra_doc = origin / f"docs/extra-{idx}.md"
            extra_doc.parent.mkdir(parents=True, exist_ok=True)
            extra_doc.write_text(f"extra {idx}\n", encoding="utf-8")
            self._git(origin, "add", ".")
            self._git(origin, "commit", "-m", f"extra commit {idx}")

        for rel_path, content in changed_files.items():
            target = origin / rel_path
            target.parent.mkdir(parents=True, exist_ok=True)
            target.write_text(content, encoding="utf-8")
        self._git(origin, "add", ".")
        self._git(origin, "commit", "-m", "merge group head")

        shallow = base / "shallow"
        subprocess.check_call(
            ["git", "clone", "--depth=2", f"file://{origin}", str(shallow)],
            stdout=subprocess.DEVNULL,
            stderr=subprocess.DEVNULL,
        )
        return origin, shallow, base_sha

    def test_non_pr_events_always_run_everything(self) -> None:
        shallow = self._create_shallow_pr_merge_repo({"docs/notes.md": "docs only\n"})
        for event in ("push", "workflow_dispatch"):
            with self.subTest(event=event):
                flags, _ = detector.detect_flags(event, repo_root=str(shallow))
                self.assertEqual(flags, detector.ALL_TRUE_FLAGS)

    def test_merge_group_docs_only_skips_all_jobs(self) -> None:
        _, shallow, base_sha = self._create_merge_group_repo({"docs/AUTO-PUBLISH.md": "updated docs\n"})
        out_file = shallow / "github_output.txt"

        rc = detector.main([
            "--event",
            "merge_group",
            "--merge-group-base-sha",
            base_sha,
            "--repo-root",
            str(shallow),
            "--github-output",
            str(out_file),
        ])
        self.assertEqual(rc, 0)
        outputs = dict(line.split("=", 1) for line in out_file.read_text(encoding="utf-8").splitlines())
        self.assertTrue(all(outputs[key] == "false" for key in detector.ALL_TRUE_FLAGS), outputs)
        self.assertEqual(outputs["sensitive"], "true")
        self.assertEqual(outputs["sensitive_categories"], "non_pr_event")
        self.assertEqual(outputs["automerge_eligible"], "false")

    def test_merge_group_protocol_vectors_trigger_core_after_depth_1_fetch(self) -> None:
        _, shallow, base_sha = self._create_merge_group_repo(
            {"test-vectors/protocol/master_message_template_vectors.json": "{}\n"},
            extra_commits=2,
        )
        # Base SHA is outside --depth=2 clone until fetched with --depth=1
        flags_before_fetch, _ = detector.detect_flags(
            "merge_group",
            repo_root=str(shallow),
            merge_group_base_sha=base_sha,
        )
        self.assertEqual(flags_before_fetch, detector.ALL_TRUE_FLAGS)

        subprocess.check_call(
            ["git", "fetch", "--no-tags", "--depth=1", "origin", base_sha],
            cwd=shallow,
            stdout=subprocess.DEVNULL,
            stderr=subprocess.DEVNULL,
        )
        flags_after_fetch, _ = detector.detect_flags(
            "merge_group",
            repo_root=str(shallow),
            merge_group_base_sha=base_sha,
        )
        self.assertTrue(flags_after_fetch["code"])
        self.assertTrue(flags_after_fetch["core"])
        self.assertTrue(flags_after_fetch["jvm_gradle"])
        self.assertTrue(flags_after_fetch["jvm_tests"])
        self.assertFalse(flags_after_fetch["spotless"])
        self.assertFalse(flags_after_fetch["mockgrid"])
        self.assertFalse(flags_after_fetch["app"])
        self.assertFalse(flags_after_fetch["app_build"])
        self.assertFalse(flags_after_fetch["app_instrumentation"])

    def test_merge_group_fails_open_when_base_sha_missing_zero_or_invalid(self) -> None:
        _, shallow, _ = self._create_merge_group_repo({"docs/notes.md": "docs only\n"})
        for bad_sha in ("", "   ", "0" * 40, "deadbeef" * 5, "not-a-sha"):
            with self.subTest(base_sha=bad_sha):
                flags, _ = detector.detect_flags(
                    "merge_group",
                    repo_root=str(shallow),
                    merge_group_base_sha=bad_sha,
                )
                self.assertEqual(flags, detector.ALL_TRUE_FLAGS)

    def test_non_merge_commit_fails_open_on_pull_request(self) -> None:
        repo = Path(self.enterContext(tempfile.TemporaryDirectory()))
        self._git(repo, "init", "-b", "main")
        self._git(repo, "config", "user.email", "ci@example.com")
        self._git(repo, "config", "user.name", "CI")
        (repo / "README.md").write_text("hello\n", encoding="utf-8")
        self._git(repo, "add", ".")
        self._git(repo, "commit", "-m", "single commit")

        flags, _ = detector.detect_flags("pull_request", repo_root=str(repo))
        self.assertEqual(flags, detector.ALL_TRUE_FLAGS)

    def _create_linear_repo(self, head_files: dict[str, str]) -> tuple[Path, str, str]:
        repo = Path(self.enterContext(tempfile.TemporaryDirectory()))
        self._git(repo, "init", "-b", "main")
        self._git(repo, "config", "user.email", "ci@example.com")
        self._git(repo, "config", "user.name", "CI")

        (repo / "README.md").write_text("base\n", encoding="utf-8")
        self._git(repo, "add", ".")
        self._git(repo, "commit", "-m", "base")
        base_sha = self._git(repo, "rev-parse", "HEAD")

        for rel_path, content in head_files.items():
            target = repo / rel_path
            target.parent.mkdir(parents=True, exist_ok=True)
            target.write_text(content, encoding="utf-8")
        self._git(repo, "add", ".")
        self._git(repo, "commit", "-m", "head change")
        head_sha = self._git(repo, "rev-parse", "HEAD")
        return repo, base_sha, head_sha

    def test_merge_group_with_base_sha_skips_opensim_for_ui_only_changes(self) -> None:
        repo, base_sha, _ = self._create_linear_repo({"app/src/main/kotlin/Hud.kt": "class Hud\n"})
        out_file = repo / "github_output.txt"

        rc = detector.main([
            "--event",
            "merge_group",
            "--base-sha",
            base_sha,
            "--job",
            "opensim-live",
            "--repo-root",
            str(repo),
            "--github-output",
            str(out_file),
        ])
        self.assertEqual(rc, 0)
        outputs = dict(line.split("=", 1) for line in out_file.read_text(encoding="utf-8").splitlines())
        self.assertEqual(outputs["code"], "true")
        self.assertEqual(outputs["app"], "true")
        self.assertEqual(outputs["opensim"], "false")

    def test_merge_group_with_base_sha_enables_opensim_for_report_junit(self) -> None:
        repo, base_sha, _ = self._create_linear_repo({"tools/ci/report_junit.py": "# updated\n"})
        out_file = repo / "github_output.txt"

        rc = detector.main([
            "--event",
            "merge_group",
            "--base-sha",
            base_sha,
            "--job",
            "opensim-live",
            "--repo-root",
            str(repo),
            "--github-output",
            str(out_file),
        ])
        self.assertEqual(rc, 0)
        outputs = dict(line.split("=", 1) for line in out_file.read_text(encoding="utf-8").splitlines())
        self.assertEqual(outputs["code"], "true")
        self.assertEqual(outputs["opensim"], "true")
        self.assertEqual(outputs["core"], "false")
        self.assertEqual(outputs["app"], "false")

    def test_merge_group_fails_open_when_base_sha_unavailable_or_empty_diff(self) -> None:
        repo, _, head_sha = self._create_linear_repo({"app/src/main/kotlin/Hud.kt": "class Hud\n"})
        for label, base_sha in (
            ("missing", None),
            ("empty", ""),
            ("all-zero", "0000000000000000000000000000000000000000"),
            ("unknown-commit", "deadbeefdeadbeefdeadbeefdeadbeefdeadbeef"),
            ("empty-diff", head_sha),
        ):
            with self.subTest(case=label):
                flags, _ = detector.detect_flags("merge_group", repo_root=str(repo), base_sha=base_sha)
                self.assertEqual(flags, detector.ALL_TRUE_FLAGS)

    def test_non_merge_commit_fails_closed_for_sensitive_classification(self) -> None:
        repo = Path(self.enterContext(tempfile.TemporaryDirectory()))
        self._git(repo, "init", "-b", "main")
        self._git(repo, "config", "user.email", "ci@example.com")
        self._git(repo, "config", "user.name", "CI")
        (repo / "README.md").write_text("hello\n", encoding="utf-8")
        self._git(repo, "add", ".")
        self._git(repo, "commit", "-m", "single commit")

        result, _ = detector.detect_sensitive_classification("pull_request", repo_root=str(repo))
        self.assertTrue(result["sensitive"])
        self.assertEqual(result["sensitive_categories"], ["diff_unavailable"])
        self.assertFalse(result["automerge_eligible"])

    def test_depth_2_clone_emits_sensitive_outputs_for_sensitive_and_non_sensitive_prs(self) -> None:
        cases = (
            ("core/src/main/kotlin/app/linkpoint/core/ViewerSession.kt", "true", "core_protocol", "false"),
            ("app/src/main/kotlin/app/linkpoint/viewer/world/WorldRenderer.kt", "true", "filament_rendering", "false"),
            ("app/src/main/kotlin/app/linkpoint/viewer/update/UpdateSigner.kt", "true", "security", "false"),
            ("app/src/main/kotlin/app/linkpoint/viewer/ui/Hud.kt", "false", "", "true"),
        )
        for rel_path, expected_sensitive, expected_categories, expected_automerge in cases:
            with self.subTest(rel_path=rel_path):
                shallow = self._create_shallow_pr_merge_repo({rel_path: "// changed\n"})
                out_file = shallow / "github_output.txt"
                rc = detector.main([
                    "--event",
                    "pull_request",
                    "--repo-root",
                    str(shallow),
                    "--github-output",
                    str(out_file),
                ])
                self.assertEqual(rc, 0)
                outputs = dict(line.split("=", 1) for line in out_file.read_text(encoding="utf-8").splitlines())
                self.assertEqual(outputs["sensitive"], expected_sensitive)
                self.assertEqual(outputs["sensitive_categories"], expected_categories)
                self.assertEqual(outputs["automerge_eligible"], expected_automerge)


class SensitivePathClassificationTest(unittest.TestCase):
    def test_core_protocol_paths(self) -> None:
        paths = [
            "core/src/main/kotlin/app/linkpoint/core/net/UdpCircuit.kt",
            "core/src/main/kotlin/app/linkpoint/core/login/LoginClient.kt",
            "core/src/main/kotlin/app/linkpoint/core/sim/RegionSession.kt",
            "core/src/main/kotlin/app/linkpoint/core/voice/VoiceController.kt",
            "core/src/main/kotlin/app/linkpoint/core/inventory/InventoryStore.kt",
            "core/src/main/kotlin/app/linkpoint/core/appearance/AppearanceBaker.kt",
            "core/src/main/kotlin/app/linkpoint/core/ViewerSession.kt",
        ]
        for path in paths:
            with self.subTest(path=path):
                result = detector.classify_sensitive_paths([path])
                self.assertTrue(result["sensitive"])
                self.assertIn("core_protocol", result["sensitive_categories"])
                self.assertFalse(result["automerge_eligible"])

    def test_filament_rendering_paths(self) -> None:
        paths = [
            "app/src/main/kotlin/app/linkpoint/viewer/world/WorldRenderer.kt",
            "materials/prim_lit.mat",
            "app/src/main/assets/materials/prim_lit.filamat",
            "app/src/main/cpp/j2k_decoder.cpp",
        ]
        for path in paths:
            with self.subTest(path=path):
                result = detector.classify_sensitive_paths([path])
                self.assertTrue(result["sensitive"])
                self.assertEqual(result["sensitive_categories"], ["filament_rendering"])
                self.assertFalse(result["automerge_eligible"])

    def test_security_paths(self) -> None:
        paths = [
            "app/src/main/kotlin/app/linkpoint/viewer/security/KeyGuard.kt",
            ".github/workflows/ci.yml",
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
            "core/src/main/kotlin/app/linkpoint/core/net/EndpointPolicy.kt",
            "app/src/main/kotlin/app/linkpoint/viewer/diagnostics/AutoBugReporter.kt",
            "app/src/main/kotlin/app/linkpoint/viewer/update/UpdateSigner.kt",
            "app/src/main/kotlin/app/linkpoint/viewer/update/UpdateChecker.kt",
            "app/src/main/kotlin/app/linkpoint/viewer/update/UpdateInstaller.kt",
            "app/src/main/kotlin/app/linkpoint/viewer/net/ParcelMediaHttpGuard.kt",
            "core/src/main/kotlin/app/linkpoint/core/login/AccountKey.kt",
            "core/src/main/kotlin/app/linkpoint/core/mcp/McpLocalServer.kt",
            "app/src/main/kotlin/app/linkpoint/viewer/McpBridgeService.kt",
        ]
        for path in paths:
            with self.subTest(path=path):
                result = detector.classify_sensitive_paths([path])
                self.assertTrue(result["sensitive"])
                self.assertIn("security", result["sensitive_categories"])
                self.assertFalse(result["automerge_eligible"])

    def test_multi_category_overlap_and_combined_pr(self) -> None:
        overlap = detector.classify_sensitive_paths(["core/src/main/kotlin/app/linkpoint/core/net/EndpointPolicy.kt"])
        self.assertTrue(overlap["sensitive"])
        self.assertEqual(overlap["sensitive_categories"], ["core_protocol", "security"])
        self.assertFalse(overlap["automerge_eligible"])

        combined = detector.classify_sensitive_paths([
            "core/src/main/kotlin/app/linkpoint/core/ViewerSession.kt",
            "app/src/main/kotlin/app/linkpoint/viewer/world/WorldRenderer.kt",
            "app/src/main/kotlin/app/linkpoint/viewer/update/UpdateSigner.kt",
        ])
        self.assertTrue(combined["sensitive"])
        self.assertEqual(combined["sensitive_categories"], ["core_protocol", "filament_rendering", "security"])
        self.assertFalse(combined["automerge_eligible"])

    def test_non_sensitive_paths_are_automerge_eligible(self) -> None:
        non_sensitive_sets = [
            ["README.md", "docs/AUTO-PUBLISH.md"],
            ["app/src/main/kotlin/app/linkpoint/viewer/ui/Hud.kt"],
            ["app/src/test/kotlin/app/linkpoint/viewer/UiTest.kt"],
            ["mockgrid/src/main/kotlin/MockGridMain.kt"],
            ["app/src/main/res/values/strings.xml"],
        ]
        for paths in non_sensitive_sets:
            with self.subTest(paths=paths):
                result = detector.classify_sensitive_paths(paths)
                self.assertFalse(result["sensitive"])
                self.assertEqual(result["sensitive_categories"], [])
                self.assertTrue(result["automerge_eligible"])

    def test_fail_closed_on_missing_diff_or_invalid_policy(self) -> None:
        missing_diff = detector.classify_sensitive_paths(None)
        self.assertTrue(missing_diff["sensitive"])
        self.assertEqual(missing_diff["sensitive_categories"], ["diff_unavailable"])
        self.assertFalse(missing_diff["automerge_eligible"])

        empty_diff = detector.classify_sensitive_paths([])
        self.assertTrue(empty_diff["sensitive"])
        self.assertEqual(empty_diff["sensitive_categories"], ["diff_unavailable"])
        self.assertFalse(empty_diff["automerge_eligible"])

        bad_policy = detector.classify_sensitive_paths(
            ["README.md"],
            policy_path="/nonexistent/sensitive-paths.json",
        )
        self.assertTrue(bad_policy["sensitive"])
        self.assertEqual(bad_policy["sensitive_categories"], ["policy_unavailable"])
        self.assertFalse(bad_policy["automerge_eligible"])

    def test_path_matches_pattern_recursive_directory_and_segment_glob_semantics(self) -> None:
        # Recursive directory patterns like **/security/ must match at root and nested depths
        self.assertTrue(detector.path_matches_pattern("security/KeyGuard.kt", "**/security/"))
        self.assertTrue(detector.path_matches_pattern("app/src/main/kotlin/security/KeyGuard.kt", "**/security/"))
        self.assertTrue(detector.path_matches_pattern("app/security/nested/Sub.kt", "**/security/"))
        self.assertFalse(detector.path_matches_pattern("app/my_security/KeyGuard.kt", "**/security/"))
        self.assertFalse(detector.path_matches_pattern("app/security_extra/KeyGuard.kt", "**/security/"))
        self.assertFalse(detector.path_matches_pattern("app/security", "**/security/"))

        # Single wildcard * must not cross '/'
        self.assertTrue(detector.path_matches_pattern("McpBridge.kt", "**/Mcp*.kt"))
        self.assertTrue(detector.path_matches_pattern("app/src/main/kotlin/McpBridgeService.kt", "**/Mcp*.kt"))
        self.assertFalse(detector.path_matches_pattern("app/Mcp/Sub.kt", "**/Mcp*.kt"))
        self.assertFalse(detector.path_matches_pattern("app/McpDir/sub/File.kt", "**/Mcp*.kt"))

        self.assertTrue(detector.path_matches_pattern("app/src/a/Foo.kt", "app/src/*/Foo.kt"))
        self.assertFalse(detector.path_matches_pattern("app/src/a/b/Foo.kt", "app/src/*/Foo.kt"))

        self.assertTrue(detector.path_matches_pattern("app/foo/security/Bar.kt", "app/*/security/"))
        self.assertFalse(detector.path_matches_pattern("app/foo/bar/security/Bar.kt", "app/*/security/"))

        # Mid-pattern /**/ matches zero or more directories
        self.assertTrue(detector.path_matches_pattern("a/b.kt", "a/**/b.kt"))
        self.assertTrue(detector.path_matches_pattern("a/x/b.kt", "a/**/b.kt"))
        self.assertTrue(detector.path_matches_pattern("a/x/y/b.kt", "a/**/b.kt"))
        self.assertFalse(detector.path_matches_pattern("a/xb.kt", "a/**/b.kt"))

        # Single-character ? must not cross '/'
        self.assertTrue(detector.path_matches_pattern("app/a.kt", "app/?.kt"))
        self.assertFalse(detector.path_matches_pattern("app/a/b.kt", "app/a?.kt"))


class SensitivePathGateTest(unittest.TestCase):
    def _write_policy(self, payload: dict[str, object]) -> Path:
        tmpdir = Path(self.enterContext(tempfile.TemporaryDirectory()))
        policy_file = tmpdir / "sensitive-paths.json"
        policy_file.write_text(json.dumps(payload), encoding="utf-8")
        return policy_file

    def test_non_sensitive_passes_immediately(self) -> None:
        passed, msg = detector.evaluate_sensitive_gate(event_name="pull_request", sensitive=False)
        self.assertTrue(passed)
        self.assertIn("automerge_eligible=true", msg)

    def test_merge_group_passes_after_ruleset_enforcement(self) -> None:
        passed, msg = detector.evaluate_sensitive_gate(
            event_name="merge_group",
            sensitive=True,
            sensitive_categories="core_protocol",
        )
        self.assertTrue(passed)
        self.assertIn("merge_group", msg)

    def test_pull_request_sensitive_requires_current_head_approval(self) -> None:
        head_sha = "abc123"
        passed, msg = detector.evaluate_sensitive_gate(
            event_name="pull_request",
            sensitive=True,
            sensitive_categories="security",
            repo="Kaleaon/Linkpoint-Android",
            pr_number="42",
            head_sha=head_sha,
            reviews_fetcher=lambda _r, _p, _t: [],
        )
        self.assertFalse(passed)
        self.assertIn("blocked merge", msg)

        stale_passed, _ = detector.evaluate_sensitive_gate(
            event_name="pull_request",
            sensitive=True,
            sensitive_categories="security",
            repo="Kaleaon/Linkpoint-Android",
            pr_number="42",
            head_sha=head_sha,
            reviews_fetcher=lambda _r, _p, _t: [
                {"state": "APPROVED", "commit_id": "old999", "user": {"login": "Kaleaon"}},
            ],
        )
        self.assertFalse(stale_passed)

        approved_passed, approved_msg = detector.evaluate_sensitive_gate(
            event_name="pull_request",
            sensitive=True,
            sensitive_categories="security",
            repo="Kaleaon/Linkpoint-Android",
            pr_number="42",
            head_sha=head_sha,
            reviews_fetcher=lambda _r, _p, _t: [
                {"state": "APPROVED", "commit_id": head_sha, "user": {"login": "Kaleaon"}},
                {"state": "COMMENTED", "commit_id": head_sha, "user": {"login": "Kaleaon"}},
            ],
        )
        self.assertTrue(approved_passed)
        self.assertIn("Kaleaon", approved_msg)

        revoked_passed, _ = detector.evaluate_sensitive_gate(
            event_name="pull_request",
            sensitive=True,
            sensitive_categories="security",
            repo="Kaleaon/Linkpoint-Android",
            pr_number="42",
            head_sha=head_sha,
            reviews_fetcher=lambda _r, _p, _t: [
                {"state": "APPROVED", "commit_id": head_sha, "user": {"login": "Kaleaon"}},
                {"state": "CHANGES_REQUESTED", "commit_id": head_sha, "user": {"login": "Kaleaon"}},
            ],
        )
        self.assertFalse(revoked_passed)

    def test_pull_request_sensitive_fails_closed_when_head_sha_missing(self) -> None:
        for missing_sha in ("", "   "):
            with self.subTest(head_sha=missing_sha):
                passed, msg = detector.evaluate_sensitive_gate(
                    event_name="pull_request",
                    sensitive=True,
                    sensitive_categories="security",
                    repo="Kaleaon/Linkpoint-Android",
                    pr_number="42",
                    head_sha=missing_sha,
                    reviews_fetcher=lambda _r, _p, _t: [
                        {"state": "APPROVED", "commit_id": "old999", "user": {"login": "Kaleaon"}},
                    ],
                )
                self.assertFalse(passed)
                self.assertIn("head commit SHA", msg)

    def test_pull_request_sensitive_requires_authorized_owners_for_every_category(self) -> None:
        policy_file = self._write_policy({
            "version": 1,
            "default_owners": ["@DefaultOwner"],
            "categories": {
                "core_protocol": {"owners": ["@Alice"], "paths": ["core/"]},
                "filament_rendering": {"owners": ["@Bob", "@Carol"], "paths": ["materials/"]},
                "security": {"owners": ["@SecLead"], "paths": ["tools/ci/"]},
            },
        })
        head_sha = "deadbeef"

        # Non-owner approval on current head must not pass
        non_owner_passed, _ = detector.evaluate_sensitive_gate(
            event_name="pull_request",
            sensitive=True,
            sensitive_categories="security",
            repo="Kaleaon/Linkpoint-Android",
            pr_number="42",
            head_sha=head_sha,
            policy_path=policy_file,
            reviews_fetcher=lambda _r, _p, _t: [
                {"state": "APPROVED", "commit_id": head_sha, "user": {"login": "random-contributor"}},
            ],
        )
        self.assertFalse(non_owner_passed)

        # Case-insensitive owner match passes
        ci_passed, ci_msg = detector.evaluate_sensitive_gate(
            event_name="pull_request",
            sensitive=True,
            sensitive_categories="security",
            repo="Kaleaon/Linkpoint-Android",
            pr_number="42",
            head_sha=head_sha,
            policy_path=policy_file,
            reviews_fetcher=lambda _r, _p, _t: [
                {"state": "APPROVED", "commit_id": head_sha, "user": {"login": "seclead"}},
            ],
        )
        self.assertTrue(ci_passed, ci_msg)

        # Multi-category requires approval from an authorized owner of EVERY matched category
        partial_passed, partial_msg = detector.evaluate_sensitive_gate(
            event_name="pull_request",
            sensitive=True,
            sensitive_categories="core_protocol,security",
            repo="Kaleaon/Linkpoint-Android",
            pr_number="42",
            head_sha=head_sha,
            policy_path=policy_file,
            reviews_fetcher=lambda _r, _p, _t: [
                {"state": "APPROVED", "commit_id": head_sha, "user": {"login": "Alice"}},
            ],
        )
        self.assertFalse(partial_passed)
        self.assertIn("security", partial_msg)

        all_covered_passed, all_covered_msg = detector.evaluate_sensitive_gate(
            event_name="pull_request",
            sensitive=True,
            sensitive_categories="core_protocol,security",
            repo="Kaleaon/Linkpoint-Android",
            pr_number="42",
            head_sha=head_sha,
            policy_path=policy_file,
            reviews_fetcher=lambda _r, _p, _t: [
                {"state": "APPROVED", "commit_id": head_sha, "user": {"login": "alice"}},
                {"state": "APPROVED", "commit_id": head_sha, "user": {"login": "SECLEAD"}},
            ],
        )
        self.assertTrue(all_covered_passed, all_covered_msg)

        # Any authorized owner with latest state CHANGES_REQUESTED blocks merge even if another owner approved
        changes_req_passed, changes_req_msg = detector.evaluate_sensitive_gate(
            event_name="pull_request",
            sensitive=True,
            sensitive_categories="filament_rendering",
            repo="Kaleaon/Linkpoint-Android",
            pr_number="42",
            head_sha=head_sha,
            policy_path=policy_file,
            reviews_fetcher=lambda _r, _p, _t: [
                {"state": "APPROVED", "commit_id": head_sha, "user": {"login": "Bob"}},
                {"state": "CHANGES_REQUESTED", "commit_id": "older123", "user": {"login": "carol"}},
            ],
        )
        self.assertFalse(changes_req_passed)
        self.assertIn("requested changes", changes_req_msg)

        # Fallback to default_owners for diff_unavailable, policy_unavailable, or unspecified categories
        for fallback_cat in ("diff_unavailable", "policy_unavailable", "", "unknown_cat"):
            with self.subTest(category=fallback_cat):
                wrong_owner, _ = detector.evaluate_sensitive_gate(
                    event_name="pull_request",
                    sensitive=True,
                    sensitive_categories=fallback_cat,
                    repo="Kaleaon/Linkpoint-Android",
                    pr_number="42",
                    head_sha=head_sha,
                    policy_path=policy_file,
                    reviews_fetcher=lambda _r, _p, _t: [
                        {"state": "APPROVED", "commit_id": head_sha, "user": {"login": "Alice"}},
                    ],
                )
                self.assertFalse(wrong_owner)

                right_owner, _ = detector.evaluate_sensitive_gate(
                    event_name="pull_request",
                    sensitive=True,
                    sensitive_categories=fallback_cat,
                    repo="Kaleaon/Linkpoint-Android",
                    pr_number="42",
                    head_sha=head_sha,
                    policy_path=policy_file,
                    reviews_fetcher=lambda _r, _p, _t: [
                        {"state": "APPROVED", "commit_id": head_sha, "user": {"login": "defaultowner"}},
                    ],
                )
                self.assertTrue(right_owner)

    def test_pull_request_sensitive_fails_closed_on_policy_load_error(self) -> None:
        passed, msg = detector.evaluate_sensitive_gate(
            event_name="pull_request",
            sensitive=True,
            sensitive_categories="security",
            repo="Kaleaon/Linkpoint-Android",
            pr_number="42",
            head_sha="abc123",
            policy_path="/nonexistent/sensitive-paths.json",
            reviews_fetcher=lambda _r, _p, _t: [
                {"state": "APPROVED", "commit_id": "abc123", "user": {"login": "Kaleaon"}},
            ],
        )
        self.assertFalse(passed)
        self.assertIn("failed closed", msg)

    def test_pull_request_sensitive_fails_closed_on_api_error(self) -> None:
        def _boom(_r: str, _p: str, _t: str | None) -> list[dict[str, object]]:
            raise RuntimeError("network error")

        passed, msg = detector.evaluate_sensitive_gate(
            event_name="pull_request",
            sensitive=True,
            sensitive_categories="filament_rendering",
            repo="Kaleaon/Linkpoint-Android",
            pr_number="42",
            head_sha="abc123",
            reviews_fetcher=_boom,
        )
        self.assertFalse(passed)
        self.assertIn("failed closed", msg)

    def test_reusable_verify_sensitive_path_gate_fails_closed_on_non_false_output(self) -> None:
        workflow_path = Path(__file__).resolve().parents[2] / ".github/workflows/reusable-verify.yml"
        workflow_text = workflow_path.read_text(encoding="utf-8")
        self.assertIn("if: needs.preflight.outputs.sensitive == 'false'", workflow_text)
        self.assertIn(
            "if: needs.preflight.outputs.sensitive != 'false' && github.event_name == 'pull_request'",
            workflow_text,
        )
        self.assertNotIn("needs.preflight.outputs.sensitive != 'true'", workflow_text)


if __name__ == "__main__":
    unittest.main()
