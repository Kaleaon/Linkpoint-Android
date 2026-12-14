#!/usr/bin/env python3
"""Unit tests for tools/ci/detect_ci_changes.py."""

from __future__ import annotations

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

    def test_app_proguard_triggers_app_and_release_build_without_instrumentation(self) -> None:
        flags = detector.classify_changed_files(["app/proguard-rules.pro"])
        self.assertTrue(flags["app"])
        self.assertTrue(flags["app_build"])
        self.assertFalse(flags["app_instrumentation"])
        self.assertFalse(flags["jvm_gradle"])
        self.assertFalse(flags["filament_matc"])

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
        self.assertTrue(all(value == "false" for value in outputs.values()), outputs)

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


if __name__ == "__main__":
    unittest.main()
