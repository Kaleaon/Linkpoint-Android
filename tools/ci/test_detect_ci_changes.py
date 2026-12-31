#!/usr/bin/env python3
"""Unit tests for tools/ci/detect_ci_changes.py."""

from __future__ import annotations

import contextlib
import http.server
import io
import json
import os
import re
import subprocess
import sys
import tempfile
import textwrap
import threading
import unittest
from collections.abc import Iterable
from pathlib import Path
from unittest import mock

sys.path.insert(0, str(Path(__file__).resolve().parent))
from canonical_workload_matrix import load_canonical_workload_tier_ids  # noqa: E402
import detect_ci_changes as detector  # noqa: E402
from export_sync_branches import REQUIRED_IMPORT_BUILD_FILES  # noqa: E402


class ClassifyChangedFilesTest(unittest.TestCase):
    def test_empty_list_skips_all_jobs(self) -> None:
        self.assertEqual(detector.classify_changed_files([]), detector.ALL_FALSE_FLAGS)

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
                "ci_helpers": True,
                "firestore_rules": False,
                "spotless": False,
                "spotless_full": False,
                "android_spotless": False,
                "core": False,
                "mockgrid": False,
                "jvm_gradle": False,
                "jvm_tests": False,
                "app": False,
                "wear": False,
                "filament_matc": False,
                "app_build": False,
                "app_instrumentation": False,
                "import_build": False,
                "benchmarks": False,
                "opensim": True,
            },
        )

    def test_reusable_opensim_workflow_triggers_opensim_and_ci_helpers_only(self) -> None:
        flags = detector.classify_changed_files([".github/workflows/reusable-opensim-live.yml"])
        self.assertEqual(
            flags,
            {
                "code": True,
                "ci_helpers": True,
                "firestore_rules": False,
                "spotless": False,
                "spotless_full": False,
                "android_spotless": False,
                "core": False,
                "mockgrid": False,
                "jvm_gradle": False,
                "jvm_tests": False,
                "app": False,
                "wear": False,
                "filament_matc": False,
                "app_build": False,
                "app_instrumentation": False,
                "import_build": False,
                "benchmarks": False,
                "opensim": True,
            },
        )

    def test_test_vectors_triggers_core_only(self) -> None:
        flags = detector.classify_changed_files(["test-vectors/protocol/master_message_template_vectors.json"])
        self.assertEqual(
            flags,
            {
                "code": True,
                "ci_helpers": False,
                "firestore_rules": False,
                "spotless": False,
                "spotless_full": False,
                "android_spotless": False,
                "core": True,
                "mockgrid": False,
                "jvm_gradle": True,
                "jvm_tests": True,
                "app": False,
                "wear": False,
                "filament_matc": False,
                "app_build": False,
                "app_instrumentation": False,
                "import_build": False,
                "benchmarks": True,
                "opensim": False,
            },
        )

    def test_report_junit_sets_code_and_opensim_only(self) -> None:
        flags = detector.classify_changed_files(["tools/ci/report_junit.py"])
        self.assertEqual(
            flags,
            {
                "code": True,
                "ci_helpers": True,
                "firestore_rules": False,
                "spotless": False,
                "spotless_full": False,
                "android_spotless": False,
                "core": False,
                "mockgrid": False,
                "jvm_gradle": False,
                "jvm_tests": False,
                "app": False,
                "wear": False,
                "filament_matc": False,
                "app_build": False,
                "app_instrumentation": False,
                "import_build": False,
                "benchmarks": False,
                "opensim": True,
            },
        )

    def test_verify_apk_native_alignment_triggers_app_build(self) -> None:
        flags = detector.classify_changed_files(["tools/ci/verify_apk_native_alignment.py"])
        self.assertTrue(flags["code"])
        self.assertTrue(flags["app_build"])
        self.assertFalse(flags["app_instrumentation"])
        self.assertFalse(flags["opensim"])

    def test_opensim_flag_matches_expected_paths_only(self) -> None:
        opensim_paths = [
            "core/src/main/kotlin/app/linkpoint/core/ViewerSession.kt",
            "core/src/main/kotlin/app/linkpoint/core/TransportRecoveryCoordinator.kt",
            "core/src/main/kotlin/app/linkpoint/core/appearance/AppearanceManager.kt",
            "core/src/main/kotlin/app/linkpoint/core/audio/AudioEngine.kt",
            "core/src/main/kotlin/app/linkpoint/core/chat/ChatManager.kt",
            "core/src/main/kotlin/app/linkpoint/core/env/EnvironmentManager.kt",
            "core/src/main/kotlin/app/linkpoint/core/group/GroupManager.kt",
            "core/src/main/kotlin/app/linkpoint/core/image/ImageFetcher.kt",
            "core/src/main/kotlin/app/linkpoint/core/inventory/InventoryManager.kt",
            "core/src/main/kotlin/app/linkpoint/core/llsd/LlsdCodec.kt",
            "core/src/main/kotlin/app/linkpoint/core/login/LoginClient.kt",
            "core/src/main/kotlin/app/linkpoint/core/model/PrimData.kt",
            "core/src/main/kotlin/app/linkpoint/core/net/Circuit.kt",
            "core/src/main/kotlin/app/linkpoint/core/parcel/ParcelManager.kt",
            "core/src/main/kotlin/app/linkpoint/core/scene/SceneGraph.kt",
            "core/src/main/kotlin/app/linkpoint/core/sim/RegionSession.kt",
            "core/src/main/kotlin/app/linkpoint/core/terrain/TerrainPatchDecoder.kt",
            "core/src/main/kotlin/app/linkpoint/core/util/ByteBufferExt.kt",
            "core/src/main/kotlin/app/linkpoint/core/worlds/GridDirectory.kt",
            "core/src/liveTest/kotlin/app/linkpoint/core/OpenSimLiveTest.kt",
            "core/src/testFixtures/kotlin/app/linkpoint/core/FakeGrid.kt",
            "core/build.gradle.kts",
            "core/build.gradle",
            "mockgrid/src/main/kotlin/MockGridMain.kt",
            "tools/opensim/live.py",
            "tools/opensim/report_junit.py",
            "tools/ci/opensim_workload_baseline.json",
            "tools/ci/opensim_live_latency_baseline.json",
            "tools/ci/report_benchmarks.py",
            "tools/ci/report_junit.py",
            "tools/ci/detect_ci_changes.py",
            "gradle/libs.versions.toml",
            "gradlew",
            "build.gradle.kts",
            "settings.gradle.kts",
            "gradle.properties",
            ".github/workflows/opensim-live.yml",
            ".github/workflows/reusable-opensim-live.yml",
        ]
        for path in opensim_paths:
            with self.subTest(opensim_path=path):
                flags = detector.classify_changed_files([path])
                self.assertTrue(flags["opensim"], f"Expected opensim=True for {path}")

        non_opensim_paths = [
            "core/src/main/kotlin/app/linkpoint/core/mcp/McpServer.kt",
            "core/src/main/kotlin/app/linkpoint/core/voice/VoiceClient.kt",
            "core/src/main/kotlin/app/linkpoint/core/diagnostics/CrashReport.kt",
            "core/src/main/kotlin/app/linkpoint/core/cache/DiskCache.kt",
            "core/src/main/kotlin/app/linkpoint/core/tools/DumpTool.kt",
            "core/mcp/McpBridge.kt",
            "core/terrain/TerrainHeightmap.kt",
            "core/wear/src/main/kotlin/app/linkpoint/wear/WearSync.kt",
            "core/wear/build.gradle.kts",
            "core/src/test/kotlin/app/linkpoint/core/FooTest.kt",
            "core/src/test/resources/j2k/rev5.j2k",
            "core/src/benchmarkTest/kotlin/app/linkpoint/core/BenchmarkTest.kt",
            "app/src/main/kotlin/app/linkpoint/viewer/ui/Hud.kt",
            ".github/workflows/ci.yml",
            ".github/workflows/reusable-verify.yml",
            "tools/ci/benchmark_baseline.json",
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
                "ci_helpers": False,
                "firestore_rules": False,
                "spotless": True,
                "spotless_full": False,
                "android_spotless": False,
                "core": True,
                "mockgrid": False,
                "jvm_gradle": True,
                "jvm_tests": True,
                "app": False,
                "wear": False,
                "filament_matc": False,
                "app_build": False,
                "app_instrumentation": False,
                "import_build": False,
                "benchmarks": True,
                "opensim": False,
            },
        )

    def test_j2k_corpus_fixture_triggers_core_and_app_tests_without_mockgrid_or_release_build(self) -> None:
        flags = detector.classify_changed_files(["core/src/test/resources/j2k/rev5.j2k"])
        self.assertEqual(
            flags,
            {
                "code": True,
                "ci_helpers": False,
                "firestore_rules": False,
                "spotless": False,
                "spotless_full": False,
                "android_spotless": False,
                "core": True,
                "mockgrid": False,
                "jvm_gradle": True,
                "jvm_tests": True,
                "app": True,
                "wear": False,
                "filament_matc": False,
                "app_build": False,
                "app_instrumentation": False,
                "import_build": False,
                "benchmarks": True,
                "opensim": False,
            },
        )

    def test_protocol_test_vectors_trigger_core_without_spotless_mockgrid_or_app(self) -> None:
        flags = detector.classify_changed_files(["test-vectors/protocol/master_message_template_vectors.json"])
        self.assertEqual(
            flags,
            {
                "code": True,
                "ci_helpers": False,
                "firestore_rules": False,
                "spotless": False,
                "spotless_full": False,
                "android_spotless": False,
                "core": True,
                "mockgrid": False,
                "jvm_gradle": True,
                "jvm_tests": True,
                "app": False,
                "wear": False,
                "filament_matc": False,
                "app_build": False,
                "app_instrumentation": False,
                "import_build": False,
                "benchmarks": True,
                "opensim": False,
            },
        )

    def test_core_live_test_only_skips_mockgrid_and_app(self) -> None:
        flags = detector.classify_changed_files(["core/src/liveTest/kotlin/app/linkpoint/core/OpenSimLiveTest.kt"])
        self.assertTrue(flags["core"])
        self.assertTrue(flags["spotless"])
        self.assertTrue(flags["opensim"])
        self.assertFalse(flags["mockgrid"])
        self.assertFalse(flags["app"])
        self.assertFalse(flags["wear"])
        self.assertFalse(flags["filament_matc"])
        self.assertFalse(flags["app_build"])
        self.assertFalse(flags["app_instrumentation"])

    def test_routine_non_runtime_core_main_triggers_core_mockgrid_app_and_app_build_without_matc_or_instrumentation(self) -> None:
        flags = detector.classify_changed_files(["core/src/main/kotlin/app/linkpoint/core/group/GroupManager.kt"])
        self.assertEqual(
            flags,
            {
                "code": True,
                "ci_helpers": False,
                "firestore_rules": False,
                "spotless": True,
                "spotless_full": False,
                "android_spotless": False,
                "core": True,
                "mockgrid": True,
                "jvm_gradle": True,
                "jvm_tests": True,
                "app": True,
                "wear": True,
                "filament_matc": False,
                "app_build": True,
                "app_instrumentation": False,
                "import_build": True,
                "benchmarks": True,
                "opensim": True,
            },
        )

    def test_core_mcp_schema_triggers_dependent_modules_and_import_build(self) -> None:
        for path in (
            "core/src/mcpSchema/kotlin/app/linkpoint/core/mcp/McpProtocol.kt",
            "core/src/mcpSchema/kotlin/app/linkpoint/core/mcp/McpAppFunctionsSchema.kt",
        ):
            with self.subTest(mcp_schema_path=path):
                flags = detector.classify_changed_files([path])
                self.assertEqual(
                    flags,
                    {
                        "code": True,
                        "ci_helpers": False,
                        "firestore_rules": False,
                        "spotless": True,
                        "spotless_full": False,
                        "android_spotless": False,
                        "core": True,
                        "mockgrid": True,
                        "jvm_gradle": True,
                        "jvm_tests": True,
                        "app": True,
                        "wear": False,
                        "filament_matc": False,
                        "app_build": True,
                        "app_instrumentation": False,
                        "import_build": True,
                        "benchmarks": True,
                        "opensim": False,
                    },
                )

    def test_top_level_and_runtime_core_packages_trigger_app_instrumentation(self) -> None:
        core_runtime_paths = (
            "core/src/main/kotlin/app/linkpoint/core/ViewerSession.kt",
            "core/src/main/kotlin/app/linkpoint/core/RegionHandoffCoordinator.kt",
            "core/src/main/kotlin/app/linkpoint/core/MemoryTrimTier.kt",
            "core/src/main/kotlin/app/linkpoint/core/appearance/AppearanceManager.kt",
            "core/src/main/kotlin/app/linkpoint/core/audio/AudioEngine.kt",
            "core/src/main/kotlin/app/linkpoint/core/cache/DiskCache.kt",
            "core/src/main/kotlin/app/linkpoint/core/chat/ChatManager.kt",
            "core/src/main/kotlin/app/linkpoint/core/env/EnvironmentManager.kt",
            "core/src/main/kotlin/app/linkpoint/core/image/ImageFetcher.kt",
            "core/src/main/kotlin/app/linkpoint/core/inventory/InventoryManager.kt",
            "core/src/main/kotlin/app/linkpoint/core/llsd/Llsd.kt",
            "core/src/main/kotlin/app/linkpoint/core/llsd/LlsdBinary.kt",
            "core/src/main/kotlin/app/linkpoint/core/llsd/LlsdCodec.kt",
            "core/src/main/kotlin/app/linkpoint/core/login/Login.kt",
            "core/src/main/kotlin/app/linkpoint/core/login/LoginClient.kt",
            "core/src/main/kotlin/app/linkpoint/core/login/XmlRpc.kt",
            "core/src/main/kotlin/app/linkpoint/core/model/Models.kt",
            "core/src/main/kotlin/app/linkpoint/core/model/PrimData.kt",
            "core/src/main/kotlin/app/linkpoint/core/net/Circuit.kt",
            "core/src/main/kotlin/app/linkpoint/core/parcel/ParcelManager.kt",
            "core/src/main/kotlin/app/linkpoint/core/scene/SceneGraph.kt",
            "core/src/main/kotlin/app/linkpoint/core/sim/RegionSession.kt",
            "core/src/main/kotlin/app/linkpoint/core/terrain/TerrainPatchDecoder.kt",
            "core/src/main/kotlin/app/linkpoint/core/tools/DumpTool.kt",
            "core/src/main/kotlin/app/linkpoint/core/tools/MapTiles.kt",
            "core/src/main/kotlin/app/linkpoint/core/util/ByteBufferExt.kt",
            "core/src/main/kotlin/app/linkpoint/core/util/Protocol.kt",
            "core/src/main/kotlin/app/linkpoint/core/voice/VoiceClient.kt",
        )
        for path in core_runtime_paths:
            with self.subTest(core_runtime_path=path):
                flags = detector.classify_changed_files([path])
                self.assertTrue(flags["core"], flags)
                self.assertTrue(flags["app"], flags)
                self.assertTrue(flags["app_build"], flags)
                self.assertTrue(flags["app_instrumentation"], flags)
                self.assertFalse(flags["filament_matc"], flags)

        non_runtime_core_paths = (
            "core/src/main/kotlin/app/linkpoint/core/group/GroupManager.kt",
            "core/src/main/kotlin/app/linkpoint/core/mcp/McpServer.kt",
            "core/src/main/kotlin/app/linkpoint/core/worlds/GridDirectory.kt",
        )
        for path in non_runtime_core_paths:
            with self.subTest(non_runtime_core_path=path):
                flags = detector.classify_changed_files([path])
                self.assertTrue(flags["core"], flags)
                self.assertTrue(flags["app"], flags)
                self.assertFalse(flags["app_instrumentation"], flags)

    def test_android_test_referenced_core_main_paths_trigger_instrumentation(self) -> None:
        core_instrumentation_paths = (
            "core/src/main/kotlin/app/linkpoint/core/DeviceTier.kt",
            "core/src/main/kotlin/app/linkpoint/core/diagnostics/SceneDiagnostics.kt",
            "core/src/main/kotlin/app/linkpoint/core/image/J2kDecoder.kt",
            "core/src/main/kotlin/app/linkpoint/core/image/J2kEncoder.kt",
            "core/src/main/kotlin/app/linkpoint/core/image/J2kEntropy.kt",
            "core/src/main/kotlin/app/linkpoint/core/image/TextureCompression.kt",
            "core/src/main/kotlin/app/linkpoint/core/scene/AvatarBodyMesh.kt",
            "core/src/main/kotlin/app/linkpoint/core/voice/VoiceProcessingSettings.kt",
        )
        for path in core_instrumentation_paths:
            with self.subTest(path=path):
                flags = detector.classify_changed_files([path])
                self.assertTrue(flags["core"], flags)
                self.assertTrue(flags["app"], flags)
                self.assertTrue(flags["app_build"], flags)
                self.assertTrue(flags["app_instrumentation"], flags)
                self.assertFalse(flags["ci_helpers"], flags)

    def test_ci_helpers_flag_matches_tools_ci_opensim_and_github_only(self) -> None:
        for path in (
            "tools/ci/check_pinned_actions.sh",
            "tools/opensim/live.py",
            ".github/workflows/pr-audit.yml",
            ".github/CODEOWNERS",
            ".githooks/pre-commit",
            ".githooks/pre-push",
            "gradle/verification-metadata.xml",
        ):
            with self.subTest(ci_helper_path=path):
                flags = detector.classify_changed_files([path])
                self.assertTrue(flags["ci_helpers"], flags)
                if path.startswith(".githooks/"):
                    self.assertFalse(flags["jvm_gradle"], flags)
        for path in (
            "app/src/main/kotlin/app/linkpoint/viewer/ui/Hud.kt",
            "core/src/main/kotlin/app/linkpoint/core/Protocol.kt",
            "mockgrid/src/main/kotlin/MockGridMain.kt",
            "docs/AUTO-PUBLISH.md",
        ):
            with self.subTest(non_ci_helper_path=path):
                flags = detector.classify_changed_files([path])
                self.assertFalse(flags["ci_helpers"], flags)

    def test_core_test_fixtures_triggers_core_mockgrid_app_wear_and_instrumentation_but_not_release_build(self) -> None:
        flags = detector.classify_changed_files(["core/src/testFixtures/kotlin/app/linkpoint/core/FakeGrid.kt"])
        self.assertTrue(flags["core"])
        self.assertTrue(flags["mockgrid"])
        self.assertTrue(flags["app"])
        self.assertTrue(flags["wear"])
        self.assertTrue(flags["opensim"])
        self.assertTrue(flags["app_instrumentation"])
        self.assertFalse(flags["app_build"])
        self.assertFalse(flags["filament_matc"])

    def test_canonical_workloads_manifest_triggers_dependent_ci_jobs(self) -> None:
        flags = detector.classify_changed_files(["tools/ci/canonical_workloads.json"])
        self.assertEqual(
            flags,
            {
                "code": True,
                "ci_helpers": True,
                "firestore_rules": False,
                "spotless": False,
                "spotless_full": False,
                "android_spotless": False,
                "core": True,
                "mockgrid": False,
                "jvm_gradle": True,
                "jvm_tests": True,
                "app": True,
                "wear": False,
                "filament_matc": False,
                "app_build": False,
                "app_instrumentation": True,
                "import_build": False,
                "benchmarks": True,
                "opensim": True,
            },
        )
        self.assertIsNotNone(detector.BENCHMARKS_RE.search("tools/ci/canonical_workloads.json"))

    def test_mockgrid_only_skips_core_and_app(self) -> None:
        flags = detector.classify_changed_files(["mockgrid/src/main/kotlin/MockGridMain.kt"])
        self.assertEqual(
            flags,
            {
                "code": True,
                "ci_helpers": False,
                "firestore_rules": False,
                "spotless": True,
                "spotless_full": False,
                "android_spotless": False,
                "core": False,
                "mockgrid": True,
                "jvm_gradle": True,
                "jvm_tests": True,
                "app": False,
                "wear": False,
                "filament_matc": False,
                "app_build": False,
                "app_instrumentation": False,
                "import_build": False,
                "benchmarks": False,
                "opensim": True,
            },
        )

    def test_app_test_only_runs_spotless_and_app_tests_but_skips_core_mockgrid_matc_release_build_and_instrumentation(self) -> None:
        flags = detector.classify_changed_files(["app/src/test/kotlin/app/linkpoint/viewer/UiTest.kt"])
        self.assertEqual(
            flags,
            {
                "code": True,
                "ci_helpers": False,
                "firestore_rules": False,
                "spotless": True,
                "spotless_full": False,
                "android_spotless": True,
                "core": False,
                "mockgrid": False,
                "jvm_gradle": True,
                "jvm_tests": False,
                "app": True,
                "wear": False,
                "filament_matc": False,
                "app_build": False,
                "app_instrumentation": False,
                "import_build": False,
                "benchmarks": True,
                "opensim": False,
            },
        )

    def test_app_cpp_test_only_runs_app_tests_and_skips_release_build_and_instrumentation(self) -> None:
        flags = detector.classify_changed_files(["app/src/test/cpp/linkpoint_texcomp_test.cpp"])
        self.assertEqual(
            flags,
            {
                "code": True,
                "ci_helpers": False,
                "firestore_rules": False,
                "spotless": False,
                "spotless_full": False,
                "android_spotless": False,
                "core": False,
                "mockgrid": False,
                "jvm_gradle": False,
                "jvm_tests": False,
                "app": True,
                "wear": False,
                "filament_matc": False,
                "app_build": False,
                "app_instrumentation": False,
                "import_build": False,
                "benchmarks": True,
                "opensim": False,
            },
        )

    def test_app_main_cpp_runs_app_tests_release_build_and_instrumentation(self) -> None:
        flags = detector.classify_changed_files(["app/src/main/cpp/linkpoint_texcomp.cpp"])
        self.assertEqual(
            flags,
            {
                "code": True,
                "ci_helpers": False,
                "firestore_rules": False,
                "spotless": False,
                "spotless_full": False,
                "android_spotless": False,
                "core": False,
                "mockgrid": False,
                "jvm_gradle": False,
                "jvm_tests": False,
                "app": True,
                "wear": False,
                "filament_matc": False,
                "app_build": True,
                "app_instrumentation": True,
                "import_build": True,
                "benchmarks": True,
                "opensim": False,
            },
        )

    def test_app_android_test_only_runs_spotless_app_and_instrumentation_but_skips_release_build(self) -> None:
        flags = detector.classify_changed_files(["app/src/androidTest/kotlin/app/linkpoint/viewer/JniInstrumentedTest.kt"])
        self.assertEqual(
            flags,
            {
                "code": True,
                "ci_helpers": False,
                "firestore_rules": False,
                "spotless": True,
                "spotless_full": False,
                "android_spotless": True,
                "core": False,
                "mockgrid": False,
                "jvm_gradle": True,
                "jvm_tests": False,
                "app": True,
                "wear": False,
                "filament_matc": False,
                "app_build": False,
                "app_instrumentation": True,
                "import_build": False,
                "benchmarks": True,
                "opensim": False,
            },
        )

    def test_app_main_ui_runs_spotless_app_tests_release_build_and_instrumentation_but_skips_core_mockgrid_and_matc(self) -> None:
        flags = detector.classify_changed_files(["app/src/main/kotlin/app/linkpoint/viewer/ui/Hud.kt"])
        self.assertEqual(
            flags,
            {
                "code": True,
                "ci_helpers": False,
                "firestore_rules": False,
                "spotless": True,
                "spotless_full": False,
                "android_spotless": True,
                "core": False,
                "mockgrid": False,
                "jvm_gradle": True,
                "jvm_tests": False,
                "app": True,
                "wear": False,
                "filament_matc": False,
                "app_build": True,
                "app_instrumentation": True,
                "import_build": True,
                "benchmarks": True,
                "opensim": False,
            },
        )

    def test_app_xml_resource_only_skips_jvm_gradle_matc_and_instrumentation_but_runs_app_and_release_build(self) -> None:
        flags = detector.classify_changed_files(["app/src/main/res/values/strings.xml"])
        self.assertEqual(
            flags,
            {
                "code": True,
                "ci_helpers": False,
                "firestore_rules": False,
                "spotless": False,
                "spotless_full": False,
                "android_spotless": False,
                "core": False,
                "mockgrid": False,
                "jvm_gradle": False,
                "jvm_tests": False,
                "app": True,
                "wear": False,
                "filament_matc": False,
                "app_build": True,
                "app_instrumentation": False,
                "import_build": True,
                "benchmarks": True,
                "opensim": False,
            },
        )

    def test_materials_triggers_app_matc_release_build_and_instrumentation_without_core_or_mockgrid(self) -> None:
        flags = detector.classify_changed_files(["materials/prim_lit.mat"])
        self.assertEqual(
            flags,
            {
                "code": True,
                "ci_helpers": False,
                "firestore_rules": False,
                "spotless": False,
                "spotless_full": False,
                "android_spotless": False,
                "core": False,
                "mockgrid": False,
                "jvm_gradle": False,
                "jvm_tests": False,
                "app": True,
                "wear": False,
                "filament_matc": True,
                "app_build": True,
                "app_instrumentation": True,
                "import_build": True,
                "benchmarks": True,
                "opensim": False,
            },
        )

    def test_untracked_filamat_asset_path_no_longer_triggers_matc_flag(self) -> None:
        flags = detector.classify_changed_files(["app/src/main/assets/materials/prim_lit.filamat"])
        self.assertTrue(flags["app"])
        self.assertFalse(flags["filament_matc"])
        self.assertTrue(flags["app_build"])
        self.assertFalse(flags["app_instrumentation"])

    def test_material_compiler_tooling_triggers_app_matc_build_and_instrumentation(self) -> None:
        for path in (
            "tools/compile_materials.sh",
            "tools/ci/setup_filament_matc.sh",
            "tools/ci/filament_matc.sha256",
        ):
            with self.subTest(path=path):
                flags = detector.classify_changed_files([path])
                self.assertTrue(flags["app"], flags)
                self.assertTrue(flags["filament_matc"], flags)
                self.assertTrue(flags["app_build"], flags)
                self.assertTrue(flags["import_build"], flags)
                self.assertTrue(flags["app_instrumentation"], flags)

    def test_expanded_core_and_app_rendering_cache_paths_trigger_instrumentation(self) -> None:
        core_paths = (
            "core/src/main/kotlin/app/linkpoint/core/scene/SceneGraph.kt",
            "core/src/main/kotlin/app/linkpoint/core/cache/AssetDiskCache.kt",
            "core/src/main/kotlin/app/linkpoint/core/net/Circuit.kt",
            "core/src/main/kotlin/app/linkpoint/core/appearance/AvatarAppearance.kt",
            "core/src/main/kotlin/app/linkpoint/core/terrain/TerrainPatchDecoder.kt",
            "core/src/main/kotlin/app/linkpoint/core/ViewerSession.kt",
            "core/src/main/kotlin/app/linkpoint/core/MemoryTrimTier.kt",
            "core/src/main/kotlin/app/linkpoint/core/BackgroundPowerProfile.kt",
        )
        for path in core_paths:
            with self.subTest(core_path=path):
                flags = detector.classify_changed_files([path])
                self.assertTrue(flags["core"], flags)
                self.assertTrue(flags["app"], flags)
                self.assertTrue(flags["app_build"], flags)
                self.assertTrue(flags["app_instrumentation"], flags)

        app_paths = (
            "app/src/main/kotlin/app/linkpoint/viewer/BoundedBitmapDecoder.kt",
            "app/src/main/kotlin/app/linkpoint/viewer/CacheOperationCoordinator.kt",
            "app/src/main/kotlin/app/linkpoint/viewer/ReactivePreloadingPolicy.kt",
            "app/src/main/kotlin/app/linkpoint/viewer/TerrainTileBitmapPipeline.kt",
            "app/src/main/kotlin/app/linkpoint/viewer/ViewerHostCacheMaintenance.kt",
            "app/src/main/kotlin/app/linkpoint/viewer/ViewerReconnect.kt",
            "app/src/main/kotlin/app/linkpoint/viewer/data/OfflineInventorySnapshotStore.kt",
            "app/src/main/kotlin/app/linkpoint/viewer/host/AppViewerHostBridge.kt",
            "viewer-host/src/main/kotlin/app/linkpoint/viewer/input/WorldInput.kt",
            "app/src/main/kotlin/app/linkpoint/viewer/mediaaudio/AppMediaAudioHostBridge.kt",
            "viewer-host/src/main/kotlin/app/linkpoint/viewer/net/OkHttpViewerHttp.kt",
            "viewer-host/src/main/kotlin/app/linkpoint/viewer/search/AppSearchIndexManager.kt",
            "viewer-host/src/main/kotlin/app/linkpoint/viewer/xr/OpenXrSessionManager.kt",
        )
        for path in app_paths:
            with self.subTest(app_path=path):
                flags = detector.classify_changed_files([path])
                self.assertTrue(flags["app"], flags)
                self.assertTrue(flags["app_build"], flags)
                self.assertTrue(flags["app_instrumentation"], flags)
                self.assertFalse(flags["core"], flags)
                self.assertFalse(flags["opensim"], flags)

        non_instrumentation_paths = (
            "docs/README.md",
            "README.md",
            "wear/src/main/kotlin/app/linkpoint/wear/MainActivity.kt",
            "wear/src/main/res/values/strings.xml",
            "app/src/main/res/values/strings.xml",
            "app/src/test/kotlin/app/linkpoint/viewer/ViewerHostTest.kt",
            "app/src/main/kotlin/app/linkpoint/viewer/data/ChatLogStore.kt",
            "core/src/test/kotlin/app/linkpoint/core/FooTest.kt",
            "core/src/main/kotlin/app/linkpoint/core/group/GroupManager.kt",
            "core/src/main/kotlin/app/linkpoint/core/mcp/McpServer.kt",
            "core/src/main/kotlin/app/linkpoint/core/worlds/GridDirectory.kt",
        )
        for path in non_instrumentation_paths:
            with self.subTest(non_instrumentation_path=path):
                flags = detector.classify_changed_files([path])
                self.assertFalse(flags["app_instrumentation"], flags)

    def test_strict_json_and_package_level_perf_routing(self) -> None:
        strict_flags = detector.classify_changed_files(["tools/ci/strict_json.py"])
        self.assertTrue(strict_flags["ci_helpers"], strict_flags)
        self.assertTrue(strict_flags["app_instrumentation"], strict_flags)
        self.assertTrue(strict_flags["benchmarks"], strict_flags)
        self.assertTrue(strict_flags["opensim"], strict_flags)

        baseline_common_flags = detector.classify_changed_files(["tools/ci/baseline_common.py"])
        self.assertTrue(baseline_common_flags["ci_helpers"], baseline_common_flags)
        self.assertTrue(baseline_common_flags["app_instrumentation"], baseline_common_flags)
        self.assertFalse(baseline_common_flags["benchmarks"], baseline_common_flags)
        self.assertFalse(baseline_common_flags["opensim"], baseline_common_flags)

        previously_omitted_and_future_paths = (
            "core/src/main/kotlin/app/linkpoint/core/diagnostics/LagMeterEvaluator.kt",
            "core/src/main/kotlin/app/linkpoint/core/diagnostics/MeshAssetDiagnostics.kt",
            "core/src/main/kotlin/app/linkpoint/core/diagnostics/FutureDiagnosticsProbe.kt",
            "app/src/main/kotlin/app/linkpoint/viewer/data/StreamingCacheController.kt",
            "app/src/main/kotlin/app/linkpoint/viewer/data/FutureAssetCacheController.kt",
            "viewer-host/src/main/kotlin/app/linkpoint/viewer/diagnostics/BugReportExporter.kt",
            "viewer-host/src/main/kotlin/app/linkpoint/viewer/diagnostics/FutureDiagnosticsExporter.kt",
            "app/src/main/kotlin/app/linkpoint/viewer/ui/DiagnosticsBreakdownPanels.kt",
            "app/src/main/kotlin/app/linkpoint/viewer/ui/GraphicsSettingsSection.kt",
            "app/src/main/kotlin/app/linkpoint/viewer/ui/OfflineBuildStudioViewport.kt",
            "app/src/main/kotlin/app/linkpoint/viewer/ui/MapInspectorTabsSection.kt",
            "app/src/main/kotlin/app/linkpoint/viewer/ui/FutureViewportPanel.kt",
        )
        for path in previously_omitted_and_future_paths:
            with self.subTest(path=path):
                flags = detector.classify_changed_files([path])
                self.assertTrue(flags["app_instrumentation"], flags)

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
            "app/src/main/kotlin/app/linkpoint/viewer/ViewerHost.kt",
            "app/src/main/kotlin/app/linkpoint/viewer/BackgroundNotificationManager.kt",
            "viewer-host/src/main/kotlin/app/linkpoint/viewer/notifications/ChatDirectReplyReceiver.kt",
            "viewer-host/src/main/kotlin/app/linkpoint/viewer/tiles/LinkpointQuickSettingsTiles.kt",
            "app/src/main/kotlin/app/linkpoint/viewer/widgets/PresenceGlanceWidget.kt",
            "media-audio/src/main/kotlin/app/linkpoint/viewer/voice/VoiceCallNotifications.kt",
            "app/src/main/kotlin/app/linkpoint/viewer/chat/MlKitChatTranslationEngine.kt",
            "app/src/main/kotlin/app/linkpoint/viewer/data/OfflineInventorySnapshotStore.kt",
            "viewer-host/src/main/kotlin/app/linkpoint/viewer/diagnostics/AutoBugReporter.kt",
            "app/src/main/kotlin/app/linkpoint/viewer/ui/LoginScreen.kt",
            "app/src/debug/res/xml/network_security_config.xml",
            "app/src/main/kotlin/app/linkpoint/viewer/world/NativeTextureCompressor.kt",
            "app/src/main/kotlin/app/linkpoint/viewer/world/NativeJ2kDecoder.kt",
            "app/src/main/kotlin/app/linkpoint/viewer/world/BoundedRenderCaches.kt",
            "app/src/main/kotlin/app/linkpoint/viewer/world/Geometry.kt",
            "app/src/main/kotlin/app/linkpoint/viewer/world/gles/GlesContextManager.kt",
            "app/src/main/kotlin/app/linkpoint/viewer/world/gles/GlesGeometryCache.kt",
            "app/src/main/kotlin/app/linkpoint/viewer/world/shared/SharedRenderResourcePool.kt",
            "media-audio/src/main/kotlin/app/linkpoint/viewer/voice/NativeVoiceApmBridge.kt",
            "media-audio/src/main/kotlin/app/linkpoint/viewer/voice/AndroidWebRtcVoiceEngine.kt",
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

    def test_current_viewer_host_and_relocated_sources_trigger_instrumentation(self) -> None:
        # Real source locations are additive to the historical app fixtures:
        # removed-path diffs and long-lived branches must still route verification.
        current_paths = (
            "app/src/main/kotlin/app/linkpoint/viewer/host/AppViewerHostBridge.kt",
            "app/src/main/kotlin/app/linkpoint/viewer/host/AppViewerHostResources.kt",
            "viewer-host/src/main/kotlin/app/linkpoint/viewer/host/ViewerHostBridge.kt",
            "viewer-host/src/main/kotlin/app/linkpoint/viewer/input/WorldInput.kt",
            "viewer-host/src/main/kotlin/app/linkpoint/viewer/net/OkHttpViewerHttp.kt",
            "viewer-host/src/main/kotlin/app/linkpoint/viewer/search/AppSearchIndexManager.kt",
            "viewer-host/src/main/kotlin/app/linkpoint/viewer/xr/OpenXrSessionManager.kt",
            "viewer-host/src/main/kotlin/app/linkpoint/viewer/diagnostics/BugReportExporter.kt",
            "viewer-host/src/main/kotlin/app/linkpoint/viewer/diagnostics/AutoBugReporter.kt",
            "viewer-host/src/main/kotlin/app/linkpoint/viewer/notifications/ChatDirectReplyReceiver.kt",
            "viewer-host/src/main/kotlin/app/linkpoint/viewer/tiles/LinkpointQuickSettingsTiles.kt",
            "media-audio/src/main/kotlin/app/linkpoint/viewer/voice/VoiceCallNotifications.kt",
            "media-audio/src/main/kotlin/app/linkpoint/viewer/voice/NativeVoiceApmBridge.kt",
            "media-audio/src/main/kotlin/app/linkpoint/viewer/voice/AndroidWebRtcVoiceEngine.kt",
            "viewer-data/src/main/kotlin/app/linkpoint/viewer/net/ParcelMediaHttpGuard.kt",
        )
        for path in current_paths:
            with self.subTest(path=path):
                self.assertTrue((Path(__file__).resolve().parents[2] / path).is_file(), path)
                flags = detector.classify_changed_files([path])
                self.assertTrue(flags["app"], flags)
                self.assertTrue(flags["app_build"], flags)
                self.assertTrue(flags["app_instrumentation"], flags)
                self.assertFalse(flags["core"], flags)
                self.assertFalse(flags["opensim"], flags)
        self.assertTrue(detector.classify_changed_files(
            ["viewer-host/src/main/kotlin/app/linkpoint/viewer/diagnostics/FutureDiagnosticsExporter.kt"]
        )["app_instrumentation"])

    def test_macrobenchmark_paths_trigger_app_instrumentation(self) -> None:
        refresh_workflows = (
            ".github/workflows/thermal-stability-baseline-refresh.yml",
            ".github/workflows/macrobenchmark-baseline-refresh.yml",
            ".github/workflows/baseline-profile-refresh.yml",
            ".github/workflows/pss-soak-baseline-refresh.yml",
            ".github/workflows/physical-device-lab.yml",
        )
        for path in (
            "macrobenchmark/build.gradle.kts",
            "macrobenchmark/src/main/kotlin/app/linkpoint/macrobenchmark/StartupBenchmark.kt",
            "macrobenchmark/src/main/kotlin/app/linkpoint/macrobenchmark/BaselineProfileGenerator.kt",
            "app/src/benchmark/res/xml/network_security_config.xml",
            "tools/ci/macrobenchmark_baseline.json",
            "tools/ci/macrobenchmark_baseline_physical.json",
            "tools/ci/device_baseline_ratchet.py",
            "tools/ci/device_baseline_ratchet.json",
            "tools/ci/pss_soak_baseline.json",
            "tools/ci/pss_soak_baseline_physical.json",
            "tools/ci/report_pss_soak.py",
            "tools/ci/thermal_stability_baseline.json",
            "tools/ci/thermal_stability_baseline_physical.json",
            "tools/ci/verify_thermal_stability_report.py",
            *refresh_workflows,
            "tools/ci/report_benchmarks.py",
        ):
            with self.subTest(path=path):
                flags = detector.classify_changed_files([path])
                self.assertTrue(flags["app_instrumentation"], flags)
                self.assertFalse(flags["core"], flags)
                self.assertFalse(flags["mockgrid"], flags)
                self.assertFalse(flags["import_build"], flags)
                if path in refresh_workflows:
                    self.assertTrue(flags["ci_helpers"], flags)
                    self.assertFalse(flags["benchmarks"], flags)

    def test_install_ccache_script_triggers_app_build_and_instrumentation_only(self) -> None:
        for path in ("tools/ci/install_ccache.sh", "tools/ci/ccache.sha256"):
            with self.subTest(path=path):
                flags = detector.classify_changed_files([path])
                self.assertEqual(
                    flags,
                    {
                        "code": True,
                        "ci_helpers": True,
                        "firestore_rules": False,
                        "spotless": False,
                        "spotless_full": False,
                        "android_spotless": False,
                        "core": False,
                        "mockgrid": False,
                        "jvm_gradle": False,
                        "jvm_tests": False,
                        "app": False,
                        "wear": False,
                        "filament_matc": False,
                        "app_build": True,
                        "app_instrumentation": True,
                        "import_build": True,
                        "benchmarks": False,
                        "opensim": False,
                    },
                )

    def test_gradle_cache_retention_init_script_triggers_shared_build_flags(self) -> None:
        flags = detector.classify_changed_files(["tools/ci/gradle-cache-retention.init.gradle.kts"])
        self.assertEqual(
            flags,
            {
                "code": True,
                "ci_helpers": True,
                "firestore_rules": False,
                "spotless": True,
                "spotless_full": False,
                "android_spotless": True,
                "core": True,
                "mockgrid": True,
                "jvm_gradle": True,
                "jvm_tests": True,
                "app": True,
                "wear": True,
                "filament_matc": False,
                "app_build": True,
                "app_instrumentation": True,
                "import_build": True,
                "benchmarks": True,
                "opensim": False,
            },
        )

    def test_world_renderer_and_core_viewport_ui_paths_trigger_app_instrumentation(self) -> None:
        for path in (
            "app/src/main/baseline-prof.txt",
            "app/src/main/kotlin/app/linkpoint/viewer/world/AvatarRenderer.kt",
            "app/src/main/kotlin/app/linkpoint/viewer/world/EnvironmentRenderer.kt",
            "app/src/main/kotlin/app/linkpoint/viewer/world/gles/GlesShaderLibrary.kt",
            "app/src/main/kotlin/app/linkpoint/viewer/world/shared/WorldRenderTelemetry.kt",
            "app/src/main/kotlin/app/linkpoint/viewer/ui/Root.kt",
            "app/src/main/kotlin/app/linkpoint/viewer/ui/WorldScreen.kt",
            "app/src/main/kotlin/app/linkpoint/viewer/ui/WorldHudCoordinator.kt",
        ):
            with self.subTest(path=path):
                flags = detector.classify_changed_files([path])
                self.assertTrue(flags["app"], flags)
                self.assertTrue(flags["app_build"], flags)
                self.assertTrue(flags["app_instrumentation"], flags)
                self.assertFalse(flags["core"], flags)
                self.assertFalse(flags["mockgrid"], flags)

    def test_world_test_fixtures_memory_soak_telemetry_triggers_app_and_instrumentation_without_app_build(self) -> None:
        flags = detector.classify_changed_files([
            "world/src/testFixtures/kotlin/app/linkpoint/viewer/MemorySoakTelemetry.kt",
        ])
        self.assertTrue(flags["app"], flags)
        self.assertTrue(flags["app_instrumentation"], flags)
        self.assertFalse(flags["app_build"], flags)

    def test_core_build_gradle_triggers_app_build_and_instrumentation(self) -> None:
        for path in ("core/build.gradle.kts", "core/build.gradle"):
            with self.subTest(path=path):
                flags = detector.classify_changed_files([path])
                self.assertTrue(flags["core"], flags)
                self.assertTrue(flags["mockgrid"], flags)
                self.assertTrue(flags["app"], flags)
                self.assertTrue(flags["wear"], flags)
                self.assertTrue(flags["app_build"], flags)
                self.assertTrue(flags["app_instrumentation"], flags)
                self.assertTrue(flags["import_build"], flags)
                self.assertFalse(flags["filament_matc"], flags)

    def test_app_test_shard_timings_triggers_core_and_app_without_unrelated_jobs(self) -> None:
        flags = detector.classify_changed_files(["tools/ci/app_test_shard_timings.json"])
        self.assertEqual(
            flags,
            {
                "code": True,
                "ci_helpers": True,
                "firestore_rules": False,
                "spotless": False,
                "spotless_full": False,
                "android_spotless": False,
                "core": True,
                "mockgrid": False,
                "jvm_gradle": True,
                "jvm_tests": True,
                "app": True,
                "wear": False,
                "filament_matc": False,
                "app_build": False,
                "app_instrumentation": False,
                "import_build": False,
                "benchmarks": True,
                "opensim": False,
            },
        )

    def test_real_dispatcher_test_baseline_triggers_core_mockgrid_app_and_wear_only(self) -> None:
        repo_root = Path(__file__).resolve().parents[2]
        scanner_path = repo_root / "core/src/testFixtures/kotlin/app/linkpoint/core/WallClockPollingScanner.kt"
        scanner_text = scanner_path.read_text(encoding="utf-8")
        expected_flags = {
            "code": True,
            "ci_helpers": True,
            "firestore_rules": False,
            "spotless": False,
            "spotless_full": False,
            "android_spotless": False,
            "core": True,
            "mockgrid": True,
            "jvm_gradle": True,
            "jvm_tests": True,
            "app": True,
            "wear": True,
            "filament_matc": False,
            "app_build": False,
            "app_instrumentation": False,
            "import_build": False,
            "benchmarks": True,
            "opensim": False,
        }
        const_name = "DEFAULT_REAL_DISPATCHER_BASELINE_PATH"
        match = re.search(
            rf'const\s+val\s+{const_name}(?:\s*:\s*String)?\s*=\s*"([^"]+)"',
            scanner_text,
        )
        self.assertIsNotNone(match, f"Could not find {const_name} in {scanner_path}")
        baseline_path = match.group(1)
        self.assertTrue((repo_root / baseline_path).is_file(), f"Baseline file missing: {baseline_path}")

        flags = detector.classify_changed_files([baseline_path])
        self.assertEqual(flags, expected_flags)

    def test_app_instrumentation_viewer_package_directories_exist(self) -> None:
        repo_root = Path(__file__).resolve().parents[2]
        viewer_root = repo_root / "app/src/main/kotlin/app/linkpoint/viewer"
        matches = re.findall(
            r"\|app/src/main/kotlin/app/linkpoint/viewer/\(([a-z0-9_|]+)\)/",
            detector.APP_INSTRUMENTATION_RE.pattern,
        )
        self.assertEqual(
            len(matches),
            1,
            f"Expected exactly one viewer/(...)/ package alternation in APP_INSTRUMENTATION_RE, found {matches}",
        )
        packages = matches[0].split("|")
        self.assertTrue(packages, "Expected non-empty viewer package alternation in APP_INSTRUMENTATION_RE")
        self.assertIn("mediaaudio", packages)
        for package in packages:
            with self.subTest(viewer_package=package):
                app_package = viewer_root / package
                host_package = repo_root / "viewer-host/src/main/kotlin/app/linkpoint/viewer" / package
                self.assertTrue(
                    app_package.is_dir() or host_package.is_dir(),
                    f"APP_INSTRUMENTATION_RE lists removed or nonexistent viewer package: {package}",
                )
                # Keep legacy app paths covered for deletion/rebase diffs, while proving that
                # moved production sources still trigger instrumentation in the extracted module.
                if not app_package.is_dir():
                    moved_sources = sorted(host_package.rglob("*.kt"))
                    self.assertTrue(moved_sources, f"No Kotlin sources in relocated viewer package: {host_package}")
                    for source in moved_sources:
                        relative = source.relative_to(repo_root).as_posix()
                        self.assertTrue(
                            detector.APP_INSTRUMENTATION_RE.search(relative),
                            f"Relocated viewer package source does not trigger instrumentation: {relative}",
                        )

    def test_build_logic_test_only_runs_core_and_spotless_without_full_ci(self) -> None:
        flags = detector.classify_changed_files(
            ["build-logic/src/test/kotlin/app/linkpoint/buildlogic/TestShardPartitionTest.kt"]
        )
        self.assertEqual(
            flags,
            {
                "code": True,
                "ci_helpers": False,
                "firestore_rules": False,
                "spotless": True,
                "spotless_full": False,
                "android_spotless": False,
                "core": True,
                "mockgrid": False,
                "jvm_gradle": True,
                "jvm_tests": True,
                "app": False,
                "wear": False,
                "filament_matc": False,
                "app_build": False,
                "app_instrumentation": False,
                "import_build": False,
                "benchmarks": True,
                "opensim": False,
            },
        )

        resource_flags = detector.classify_changed_files(
            ["build-logic/src/test/resources/fixture.txt"]
        )
        self.assertEqual(
            resource_flags,
            {
                "code": True,
                "ci_helpers": False,
                "firestore_rules": False,
                "spotless": False,
                "spotless_full": False,
                "android_spotless": False,
                "core": True,
                "mockgrid": False,
                "jvm_gradle": True,
                "jvm_tests": True,
                "app": False,
                "wear": False,
                "filament_matc": False,
                "app_build": False,
                "app_instrumentation": False,
                "import_build": False,
                "benchmarks": True,
                "opensim": False,
            },
        )

    def test_build_logic_main_and_build_scripts_preserve_full_routing(self) -> None:
        for path in (
            "build-logic/src/main/kotlin/app/linkpoint/buildlogic/TestConfigHelpers.kt",
            "build-logic/build.gradle.kts",
            "build-logic/settings.gradle.kts",
        ):
            with self.subTest(build_logic_path=path):
                flags = detector.classify_changed_files([path])
                self.assertEqual(
                    flags,
                    {
                        "code": True,
                        "ci_helpers": False,
                        "firestore_rules": False,
                        "spotless": True,
                        "spotless_full": False,
                        "android_spotless": True,
                        "core": True,
                        "mockgrid": True,
                        "jvm_gradle": True,
                        "jvm_tests": True,
                        "app": True,
                        "wear": True,
                        "filament_matc": False,
                        "app_build": True,
                        "app_instrumentation": True,
                        "import_build": True,
                        "benchmarks": True,
                        "opensim": True,
                    },
                )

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
                if path in ("gradle/libs.versions.toml", "build.gradle.kts"):
                    self.assertTrue(flags["spotless_full"])
                else:
                    self.assertFalse(flags["spotless_full"])
                self.assertTrue(flags["app"])
                self.assertTrue(flags["wear"])
                self.assertTrue(flags["app_build"])
                self.assertTrue(flags["app_instrumentation"])
                self.assertTrue(flags["import_build"])
                self.assertTrue(flags["benchmarks"])
                if path in (
                    "gradle/libs.versions.toml",
                    ".github/workflows/ci.yml",
                    ".github/workflows/reusable-verify.yml",
                    "tools/ci/detect_ci_changes.py",
                ):
                    self.assertTrue(flags["filament_matc"])
                else:
                    self.assertFalse(flags["filament_matc"])
                if path in (
                    ".github/workflows/ci.yml",
                    ".github/workflows/reusable-verify.yml",
                    "tools/ci/detect_ci_changes.py",
                ):
                    self.assertTrue(flags["firestore_rules"])
                else:
                    self.assertFalse(flags["firestore_rules"])

    def test_firestore_rules_flag_matches_expected_paths_only(self) -> None:
        firestore_paths = (
            "firestore.rules",
            "tools/firebase-rules-tests/rules.test.mjs",
            "tools/firebase-rules-tests/run-local.sh",
            "tools/firebase-rules-tests/package.json",
            "tools/firebase-rules-tests/package-lock.json",
            "firebase.json",
            "firestore.indexes.json",
            ".github/workflows/ci.yml",
            ".github/workflows/reusable-verify.yml",
            "tools/ci/detect_ci_changes.py",
        )
        for path in firestore_paths:
            with self.subTest(firestore_path=path):
                flags = detector.classify_changed_files([path])
                self.assertTrue(flags["code"], flags)
                self.assertTrue(flags["firestore_rules"], f"Expected firestore_rules=True for {path}")
                if path in (
                    "firestore.rules",
                    "tools/firebase-rules-tests/rules.test.mjs",
                    "tools/firebase-rules-tests/run-local.sh",
                    "tools/firebase-rules-tests/package.json",
                    "tools/firebase-rules-tests/package-lock.json",
                    "firebase.json",
                    "firestore.indexes.json",
                ):
                    self.assertFalse(flags["jvm_gradle"], flags)
                    self.assertFalse(flags["app"], flags)
                    self.assertFalse(flags["wear"], flags)
                    self.assertFalse(flags["app_build"], flags)
                    self.assertFalse(flags["app_instrumentation"], flags)
                    self.assertFalse(flags["opensim"], flags)

        non_firestore_paths = (
            "app/src/main/kotlin/app/linkpoint/viewer/ui/Hud.kt",
            "core/src/main/kotlin/app/linkpoint/core/Protocol.kt",
            "app/build.gradle.kts",
            "gradle/libs.versions.toml",
            "tools/ci/check_pinned_actions.sh",
            "README.md",
            "AGENTS.md",
            "docs/AUTO-PUBLISH.md",
            "tools/firebase-rules-tests/README.md",
        )
        for path in non_firestore_paths:
            with self.subTest(non_firestore_path=path):
                flags = detector.classify_changed_files([path])
                self.assertFalse(flags["firestore_rules"], f"Expected firestore_rules=False for {path}")

    def test_format_job_summary_for_firestore_rules_tests(self) -> None:
        enabled_flags = detector.classify_changed_files(["firestore.rules"])
        enabled_msg = detector.format_job_summary("firestore-rules-tests", enabled_flags, "Detected 1 changed file(s).")
        self.assertIn("running local Firestore Emulator rules tests", enabled_msg)

        skipped_flags = detector.classify_changed_files(["app/src/main/kotlin/app/linkpoint/viewer/ui/Hud.kt"])
        skipped_msg = detector.format_job_summary("firestore-rules-tests", skipped_flags, "Detected 1 changed file(s).")
        self.assertIn("skipping Firestore rules tests", skipped_msg)

    def test_spotless_full_flag_matches_formatter_config_only(self) -> None:
        for path in (
            ".editorconfig",
            "build.gradle",
            "build.gradle.kts",
            "build-logic/src/main/kotlin/app/linkpoint/buildlogic/SpotlessConventionPlugin.kt",
            "gradle/libs.versions.toml",
        ):
            with self.subTest(formatter_config_path=path):
                flags = detector.classify_changed_files([path])
                self.assertTrue(flags["spotless"], flags)
                self.assertTrue(flags["spotless_full"], flags)
                self.assertTrue(flags["android_spotless"], flags)
                self.assertTrue(flags["jvm_gradle"], flags)

        editorconfig_flags = detector.classify_changed_files([".editorconfig"])
        self.assertTrue(editorconfig_flags["spotless"], editorconfig_flags)
        self.assertTrue(editorconfig_flags["spotless_full"], editorconfig_flags)
        self.assertTrue(editorconfig_flags["android_spotless"], editorconfig_flags)
        self.assertFalse(editorconfig_flags["app"], editorconfig_flags)
        self.assertFalse(editorconfig_flags["wear"], editorconfig_flags)

        for path in (
            "app/build.gradle.kts",
            "core/build.gradle.kts",
            "wear/build.gradle.kts",
            "settings.gradle.kts",
            "gradle.properties",
            "gradlew",
            "gradle/verification-metadata.xml",
            "app/src/main/kotlin/app/linkpoint/viewer/ui/Hud.kt",
            "core/src/test/kotlin/app/linkpoint/core/FooTest.kt",
            "docs/editorconfig.md",
        ):
            with self.subTest(non_formatter_config_path=path):
                flags = detector.classify_changed_files([path])
                self.assertFalse(flags["spotless_full"], flags)

    def test_android_spotless_flag_covers_macrobenchmark_and_all_android_modules(self) -> None:
        for path in (
            "macrobenchmark/src/main/kotlin/app/linkpoint/macrobenchmark/StartupBenchmark.kt",
            "macrobenchmark/build.gradle.kts",
        ):
            with self.subTest(macrobenchmark_path=path):
                flags = detector.classify_changed_files([path])
                self.assertTrue(flags["android_spotless"], flags)
                self.assertTrue(flags["spotless"], flags)
                self.assertTrue(flags["app_instrumentation"], flags)
                self.assertFalse(flags["app"], flags)
                self.assertFalse(flags["wear"], flags)

        for path in (
            "app/src/main/kotlin/app/linkpoint/viewer/ui/Hud.kt",
            "wear/src/main/kotlin/app/linkpoint/wear/WearCompanionScreen.kt",
            "macrobenchmark/src/main/kotlin/app/linkpoint/macrobenchmark/StartupBenchmark.kt",
            "viewer-contracts/src/main/kotlin/app/linkpoint/viewer/contracts/Contract.kt",
            "world/src/main/kotlin/app/linkpoint/viewer/world/WorldRenderer.kt",
            "viewer-data/src/main/kotlin/app/linkpoint/viewer/data/Repository.kt",
            "media-audio/src/main/kotlin/app/linkpoint/viewer/mediaaudio/AudioEngine.kt",
            "viewer-host/src/main/kotlin/app/linkpoint/viewer/host/HostBridge.kt",
            "viewer-theme/src/main/kotlin/app/linkpoint/viewer/theme/Theme.kt",
            "viewer-ui-state/src/main/kotlin/app/linkpoint/viewer/uistate/UiState.kt",
            "viewer-theme/build.gradle.kts",
        ):
            with self.subTest(android_kotlin_path=path):
                flags = detector.classify_changed_files([path])
                self.assertTrue(flags["android_spotless"], flags)

        for path in (
            "app/src/main/res/values/strings.xml",
            "app/src/main/cpp/linkpoint_texcomp.cpp",
            "wear/src/main/AndroidManifest.xml",
            "core/src/main/kotlin/app/linkpoint/core/Foo.kt",
            "mockgrid/src/main/kotlin/app/linkpoint/mockgrid/Server.kt",
            "benchmarks/src/main/kotlin/app/linkpoint/benchmarks/Bench.kt",
        ):
            with self.subTest(non_android_spotless_path=path):
                flags = detector.classify_changed_files([path])
                self.assertFalse(flags["android_spotless"], flags)

        enabled_msg = detector.format_job_summary(
            "android-spotless",
            detector.classify_changed_files(["macrobenchmark/build.gradle.kts"]),
            "Detected 1 changed file(s).",
        )
        self.assertIn("Running Android Spotless", enabled_msg)

        skipped_msg = detector.format_job_summary(
            "android-spotless",
            detector.classify_changed_files(["core/src/main/kotlin/app/linkpoint/core/Foo.kt"]),
            "Detected 1 changed file(s).",
        )
        self.assertIn("skipping Android Spotless", skipped_msg)

    def test_setup_actions_trigger_expected_jobs(self) -> None:
        sdk_flags = detector.classify_changed_files([".github/actions/setup-android-sdk/action.yml"])
        self.assertTrue(sdk_flags["app"])
        self.assertTrue(sdk_flags["wear"])
        self.assertTrue(sdk_flags["app_build"])
        self.assertTrue(sdk_flags["app_instrumentation"])
        self.assertTrue(sdk_flags["import_build"])
        self.assertFalse(sdk_flags["filament_matc"])
        self.assertFalse(sdk_flags["jvm_gradle"])

        matc_flags = detector.classify_changed_files([".github/actions/setup-filament-matc/action.yml"])
        self.assertTrue(matc_flags["app"])
        self.assertFalse(matc_flags["wear"])
        self.assertTrue(matc_flags["filament_matc"])
        self.assertTrue(matc_flags["app_build"])
        self.assertTrue(matc_flags["app_instrumentation"])
        self.assertTrue(matc_flags["import_build"])
        self.assertFalse(matc_flags["jvm_gradle"])

        gmd_flags = detector.classify_changed_files([".github/actions/setup-android-gmd/action.yml"])
        self.assertTrue(gmd_flags["app_instrumentation"])
        self.assertFalse(gmd_flags["app"])
        self.assertFalse(gmd_flags["wear"])
        self.assertFalse(gmd_flags["app_build"])
        self.assertFalse(gmd_flags["import_build"])
        self.assertFalse(gmd_flags["filament_matc"])
        self.assertFalse(gmd_flags["jvm_gradle"])

        ccache_flags = detector.classify_changed_files([".github/actions/setup-ccache/action.yml"])
        self.assertTrue(ccache_flags["ci_helpers"])
        self.assertTrue(ccache_flags["app_build"])
        self.assertTrue(ccache_flags["app_instrumentation"])
        self.assertTrue(ccache_flags["import_build"])
        self.assertFalse(ccache_flags["app"])
        self.assertFalse(ccache_flags["wear"])
        self.assertFalse(ccache_flags["filament_matc"])
        self.assertFalse(ccache_flags["jvm_gradle"])

        for config_cache_path in (
            ".github/actions/setup-gradle-config-cache/action.yml",
            ".github/actions/setup-gradle-config-cache/helper.sh",
        ):
            with self.subTest(config_cache_path=config_cache_path):
                config_cache_flags = detector.classify_changed_files([config_cache_path])
                self.assertTrue(config_cache_flags["code"])
                self.assertTrue(config_cache_flags["ci_helpers"])
                self.assertTrue(config_cache_flags["spotless"])
                self.assertTrue(config_cache_flags["core"])
                self.assertTrue(config_cache_flags["mockgrid"])
                self.assertTrue(config_cache_flags["jvm_gradle"])
                self.assertTrue(config_cache_flags["jvm_tests"])
                self.assertTrue(config_cache_flags["app"])
                self.assertTrue(config_cache_flags["wear"])
                self.assertTrue(config_cache_flags["app_build"])
                self.assertTrue(config_cache_flags["app_instrumentation"])
                self.assertTrue(config_cache_flags["import_build"])
                self.assertTrue(config_cache_flags["benchmarks"])
                self.assertFalse(config_cache_flags["filament_matc"])
                self.assertFalse(config_cache_flags["spotless_full"])
                self.assertFalse(config_cache_flags["opensim"])

        config_cache_doc_flags = detector.classify_changed_files(
            [".github/actions/setup-gradle-config-cache/README.md"]
        )
        self.assertEqual(config_cache_doc_flags, detector.ALL_FALSE_FLAGS)

    def test_wear_paths_trigger_wear_without_app_or_matc(self) -> None:
        for path in (
            "wear/src/main/AndroidManifest.xml",
            "wear/src/main/res/values/strings.xml",
        ):
            with self.subTest(wear_xml_path=path):
                flags = detector.classify_changed_files([path])
                self.assertEqual(
                    flags,
                    {
                        "code": True,
                        "ci_helpers": False,
                        "firestore_rules": False,
                        "spotless": False,
                        "spotless_full": False,
                        "android_spotless": False,
                        "core": False,
                        "mockgrid": False,
                        "jvm_gradle": False,
                        "jvm_tests": False,
                        "app": False,
                        "wear": True,
                        "filament_matc": False,
                        "app_build": False,
                        "app_instrumentation": False,
                        "import_build": False,
                        "benchmarks": False,
                        "opensim": False,
                    },
                )

        for path in (
            "wear/build.gradle.kts",
            "wear/src/main/kotlin/app/linkpoint/wear/WearCompanionScreen.kt",
            "wear/src/test/kotlin/app/linkpoint/wear/WearTileAndComplicationTest.kt",
        ):
            with self.subTest(wear_kt_path=path):
                flags = detector.classify_changed_files([path])
                self.assertEqual(
                    flags,
                    {
                        "code": True,
                        "ci_helpers": False,
                        "firestore_rules": False,
                        "spotless": True,
                        "spotless_full": False,
                        "android_spotless": True,
                        "core": False,
                        "mockgrid": False,
                        "jvm_gradle": True,
                        "jvm_tests": False,
                        "app": False,
                        "wear": True,
                        "filament_matc": False,
                        "app_build": False,
                        "app_instrumentation": False,
                        "import_build": False,
                        "benchmarks": False,
                        "opensim": False,
                    },
                )

        doc_flags = detector.classify_changed_files(["wear/README.md"])
        self.assertEqual(doc_flags, detector.ALL_FALSE_FLAGS)

    def test_wear_contract_paths_trigger_core_app_wear_and_import_build(self) -> None:
        for path in (
            "wear-contract/build.gradle.kts",
            "wear-contract/src/main/kotlin/app/linkpoint/core/wear/WearDataLayerContract.kt",
            "wear-contract/src/main/kotlin/app/linkpoint/core/tools/PresenceStatus.kt",
        ):
            with self.subTest(wear_contract_path=path):
                flags = detector.classify_changed_files([path])
                self.assertEqual(
                    flags,
                    {
                        "code": True,
                        "ci_helpers": False,
                        "firestore_rules": False,
                        "spotless": True,
                        "spotless_full": False,
                        "android_spotless": False,
                        "core": True,
                        "mockgrid": True,
                        "jvm_gradle": True,
                        "jvm_tests": True,
                        "app": True,
                        "wear": True,
                        "filament_matc": False,
                        "app_build": True,
                        "app_instrumentation": True,
                        "import_build": True,
                        "benchmarks": True,
                        "opensim": False,
                    },
                )

        test_flags = detector.classify_changed_files([
            "wear-contract/src/test/kotlin/app/linkpoint/core/wear/WearDataLayerContractTest.kt",
        ])
        self.assertEqual(
            test_flags,
            {
                "code": True,
                "ci_helpers": False,
                "firestore_rules": False,
                "spotless": True,
                "spotless_full": False,
                "android_spotless": False,
                "core": True,
                "mockgrid": False,
                "jvm_gradle": True,
                "jvm_tests": True,
                "app": False,
                "wear": False,
                "filament_matc": False,
                "app_build": False,
                "app_instrumentation": False,
                "import_build": False,
                "benchmarks": True,
                "opensim": False,
            },
        )
        self.assertFalse(test_flags["app_instrumentation"])

        doc_flags = detector.classify_changed_files(["wear-contract/README.md"])
        self.assertEqual(doc_flags, detector.ALL_FALSE_FLAGS)

        non_gradle_flags = detector.classify_changed_files(["wear-contract/build.gradle.bak"])
        self.assertFalse(non_gradle_flags["app_instrumentation"])

    def test_format_job_summary_for_wear_test_and_lint(self) -> None:
        enabled_flags = detector.classify_changed_files(["wear/src/main/AndroidManifest.xml"])
        enabled_msg = detector.format_job_summary("wear-test-and-lint", enabled_flags, "Detected 1 changed file(s).")
        self.assertIn("Wear OS unit tests", enabled_msg)

        skipped_flags = detector.classify_changed_files(["app/src/main/kotlin/app/linkpoint/viewer/ui/Hud.kt"])
        skipped_msg = detector.format_job_summary("wear-test-and-lint", skipped_flags, "Detected 1 changed file(s).")
        self.assertIn("skipping Android SDK and Wear OS Gradle checks", skipped_msg)

    def test_format_job_summary_for_app_lint_debug_and_release(self) -> None:
        enabled_flags = detector.classify_changed_files(["app/src/main/kotlin/app/linkpoint/viewer/ui/Hud.kt"])
        skipped_flags = detector.classify_changed_files(["wear/src/main/AndroidManifest.xml"])
        for job_name, label in (
            ("app-lint-debug", "debug lint"),
            ("lib-lint-debug", "library debug lint"),
            ("app-lint-release", "release lint"),
        ):
            with self.subTest(job=job_name):
                enabled_msg = detector.format_job_summary(job_name, enabled_flags, "Detected 1 changed file(s).")
                self.assertIn(f"Running Android SDK setup and Android {label}.", enabled_msg)
                self.assertNotIn("matc", enabled_msg.lower())

                skipped_msg = detector.format_job_summary(job_name, skipped_flags, "Detected 1 changed file(s).")
                self.assertIn(f"skipping Android SDK and {label}.", skipped_msg)
                self.assertNotIn("matc", skipped_msg.lower())

    def test_format_job_summary_for_app_unit_tests_and_roborazzi(self) -> None:
        enabled_flags = detector.classify_changed_files(["app/src/main/kotlin/app/linkpoint/viewer/ui/Hud.kt"])
        skipped_flags = detector.classify_changed_files(["wear/src/main/AndroidManifest.xml"])

        unit_enabled = detector.format_job_summary("app-unit-tests", enabled_flags, "Detected 1 changed file(s).")
        self.assertIn("sharded Android app unit tests", unit_enabled)
        unit_skipped = detector.format_job_summary("app-unit-tests", skipped_flags, "Detected 1 changed file(s).")
        self.assertIn("skipping Android SDK and sharded app unit tests", unit_skipped)

        robo_enabled = detector.format_job_summary("app-roborazzi", enabled_flags, "Detected 1 changed file(s).")
        self.assertIn("Roborazzi visual snapshot verification", robo_enabled)
        robo_skipped = detector.format_job_summary("app-roborazzi", skipped_flags, "Detected 1 changed file(s).")
        self.assertIn("skipping Android SDK and Roborazzi visual snapshots", robo_skipped)

    def test_format_job_summary_for_app_checks(self) -> None:
        enabled_flags = detector.classify_changed_files(["app/src/main/kotlin/app/linkpoint/viewer/ui/Hud.kt"])
        skipped_flags = detector.classify_changed_files(["wear/src/main/AndroidManifest.xml"])
        matc_only_flags = {**detector.ALL_FALSE_FLAGS, "filament_matc": True}

        enabled_msg = detector.format_job_summary("app-checks", enabled_flags, "Detected 1 changed file(s).")
        self.assertIn("Android app checks", enabled_msg)
        self.assertIn("design token parity", enabled_msg)
        self.assertIn("native host tests", enabled_msg)
        self.assertNotIn("matc", enabled_msg.lower())
        self.assertNotIn("library unit tests", enabled_msg.lower())

        for label, flags in (("non-app", skipped_flags), ("filament_matc-only", matc_only_flags)):
            with self.subTest(case=label):
                skipped_msg = detector.format_job_summary("app-checks", flags, "Detected 1 changed file(s).")
                self.assertIn("skipping Android SDK, Android app checks, and native host tests", skipped_msg)
                self.assertNotIn("matc", skipped_msg.lower())
                self.assertNotIn("library unit tests", skipped_msg.lower())

    def test_import_build_manifest_exporter_and_sync_workflow_trigger_import_build_only(self) -> None:
        for path in (
            "tools/ci/import_build_manifest.py",
            "tools/ci/export_sync_branches.py",
            ".github/workflows/sync-branches.yml",
        ):
            with self.subTest(path=path):
                flags = detector.classify_changed_files([path])
                self.assertEqual(
                    flags,
                    {
                        "code": True,
                        "ci_helpers": True,
                        "firestore_rules": False,
                        "spotless": False,
                        "spotless_full": False,
                        "android_spotless": False,
                        "core": False,
                        "mockgrid": False,
                        "jvm_gradle": False,
                        "jvm_tests": False,
                        "app": False,
                        "wear": False,
                        "filament_matc": False,
                        "app_build": False,
                        "app_instrumentation": False,
                        "import_build": True,
                        "benchmarks": False,
                        "opensim": False,
                    },
                )

    def test_benchmark_files_trigger_benchmarks_only_without_core_or_app_jobs(self) -> None:
        for path, expects_instrumentation, expects_opensim in (
            ("tools/ci/benchmark_baseline.json", False, False),
            ("tools/ci/report_benchmarks.py", True, True),
            (".github/workflows/benchmark-baseline-refresh.yml", False, False),
        ):
            with self.subTest(path=path):
                flags = detector.classify_changed_files([path])
                self.assertEqual(
                    flags,
                    {
                        "code": True,
                        "ci_helpers": True,
                        "firestore_rules": False,
                        "spotless": False,
                        "spotless_full": False,
                        "android_spotless": False,
                        "core": False,
                        "mockgrid": False,
                        "jvm_gradle": False,
                        "jvm_tests": False,
                        "app": False,
                        "wear": False,
                        "filament_matc": False,
                        "app_build": False,
                        "app_instrumentation": expects_instrumentation,
                        "import_build": False,
                        "benchmarks": True,
                        "opensim": expects_opensim,
                    },
                )

    def test_opensim_workload_baseline_and_report_benchmarks_trigger_opensim(self) -> None:
        for baseline_path in (
            "tools/ci/opensim_workload_baseline.json",
            "tools/ci/opensim_live_latency_baseline.json",
            ".github/workflows/opensim-workload-baseline-refresh.yml",
        ):
            with self.subTest(baseline_path=baseline_path):
                baseline_flags = detector.classify_changed_files([baseline_path])
                self.assertTrue(baseline_flags["opensim"], baseline_flags)
                self.assertTrue(baseline_flags["ci_helpers"], baseline_flags)
                self.assertFalse(baseline_flags["benchmarks"], baseline_flags)
                self.assertFalse(baseline_flags["app_instrumentation"], baseline_flags)
                self.assertFalse(baseline_flags["core"], baseline_flags)
                self.assertFalse(baseline_flags["app"], baseline_flags)

        reporter_flags = detector.classify_changed_files(["tools/ci/report_benchmarks.py"])
        self.assertTrue(reporter_flags["opensim"], reporter_flags)
        self.assertTrue(reporter_flags["app_instrumentation"], reporter_flags)
        self.assertTrue(reporter_flags["benchmarks"], reporter_flags)

        for path in (
            "docs/README.md",
            "wear/src/main/kotlin/app/linkpoint/wear/MainActivity.kt",
            "app/src/main/res/values/strings.xml",
            "tools/ci/benchmark_baseline.json",
            "tools/ci/check_pinned_actions.sh",
        ):
            with self.subTest(non_opensim_path=path):
                flags = detector.classify_changed_files([path])
                self.assertFalse(flags["opensim"], flags)

    def test_format_job_summary_for_app_instrumentation_and_macrobenchmark(self) -> None:
        skipped_flags = detector.classify_changed_files(["app/src/main/kotlin/app/linkpoint/viewer/data/ChatLogStore.kt"])
        instr_skipped = detector.format_job_summary("app-instrumentation", skipped_flags, "Detected 1 changed file(s).")
        self.assertIn("shader/material", instr_skipped)
        self.assertIn("core runtime", instr_skipped)
        self.assertIn("skipping Android Managed Device instrumentation tests", instr_skipped)

        macro_skipped = detector.format_job_summary("app-macrobenchmark", skipped_flags, "Detected 1 changed file(s).")
        self.assertIn("shader/material", macro_skipped)
        self.assertIn("core runtime", macro_skipped)
        self.assertIn("skipping Android Managed Device macrobenchmark tests", macro_skipped)

    def test_format_job_summary_for_benchmarks(self) -> None:
        enabled_flags = detector.classify_changed_files(["tools/ci/benchmark_baseline.json"])
        enabled_msg = detector.format_job_summary("benchmarks", enabled_flags, "Detected 1 changed file(s).")
        self.assertIn("JVM benchmark suites", enabled_msg)

        skipped_flags = detector.classify_changed_files(["tools/ci/check_pinned_actions.sh"])
        skipped_msg = detector.format_job_summary("benchmarks", skipped_flags, "Detected 1 changed file(s).")
        self.assertIn("skipping JVM Benchmarks", skipped_msg)

    def test_import_build_flag_matches_gradle_config_and_skips_unrelated_paths(self) -> None:
        import_build_paths = [
            "settings.gradle.kts",
            "build.gradle.kts",
            "core/build.gradle.kts",
            "app/build.gradle.kts",
            "app/src/main/cpp/CMakeLists.txt",
            "app/src/main/cpp/linkpoint_texcomp.cpp",
            "app/src/debug/res/xml/network_security_config.xml",
            "app/src/main/AndroidManifest.xml",
            "app/src/main/res/values/strings.xml",
            "app/src/main/kotlin/app/linkpoint/viewer/ui/Hud.kt",
            "core/src/main/kotlin/app/linkpoint/core/util/Protocol.kt",
            "app/src/main/java/app/linkpoint/viewer/LegacyHelper.java",
            "app/src/main/assets/fonts/default.ttf",
            "app/src/main/baseline-prof.txt",
            "core/src/main/resources/message_template.msg",
            "gradle/libs.versions.toml",
            "gradlew",
            "gradle.properties",
            "materials/prim_lit.mat",
            "materials/include/common_lighting.glsl",
            "tools/compile_materials.sh",
            "tools/ci/setup_filament_matc.sh",
            "tools/ci/filament_matc.sha256",
            "tools/ci/install_ccache.sh",
            "tools/ci/ccache.sha256",
            "tools/ci/gradle-cache-retention.init.gradle.kts",
            "tools/ci/import_build_manifest.py",
            "tools/ci/export_sync_branches.py",
            ".github/workflows/sync-branches.yml",
            ".github/actions/setup-android-sdk/action.yml",
            ".github/actions/setup-filament-matc/action.yml",
            ".github/actions/setup-gradle-config-cache/action.yml",
            ".github/workflows/ci.yml",
            ".github/workflows/reusable-verify.yml",
            "tools/ci/detect_ci_changes.py",
        ]
        for path in import_build_paths:
            with self.subTest(import_build_path=path):
                flags = detector.classify_changed_files([path])
                self.assertTrue(flags["import_build"], f"Expected import_build=True for {path}")

        non_import_build_paths = [
            "docs/IMPORT-BUILD.md",
            "app/src/main/design-tokens/tokens.json",
            "materials/README.md",
            "core/src/test/kotlin/app/linkpoint/core/FooTest.kt",
            "app/src/test/kotlin/app/linkpoint/viewer/UiTest.kt",
            "tools/ci/report_junit.py",
            "tools/ci/check_pinned_actions.sh",
        ]
        for path in non_import_build_paths:
            with self.subTest(non_import_build_path=path):
                flags = detector.classify_changed_files([path])
                self.assertFalse(flags["import_build"], f"Expected import_build=False for {path}")

    def test_format_job_summary_for_import_build_compile(self) -> None:
        enabled_flags = detector.classify_changed_files(["tools/ci/import_build_manifest.py"])
        enabled_msg = detector.format_job_summary("import-build-compile", enabled_flags, "Detected 1 changed file(s).")
        self.assertIn("Exporting slim import-build tree", enabled_msg)
        self.assertIn("assembling the debug APK", enabled_msg)
        self.assertIn("packaged Filament shader verification", enabled_msg)

        skipped_flags = detector.classify_changed_files(["app/src/test/kotlin/app/linkpoint/viewer/UiTest.kt"])
        skipped_msg = detector.format_job_summary("import-build-compile", skipped_flags, "Detected 1 changed file(s).")
        self.assertNotIn("budget", skipped_msg.lower())
        self.assertIn("native C++, debug source, Android manifest/resource", skipped_msg)
        self.assertIn("shader source, material tooling", skipped_msg)
        self.assertIn("skipping slim import-build debug APK check", skipped_msg)

    def test_compose_stability_conf_triggers_app_wear_app_build_and_import_build(self) -> None:
        flags = detector.classify_changed_files(["compose_stability.conf"])
        self.assertEqual(
            flags,
            {
                "code": True,
                "ci_helpers": False,
                "firestore_rules": False,
                "spotless": False,
                "spotless_full": False,
                "android_spotless": False,
                "core": False,
                "mockgrid": False,
                "jvm_gradle": False,
                "jvm_tests": False,
                "app": True,
                "wear": True,
                "filament_matc": False,
                "app_build": True,
                "app_instrumentation": True,
                "import_build": True,
                "benchmarks": True,
                "opensim": False,
            },
        )

        for non_matching_path in (
            "other/compose_stability.conf",
            "compose_stability.conf.bak",
            "my_compose_stability.conf",
        ):
            with self.subTest(non_matching_path=non_matching_path):
                other_flags = detector.classify_changed_files([non_matching_path])
                self.assertEqual(
                    other_flags,
                    {
                        "code": True,
                        "ci_helpers": False,
                        "firestore_rules": False,
                        "spotless": False,
                        "spotless_full": False,
                        "android_spotless": False,
                        "core": False,
                        "mockgrid": False,
                        "jvm_gradle": False,
                        "jvm_tests": False,
                        "app": False,
                        "wear": False,
                        "filament_matc": False,
                        "app_build": False,
                        "app_instrumentation": False,
                        "import_build": False,
                        "benchmarks": False,
                        "opensim": False,
                    },
                )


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
        self.assertEqual(outputs["wear"], "false")
        self.assertEqual(outputs["app_build"], "false")
        self.assertEqual(outputs["app_instrumentation"], "false")
        self.assertEqual(outputs["import_build"], "false")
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

    def test_cli_accepts_app_roborazzi_job_choice(self) -> None:
        repo, base_sha, _ = self._create_linear_repo({"app/src/main/kotlin/Hud.kt": "class Hud\n"})
        out_file = repo / "github_output.txt"
        stdout = io.StringIO()
        with contextlib.redirect_stdout(stdout):
            rc = detector.main([
                "--event",
                "merge_group",
                "--base-sha",
                base_sha,
                "--job",
                "app-roborazzi",
                "--repo-root",
                str(repo),
                "--github-output",
                str(out_file),
            ])
        self.assertEqual(rc, 0)
        self.assertIn("Roborazzi visual snapshot verification", stdout.getvalue())
        outputs = dict(line.split("=", 1) for line in out_file.read_text(encoding="utf-8").splitlines())
        self.assertEqual(outputs["app"], "true")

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

    def test_zero_file_pr_merge_commit_skips_code_jobs_and_fails_closed_on_sensitive_gate(self) -> None:
        base = Path(self.enterContext(tempfile.TemporaryDirectory()))
        origin = base / "origin"
        origin.mkdir()
        self._git(origin, "init", "-b", "main")
        self._git(origin, "config", "user.email", "ci@example.com")
        self._git(origin, "config", "user.name", "CI")

        (origin / "README.md").write_text("base\n", encoding="utf-8")
        self._git(origin, "add", ".")
        self._git(origin, "commit", "-m", "initial")

        # Feature branch makes a change that also lands identically on main.
        self._git(origin, "checkout", "-b", "feature")
        (origin / "app_note.txt").write_text("already landed\n", encoding="utf-8")
        self._git(origin, "add", ".")
        self._git(origin, "commit", "-m", "feature change")

        self._git(origin, "checkout", "main")
        (origin / "app_note.txt").write_text("already landed\n", encoding="utf-8")
        self._git(origin, "add", ".")
        self._git(origin, "commit", "-m", "landed on main")
        self._git(origin, "merge", "--no-ff", "feature", "-m", "Merge already-landed PR")

        shallow = base / "shallow"
        subprocess.check_call(
            ["git", "clone", "--depth=2", f"file://{origin}", str(shallow)],
            stdout=subprocess.DEVNULL,
            stderr=subprocess.DEVNULL,
        )

        self.assertEqual(detector.get_pr_changed_files(str(shallow)), [])
        flags, reason = detector.detect_flags("pull_request", repo_root=str(shallow))
        self.assertEqual(flags, detector.ALL_FALSE_FLAGS)
        self.assertIn("Empty diff (0 changed files)", reason)

        sensitive_result, _ = detector.detect_sensitive_classification("pull_request", repo_root=str(shallow))
        self.assertTrue(sensitive_result["sensitive"])
        self.assertEqual(sensitive_result["sensitive_categories"], ["empty_diff"])
        self.assertFalse(sensitive_result["automerge_eligible"])
        self.assertTrue(sensitive_result["empty_diff"])

        # evaluate_sensitive_gate fails closed on empty_diff even with an approving code-owner review.
        gate_passed, gate_msg = detector.evaluate_sensitive_gate(
            event_name="pull_request",
            sensitive=True,
            sensitive_categories="empty_diff",
            repo="Kaleaon/Linkpoint-Android",
            pr_number="999",
            head_sha="abc123",
            reviews_fetcher=lambda _r, _p, _t: [
                {"state": "APPROVED", "commit_id": "abc123", "user": {"login": "Kaleaon"}},
            ],
        )
        self.assertFalse(gate_passed)
        self.assertIn("0 changed files", gate_msg)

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
        for key in detector.ALL_FALSE_FLAGS:
            self.assertEqual(outputs[key], "false", key)
        self.assertEqual(outputs["sensitive"], "true")
        self.assertEqual(outputs["sensitive_categories"], "empty_diff")
        self.assertEqual(outputs["automerge_eligible"], "false")
        self.assertEqual(outputs["empty_diff"], "true")

        gate_passed, _ = detector.evaluate_sensitive_gate(
            event_name="pull_request",
            sensitive=outputs["sensitive"] != "false",
            sensitive_categories=outputs["sensitive_categories"],
        )
        self.assertFalse(gate_passed)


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
            "app/src/main/kotlin/app/linkpoint/viewer/firebase/LinkpointFirebaseAccountRepository.kt",
            "app/src/main/kotlin/app/linkpoint/viewer/ui/FirebaseAccountSettingsPanel.kt",
            "app/google-services.json",
            "firebase.json",
            ".firebaserc",
            "firestore.rules",
            "firestore.indexes.json",
            "tools/firebase-rules-tests/rules.test.mjs",
            ".github/workflows/ci.yml",
            ".github/actions/setup-android-sdk/action.yml",
            ".github/actions/setup-android-gmd/action.yml",
            ".github/actions/setup-filament-matc/action.yml",
            ".github/rulesets/main-protection.json",
            ".github/dependabot.yml",
            ".revyl/config.yaml",
            ".githooks/pre-commit",
            ".githooks/pre-push",
            "tools/ci/check_repo_guardrails.sh",
            "tools/opensim/install_libgdiplus.sh",
            "tools/opensim/live.py",
            "tools/compile_materials.sh",
            "build.gradle.kts",
            "settings.gradle.kts",
            "gradlew",
            "gradlew.bat",
            "gradle/wrapper/gradle-wrapper.properties",
            "gradle/wrapper/gradle-wrapper.jar",
            "gradle/verification-metadata.xml",
            "gradle/verification-keyring.keys",
            "build-logic/src/main/kotlin/app/linkpoint/buildlogic/AndroidSigningPlugin.kt",
            "core/build.gradle.kts",
            "mockgrid/build.gradle.kts",
            "macrobenchmark/build.gradle.kts",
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
            "viewer-host/src/main/kotlin/app/linkpoint/viewer/diagnostics/AutoBugReporter.kt",
            "app/src/main/kotlin/app/linkpoint/viewer/host/AppViewerHostBridge.kt",
            "viewer-host/src/main/kotlin/app/linkpoint/viewer/host/ViewerHostBridge.kt",
            "app/src/main/kotlin/app/linkpoint/viewer/update/UpdateSigner.kt",
            "app/src/main/kotlin/app/linkpoint/viewer/update/UpdateChecker.kt",
            "app/src/main/kotlin/app/linkpoint/viewer/update/UpdateInstaller.kt",
            "app/src/main/kotlin/app/linkpoint/viewer/net/ParcelMediaHttpGuard.kt",
            "viewer-data/src/main/kotlin/app/linkpoint/viewer/net/ParcelMediaHttpGuard.kt",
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

    def test_all_tracked_gradle_scripts_are_classified_as_security(self) -> None:
        repo_root = Path(__file__).resolve().parents[2]
        tracked_raw = subprocess.check_output(
            ["git", "ls-files", "-z", "--", "*.gradle", "*.gradle.kts"],
            cwd=repo_root,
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
        for path in tracked_gradle_scripts:
            with self.subTest(gradle_script=path):
                result = detector.classify_sensitive_paths([path])
                self.assertTrue(result["sensitive"])
                self.assertEqual(result["sensitive_categories"], ["security"])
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
        self.assertFalse(empty_diff["sensitive"])
        self.assertEqual(empty_diff["sensitive_categories"], [])
        self.assertTrue(empty_diff["automerge_eligible"])

        empty_diff_bad_policy = detector.classify_sensitive_paths(
            [],
            policy_path="/nonexistent/sensitive-paths.json",
        )
        self.assertTrue(empty_diff_bad_policy["sensitive"])
        self.assertEqual(empty_diff_bad_policy["sensitive_categories"], ["policy_unavailable"])
        self.assertFalse(empty_diff_bad_policy["automerge_eligible"])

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

    def test_sensitive_path_gate_workflow_is_standalone_and_fails_closed(self) -> None:
        repo_root = Path(__file__).resolve().parents[2]
        gate_workflow_path = repo_root / ".github/workflows/sensitive-path-gate.yml"
        reusable_gate_workflow_path = repo_root / ".github/workflows/reusable-sensitive-path-gate.yml"
        self.assertTrue(gate_workflow_path.is_file(), "Expected dedicated .github/workflows/sensitive-path-gate.yml")
        self.assertTrue(
            reusable_gate_workflow_path.is_file(),
            "Expected reusable .github/workflows/reusable-sensitive-path-gate.yml",
        )
        gate_text = gate_workflow_path.read_text(encoding="utf-8")
        reusable_gate_text = reusable_gate_workflow_path.read_text(encoding="utf-8")
        self.assertIn("pull_request:", gate_text)
        self.assertIn("types: [opened, synchronize, reopened, ready_for_review, labeled, unlabeled, closed]", gate_text)
        self.assertIn("pull_request_review:", gate_text)
        self.assertIn("types: [submitted, dismissed]", gate_text)
        self.assertIn("merge_group:", gate_text)
        self.assertIn("format('sensitive-path-gate-noop-{0}', github.run_id)", gate_text)
        self.assertIn("github.event.label.name != 'duplicate-pr'", gate_text)
        self.assertIn("format('sensitive-path-gate-{0}', github.event.pull_request.number || github.ref)", gate_text)
        self.assertIn("cancel-in-progress: true", gate_text)
        self.assertIn("uses: ./.github/workflows/reusable-sensitive-path-gate.yml", gate_text)
        self.assertIn(
            "if: (github.event_name != 'pull_request' && github.event_name != 'pull_request_review') || (!github.event.pull_request.draft && github.event.action != 'closed' && (github.event_name != 'pull_request' || (github.event.action != 'labeled' && github.event.action != 'unlabeled') || github.event.label.name == 'duplicate-pr'))",
            gate_text,
        )
        self.assertIn("workflow_call:", reusable_gate_text)
        self.assertIn(
            "if: (github.event_name != 'pull_request' && github.event_name != 'pull_request_review') || (!github.event.pull_request.draft && github.event.action != 'closed')",
            reusable_gate_text,
        )
        self.assertIn(
            "if: (github.event_name == 'pull_request' || github.event_name == 'pull_request_review') && contains(github.event.pull_request.labels.*.name, 'duplicate-pr')",
            reusable_gate_text,
        )
        self.assertIn(
            "if: (github.event_name == 'pull_request' || github.event_name == 'pull_request_review') && steps.changes.outputs.empty_diff == 'true'",
            reusable_gate_text,
        )
        self.assertIn("if: steps.changes.outputs.sensitive == 'false'", reusable_gate_text)
        self.assertIn(
            "if: steps.changes.outputs.sensitive != 'false' && (github.event_name == 'pull_request' || github.event_name == 'pull_request_review')",
            reusable_gate_text,
        )
        self.assertNotIn("steps.changes.outputs.sensitive != 'true'", reusable_gate_text)

        reusable_verify_text = (repo_root / ".github/workflows/reusable-verify.yml").read_text(encoding="utf-8")
        self.assertNotIn("sensitive-path-gate:", reusable_verify_text)

    def test_pull_request_review_event_evaluates_sensitive_gate_and_classification(self) -> None:
        head_sha = "abcdef1234567890"
        # Approved code owner review on current head passes
        passed, msg = detector.evaluate_sensitive_gate(
            event_name="pull_request_review",
            sensitive=True,
            sensitive_categories="security",
            repo="Kaleaon/Linkpoint-Android",
            pr_number="42",
            head_sha=head_sha,
            reviews_fetcher=lambda _r, _p, _t: [
                {"state": "APPROVED", "commit_id": head_sha, "user": {"login": "Kaleaon"}},
            ],
        )
        self.assertTrue(passed, msg)

        # Dismissed approval on same commit SHA fails closed
        dismissed_passed, dismissed_msg = detector.evaluate_sensitive_gate(
            event_name="pull_request_review",
            sensitive=True,
            sensitive_categories="security",
            repo="Kaleaon/Linkpoint-Android",
            pr_number="42",
            head_sha=head_sha,
            reviews_fetcher=lambda _r, _p, _t: [
                {"state": "APPROVED", "commit_id": head_sha, "user": {"login": "Kaleaon"}},
                {"state": "DISMISSED", "commit_id": head_sha, "user": {"login": "Kaleaon"}},
            ],
        )
        self.assertFalse(dismissed_passed)
        self.assertIn("blocked merge", dismissed_msg)

        # CHANGES_REQUESTED on same commit SHA blocks merge
        cr_passed, cr_msg = detector.evaluate_sensitive_gate(
            event_name="pull_request_review",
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
        self.assertFalse(cr_passed)
        self.assertIn("requested changes", cr_msg)

        # Missing metadata on pull_request_review still fails closed
        missing_passed, missing_msg = detector.evaluate_sensitive_gate(
            event_name="pull_request_review",
            sensitive=True,
            sensitive_categories="security",
            repo="Kaleaon/Linkpoint-Android",
            pr_number="42",
            head_sha="",
        )
        self.assertFalse(missing_passed)
        self.assertIn("failed closed", missing_msg)

        # Changed-file classification treats pull_request_review as a PR event
        non_sensitive_info, _ = detector.detect_sensitive_classification(
            "pull_request_review",
            changed_files=["docs/README.md"],
        )
        self.assertFalse(non_sensitive_info["sensitive"])
        self.assertTrue(non_sensitive_info["automerge_eligible"])

        sensitive_info, _ = detector.detect_sensitive_classification(
            "pull_request_review",
            changed_files=[".github/workflows/sensitive-path-gate.yml"],
        )
        self.assertTrue(sensitive_info["sensitive"])
        self.assertIn("security", sensitive_info["sensitive_categories"])

        flags, reason = detector.detect_flags(
            "pull_request_review",
            use_github_api=True,
            repo="Kaleaon/Linkpoint-Android",
            pr_number="42",
            files_fetcher=lambda _r, _p, _t: ["docs/README.md"],
        )
        self.assertFalse(flags["code"])
        self.assertIn("Docs-only", reason)


class _StubPrFilesServerMixin:
    def _start_pr_files_server(
        self,
        pages: dict[str, tuple[int, object, dict[str, str] | None]],
    ) -> tuple[str, list[dict[str, str | None]]]:
        recorded: list[dict[str, str | None]] = []
        lock = threading.Lock()

        class Handler(http.server.BaseHTTPRequestHandler):
            def do_GET(self) -> None:  # noqa: N802
                with lock:
                    recorded.append({
                        "path": self.path,
                        "authorization": self.headers.get("Authorization"),
                        "accept": self.headers.get("Accept"),
                    })
                status, payload, extra_headers = pages.get(self.path, (404, {"message": "not found"}, None))
                body = json.dumps(payload).encode("utf-8")
                self.send_response(status)
                self.send_header("Content-Type", "application/json")
                self.send_header("Content-Length", str(len(body)))
                if extra_headers:
                    for key, value in extra_headers.items():
                        self.send_header(key, value)
                self.end_headers()
                self.wfile.write(body)

            def log_message(self, format: str, *args: object) -> None:  # noqa: A002
                return

        server = http.server.ThreadingHTTPServer(("127.0.0.1", 0), Handler)
        thread = threading.Thread(target=server.serve_forever, daemon=True)
        thread.start()

        def cleanup() -> None:
            server.shutdown()
            server.server_close()
            thread.join(timeout=2)

        self.addCleanup(cleanup)  # type: ignore[attr-defined]
        host, port = server.server_address
        return f"http://{host}:{port}", recorded


class PrReviewsApiUrlTest(_StubPrFilesServerMixin, unittest.TestCase):
    def test_fetch_pr_reviews_honors_custom_api_url_and_pagination(self) -> None:
        page1_path = "/repos/Kaleaon/Linkpoint-Android/pulls/88/reviews?per_page=100"
        page2_path = "/repos/Kaleaon/Linkpoint-Android/pulls/88/reviews?per_page=100&page=2"
        live_pages: dict[str, tuple[int, object, dict[str, str] | None]] = {}
        api_url, recorded = self._start_pr_files_server(live_pages)
        live_pages[page1_path] = (
            200,
            [{"state": "COMMENTED", "commit_id": "aaa", "user": {"login": "reviewer1"}}],
            {"Link": f'<{api_url}{page2_path}>; rel="next"'},
        )
        live_pages[page2_path] = (
            200,
            [{"state": "APPROVED", "commit_id": "bbb", "user": {"login": "Kaleaon"}}],
            None,
        )

        reviews = detector._fetch_pr_reviews(
            "Kaleaon/Linkpoint-Android",
            "88",
            "test-token",
            api_url=f"{api_url}/",
        )
        self.assertEqual(len(reviews), 2)
        self.assertEqual(reviews[1]["state"], "APPROVED")
        self.assertEqual([entry["path"] for entry in recorded], [page1_path, page2_path])
        self.assertEqual(recorded[0]["authorization"], "Bearer test-token")

    def test_main_check_gate_routes_reviews_via_cli_api_url_and_env_github_api_url(self) -> None:
        head_sha = "1234567890abcdef"
        reviews_path = "/repos/Kaleaon/Linkpoint-Android/pulls/99/reviews?per_page=100"
        pages: dict[str, tuple[int, object, dict[str, str] | None]] = {
            reviews_path: (
                200,
                [{"state": "APPROVED", "commit_id": head_sha, "user": {"login": "Kaleaon"}}],
                None,
            ),
        }
        api_url, recorded = self._start_pr_files_server(pages)

        # Explicit --api-url flag on pull_request_review
        with mock.patch.dict(os.environ, {"GITHUB_TOKEN": "tok-cli"}, clear=False):
            rc = detector.main([
                "--check-gate",
                "--event",
                "pull_request_review",
                "--sensitive",
                "true",
                "--sensitive-categories",
                "security",
                "--repo",
                "Kaleaon/Linkpoint-Android",
                "--pr-number",
                "99",
                "--head-sha",
                head_sha,
                "--api-url",
                api_url,
            ])
        self.assertEqual(rc, 0)
        self.assertEqual(len(recorded), 1)
        self.assertEqual(recorded[0]["path"], reviews_path)
        self.assertEqual(recorded[0]["authorization"], "Bearer tok-cli")

        # GITHUB_API_URL environment variable when --api-url is omitted
        with mock.patch.dict(
            os.environ,
            {"GITHUB_API_URL": api_url, "GITHUB_TOKEN": "tok-env"},
            clear=False,
        ):
            rc_env = detector.main([
                "--check-gate",
                "--event",
                "pull_request_review",
                "--sensitive",
                "true",
                "--sensitive-categories",
                "security",
                "--repo",
                "Kaleaon/Linkpoint-Android",
                "--pr-number",
                "99",
                "--head-sha",
                head_sha,
            ])
        self.assertEqual(rc_env, 0)
        self.assertEqual(len(recorded), 2)
        self.assertEqual(recorded[1]["authorization"], "Bearer tok-env")

        # Main CLI non-gate mode on pull_request_review with --use-pr-files-api
        files_path = "/repos/Kaleaon/Linkpoint-Android/pulls/99/files?per_page=100"
        pages[files_path] = (
            200,
            [{"filename": ".github/workflows/sensitive-path-gate.yml"}],
            None,
        )
        with tempfile.TemporaryDirectory() as tmpdir:
            output_file = Path(tmpdir) / "github_output.txt"
            with mock.patch.dict(os.environ, {"GITHUB_API_URL": api_url}, clear=False):
                rc_detect = detector.main([
                    "--event",
                    "pull_request_review",
                    "--use-pr-files-api",
                    "--repo",
                    "Kaleaon/Linkpoint-Android",
                    "--pr-number",
                    "99",
                    "--github-output",
                    str(output_file),
                ])
            self.assertEqual(rc_detect, 0)
            out_text = output_file.read_text(encoding="utf-8")
            self.assertIn("sensitive=true\n", out_text)
            self.assertIn("sensitive_categories=security\n", out_text)


class PrFilesApiDetectionTest(_StubPrFilesServerMixin, unittest.TestCase):
    def test_fetch_pr_changed_files_from_api_paginates_and_includes_previous_filename(self) -> None:
        page1_path = "/repos/Kaleaon/Linkpoint-Android/pulls/77/files?per_page=100"
        page2_path = "/repos/Kaleaon/Linkpoint-Android/pulls/77/files?per_page=100&page=2"
        live_pages: dict[str, tuple[int, object, dict[str, str] | None]] = {}
        api_url, recorded = self._start_pr_files_server(live_pages)
        live_pages[page1_path] = (
            200,
            [{"filename": "app/src/main/kotlin/Hud.kt", "previous_filename": "core/src/main/kotlin/Old.kt"}],
            {"Link": f'<{api_url}{page2_path}>; rel="next"'},
        )
        live_pages[page2_path] = (200, [{"filename": "docs/README.md"}], None)

        files = detector.fetch_pr_changed_files_from_api(
            "Kaleaon/Linkpoint-Android",
            "77",
            token="test-token",
            api_url=api_url,
        )
        self.assertEqual(
            files,
            [
                "app/src/main/kotlin/Hud.kt",
                "core/src/main/kotlin/Old.kt",
                "docs/README.md",
            ],
        )
        self.assertEqual(len(recorded), 2)
        self.assertEqual(recorded[0]["authorization"], "Bearer test-token")

    def test_fetch_pr_changed_files_from_api_preserves_http_200_empty_list(self) -> None:
        page_path = "/repos/Kaleaon/Linkpoint-Android/pulls/1565/files?per_page=100"
        api_url, _ = self._start_pr_files_server({
            page_path: (200, [], None),
        })

        files = detector.fetch_pr_changed_files_from_api(
            "Kaleaon/Linkpoint-Android",
            "1565",
            token="test-token",
            api_url=api_url,
        )
        self.assertEqual(files, [])

        repo = self._create_single_commit_repo()
        out_file = repo / "github_output.txt"
        rc = detector.main([
            "--event",
            "pull_request",
            "--repo-root",
            str(repo),
            "--use-pr-files-api",
            "--repo",
            "Kaleaon/Linkpoint-Android",
            "--pr-number",
            "1565",
            "--api-url",
            api_url,
            "--github-output",
            str(out_file),
        ])
        self.assertEqual(rc, 0)
        outputs = dict(line.split("=", 1) for line in out_file.read_text(encoding="utf-8").splitlines())
        for key in detector.ALL_FALSE_FLAGS:
            self.assertEqual(outputs[key], "false", key)
        self.assertEqual(outputs["sensitive"], "true")
        self.assertEqual(outputs["sensitive_categories"], "empty_diff")
        self.assertEqual(outputs["automerge_eligible"], "false")
        self.assertEqual(outputs["empty_diff"], "true")

    def test_fetch_pr_changed_files_from_api_returns_none_on_error_or_missing_args(self) -> None:
        self.assertIsNone(detector.fetch_pr_changed_files_from_api("", "42"))
        self.assertIsNone(detector.fetch_pr_changed_files_from_api("Kaleaon/Linkpoint-Android", ""))

        api_url, _ = self._start_pr_files_server({
            "/repos/Kaleaon/Linkpoint-Android/pulls/99/files?per_page=100": (
                500,
                {"message": "Internal Server Error"},
                None,
            )
        })
        self.assertIsNone(
            detector.fetch_pr_changed_files_from_api("Kaleaon/Linkpoint-Android", "99", api_url=api_url)
        )

    def test_fetch_pr_changed_files_from_api_returns_none_on_pagination_cap(self) -> None:
        live_pages: dict[str, tuple[int, object, dict[str, str] | None]] = {}
        api_url, _ = self._start_pr_files_server(live_pages)
        p1 = "/repos/Kaleaon/Linkpoint-Android/pulls/88/files?per_page=100"
        p2 = "/repos/Kaleaon/Linkpoint-Android/pulls/88/files?per_page=100&page=2"
        live_pages[p1] = (200, [{"filename": "app/A.kt"}], {"Link": f'<{api_url}{p2}>; rel="next"'})
        live_pages[p2] = (200, [{"filename": "app/B.kt"}], None)

        # Cap at max_pages=1 while rel="next" still exists
        self.assertIsNone(
            detector.fetch_pr_changed_files_from_api(
                "Kaleaon/Linkpoint-Android",
                "88",
                api_url=api_url,
                max_pages=1,
            )
        )
        # Cap at max_files=2 when 2 files returned
        self.assertIsNone(
            detector.fetch_pr_changed_files_from_api(
                "Kaleaon/Linkpoint-Android",
                "88",
                api_url=api_url,
                max_files=2,
            )
        )

    def test_detect_flags_uses_api_when_enabled_and_falls_back_to_git_diff(self) -> None:
        empty_dir = Path(self.enterContext(tempfile.TemporaryDirectory()))
        flags, reason = detector.detect_flags(
            "pull_request",
            repo_root=str(empty_dir),
            use_github_api=True,
            repo="Kaleaon/Linkpoint-Android",
            pr_number="12",
            files_fetcher=lambda _r, _p, _t: ["app/src/main/kotlin/app/linkpoint/viewer/ui/Hud.kt"],
        )
        self.assertTrue(flags["app"])
        self.assertFalse(flags["opensim"])
        self.assertIn("GitHub API", reason)

        # When API returns None and repo_root is not a merge commit, falls back and fails open.
        fallback_flags, fallback_reason = detector.detect_flags(
            "pull_request",
            repo_root=str(empty_dir),
            use_github_api=True,
            repo="Kaleaon/Linkpoint-Android",
            pr_number="12",
            files_fetcher=lambda _r, _p, _t: None,
        )
        self.assertEqual(fallback_flags, detector.ALL_TRUE_FLAGS)
        self.assertIn("Could not determine PR merge-commit diff", fallback_reason)

    def _create_single_commit_repo(self) -> Path:
        repo = Path(self.enterContext(tempfile.TemporaryDirectory()))
        subprocess.check_call(
            ["git", "init", "-b", "main"],
            cwd=repo,
            stdout=subprocess.DEVNULL,
            stderr=subprocess.DEVNULL,
        )
        subprocess.check_call(["git", "config", "user.email", "ci@example.com"], cwd=repo)
        subprocess.check_call(["git", "config", "user.name", "CI"], cwd=repo)
        (repo / "README.md").write_text("shallow\n", encoding="utf-8")
        subprocess.check_call(["git", "add", "."], cwd=repo)
        subprocess.check_call(
            ["git", "commit", "-m", "single commit"],
            cwd=repo,
            stdout=subprocess.DEVNULL,
            stderr=subprocess.DEVNULL,
        )
        return repo

    def test_main_use_pr_files_api_shares_files_with_sensitive_classification_on_shallow_checkout(self) -> None:
        cases = (
            (
                "201",
                "app/src/main/kotlin/app/linkpoint/viewer/ui/LoginScreen.kt",
                {"app_build": "true", "app_instrumentation": "true"},
                "false",
                "",
                "true",
            ),
            (
                "202",
                "app/src/debug/res/xml/network_security_config.xml",
                {"app_build": "true", "app_instrumentation": "true"},
                "true",
                "security",
                "false",
            ),
        )
        for pr_number, filename, expected_flags, expected_sensitive, expected_categories, expected_automerge in cases:
            with self.subTest(pr_number=pr_number, filename=filename):
                repo = self._create_single_commit_repo()
                out_file = repo / "github_output.txt"
                api_url, recorded = self._start_pr_files_server({
                    f"/repos/Kaleaon/Linkpoint-Android/pulls/{pr_number}/files?per_page=100": (
                        200,
                        [{"filename": filename}],
                        None,
                    )
                })

                rc = detector.main([
                    "--event",
                    "pull_request",
                    "--repo-root",
                    str(repo),
                    "--use-pr-files-api",
                    "--repo",
                    "Kaleaon/Linkpoint-Android",
                    "--pr-number",
                    pr_number,
                    "--api-url",
                    api_url,
                    "--github-output",
                    str(out_file),
                ])
                self.assertEqual(rc, 0)
                self.assertEqual(len(recorded), 1, f"Expected a single PR files API request, got {recorded}")
                outputs = dict(line.split("=", 1) for line in out_file.read_text(encoding="utf-8").splitlines())
                for key, value in expected_flags.items():
                    self.assertEqual(outputs[key], value, outputs)
                self.assertEqual(outputs["sensitive"], expected_sensitive, outputs)
                self.assertEqual(outputs["sensitive_categories"], expected_categories, outputs)
                self.assertEqual(outputs["automerge_eligible"], expected_automerge, outputs)

    def test_main_use_pr_files_api_fails_open_for_flags_and_closed_for_sensitive_when_api_and_git_unavailable(
        self,
    ) -> None:
        repo = self._create_single_commit_repo()
        out_file = repo / "github_output.txt"
        api_url, recorded = self._start_pr_files_server({
            "/repos/Kaleaon/Linkpoint-Android/pulls/203/files?per_page=100": (
                500,
                {"message": "Internal Server Error"},
                None,
            )
        })

        rc = detector.main([
            "--event",
            "pull_request",
            "--repo-root",
            str(repo),
            "--use-pr-files-api",
            "--repo",
            "Kaleaon/Linkpoint-Android",
            "--pr-number",
            "203",
            "--api-url",
            api_url,
            "--github-output",
            str(out_file),
        ])
        self.assertEqual(rc, 0)
        self.assertEqual(len(recorded), 1, f"Expected a single PR files API request, got {recorded}")
        outputs = dict(line.split("=", 1) for line in out_file.read_text(encoding="utf-8").splitlines())
        for key in detector.ALL_TRUE_FLAGS:
            self.assertEqual(outputs[key], "true", outputs)
        self.assertEqual(outputs["sensitive"], "true", outputs)
        self.assertEqual(outputs["sensitive_categories"], "diff_unavailable", outputs)
        self.assertEqual(outputs["automerge_eligible"], "false", outputs)


class WorkflowOptimizationContractsTest(_StubPrFilesServerMixin, unittest.TestCase):
    REPO_ROOT = Path(__file__).resolve().parents[2]

    def _load_workflow_yaml(self, rel_path: str) -> dict[str, object]:
        wf_path = self.REPO_ROOT / rel_path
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
        return json.loads(ruby_extract.stdout)

    def _run_opensim_decision_step(self, env_overrides: dict[str, str], *, cwd: Path | None = None) -> dict[str, str]:
        workflow = self._load_workflow_yaml(".github/workflows/reusable-opensim-live.yml")
        jobs = workflow.get("jobs", {})
        self.assertIsInstance(jobs, dict)
        gate_job = jobs["opensim-live-gate"]
        decision_steps = [step for step in gate_job.get("steps", []) if step.get("id") == "decision"]
        self.assertEqual(len(decision_steps), 1, "Expected a single 'decision' step in opensim-live-gate")
        script = str(decision_steps[0].get("run") or "")
        tmpdir = Path(self.enterContext(tempfile.TemporaryDirectory()))
        out_file = tmpdir / "github_output.txt"
        env = {
            "PATH": os.environ.get("PATH", ""),
            "GITHUB_OUTPUT": str(out_file),
            "EVENT_NAME": "",
            "INPUT_BIG_OAR": "",
            "GITHUB_TOKEN": "",
            "GITHUB_API_URL": "",
            "GITHUB_REPOSITORY": "",
            "PR_NUMBER": "",
            "MERGE_GROUP_BASE_SHA": "",
            **env_overrides,
        }
        proc = subprocess.run(
            ["bash", "-euo", "pipefail", "-c", script],
            cwd=str(cwd or self.REPO_ROOT),
            env=env,
            capture_output=True,
            text=True,
            check=False,
        )
        self.assertEqual(proc.returncode, 0, msg=f"stdout:\n{proc.stdout}\nstderr:\n{proc.stderr}")
        return dict(line.split("=", 1) for line in out_file.read_text(encoding="utf-8").splitlines())

    def test_opensim_live_workflow_consolidated_single_job_and_draft_guard(self) -> None:
        wf_text = (self.REPO_ROOT / ".github/workflows/opensim-live.yml").read_text(encoding="utf-8")
        reusable_text = (self.REPO_ROOT / ".github/workflows/reusable-opensim-live.yml").read_text(encoding="utf-8")
        self.assertIn("types: [opened, synchronize, reopened, ready_for_review, labeled, unlabeled, closed]", wf_text)
        self.assertIn(
            "if: github.event_name != 'pull_request' || (!github.event.pull_request.draft && github.event.action != 'closed' && ((github.event.action != 'labeled' && github.event.action != 'unlabeled') || github.event.label.name == 'duplicate-pr' || github.event.label.name == 'run-opensim-benchmarks'))",
            wf_text,
        )
        self.assertIn("uses: ./.github/workflows/reusable-opensim-live.yml", wf_text)
        self.assertIn(
            "if: github.event_name != 'pull_request' || (!github.event.pull_request.draft && github.event.action != 'closed')",
            reusable_text,
        )
        self.assertIn("name: OpenSim Live Gate", reusable_text)
        self.assertNotIn("\n  changes:\n", reusable_text)
        self.assertNotIn("\n  opensim-live:\n", reusable_text)
        self.assertNotIn("\n    paths:\n", wf_text)
        self.assertIn("pull-requests: read", wf_text)
        self.assertIn("pull-requests: read", reusable_text)
        self.assertNotIn("SecondLifeLiveTest", reusable_text.split("jobs:", 1)[1])

        # Workflow must delegate path classification to tools/ci/detect_ci_changes.py
        # with no duplicated inline OPENSIM_RE / DOC_ONLY_RE regexes.
        self.assertNotIn("OPENSIM_RE", reusable_text)
        self.assertNotIn("DOC_ONLY_RE", reusable_text)
        self.assertNotIn("needs_fallback_detect", reusable_text)

        caller_workflow = self._load_workflow_yaml(".github/workflows/opensim-live.yml")
        opensim_concurrency = caller_workflow.get("concurrency") or {}
        opensim_group = str(opensim_concurrency.get("group") or "")
        self.assertIn("format('opensim-live-noop-{0}', github.run_id)", opensim_group)
        self.assertIn("github.event.label.name != 'duplicate-pr'", opensim_group)
        self.assertIn("github.event.label.name != 'run-opensim-benchmarks'", opensim_group)
        self.assertIn(
            "format('opensim-live-{0}-{1}-{2}', github.workflow, github.event_name, github.event.pull_request.number || github.ref)",
            opensim_group,
        )
        self.assertEqual(
            opensim_concurrency.get("cancel-in-progress"),
            "${{ github.event_name == 'pull_request' || github.event_name == 'merge_group' }}",
        )
        caller_job = caller_workflow["jobs"]["opensim-live"]
        self.assertEqual(caller_job.get("uses"), "./.github/workflows/reusable-opensim-live.yml")
        self.assertEqual(
            caller_job.get("with"),
            {
                "workload_profile": "${{ inputs.workload_profile || 'all' }}",
                "big_oar": "${{ inputs.big_oar == true }}",
            },
        )
        caller_if = str(caller_job.get("if") or "")
        self.assertIn("github.event.action != 'labeled'", caller_if)
        self.assertIn("github.event.action != 'unlabeled'", caller_if)
        self.assertIn("github.event.label.name == 'duplicate-pr'", caller_if)
        self.assertIn("github.event.label.name == 'run-opensim-benchmarks'", caller_if)

        workflow = self._load_workflow_yaml(".github/workflows/reusable-opensim-live.yml")
        # Inside the reusable workflow, the required gate job itself must not skip
        # labeled/unlabeled/duplicate-pr events at job if; unrelated labels are
        # filtered at the caller job so no check run is emitted.
        self.assertEqual(
            workflow["jobs"]["opensim-live-gate"]["if"],
            "github.event_name != 'pull_request' || (!github.event.pull_request.draft && github.event.action != 'closed')",
        )
        gate_steps = workflow["jobs"]["opensim-live-gate"]["steps"]
        checkout_steps = [
            step for step in gate_steps if str(step.get("uses") or "").startswith("actions/checkout@")
        ]
        self.assertEqual(
            len(checkout_steps),
            1,
            f"Expected a single shallow actions/checkout step in opensim-live-gate, found {len(checkout_steps)}",
        )
        self.assertEqual(checkout_steps[0].get("with", {}).get("fetch-depth"), 2)

        decision_steps = [step for step in gate_steps if step.get("id") == "decision"]
        self.assertEqual(len(decision_steps), 1)
        decision_run = str(decision_steps[0].get("run") or "")
        self.assertIn("tools/ci/detect_ci_changes.py", decision_run)
        self.assertIn("--use-pr-files-api", decision_run)
        self.assertIn("--merge-group-base-sha", decision_run)
        self.assertIn("--job opensim-live", decision_run)

        gate_outputs = workflow["jobs"]["opensim-live-gate"].get("outputs") or {}
        self.assertEqual(
            gate_outputs.get("run_opensim"),
            "${{ steps.decision.outputs.run_opensim }}",
        )
        self.assertEqual(
            gate_outputs.get("live_tests_passed"),
            "${{ steps.run-opensim-live.outcome == 'success' }}",
        )

        workload_job = workflow["jobs"]["opensim-workload-benchmarks"]
        self.assertEqual(workload_job.get("needs"), ["opensim-live-gate"])
        workload_if = str(workload_job.get("if") or "")
        self.assertIn("always()", workload_if)
        self.assertIn("!cancelled()", workload_if)
        self.assertIn("github.event_name == 'schedule'", workload_if)
        self.assertIn("needs.opensim-live-gate.outputs.live_tests_passed == 'true'", workload_if)
        self.assertIn("github.event_name == 'workflow_dispatch' && inputs.workload_profile != 'none'", workload_if)
        self.assertIn("needs.opensim-live-gate.result == 'success'", workload_if)
        self.assertIn("github.event_name == 'merge_group' && needs.opensim-live-gate.outputs.run_opensim == 'true'", workload_if)
        self.assertIn("!github.event.pull_request.draft && github.event.action != 'closed'", workload_if)
        self.assertIn(
            "((github.event.action != 'labeled' && github.event.action != 'unlabeled') || github.event.label.name == 'duplicate-pr' || github.event.label.name == 'run-opensim-benchmarks')",
            workload_if,
        )
        self.assertIn("needs.opensim-live-gate.outputs.run_opensim == 'true'", workload_if)
        self.assertIn("contains(github.event.pull_request.labels.*.name, 'run-opensim-benchmarks')", workload_if)

        gradle_steps = [
            step
            for step in workload_job.get("steps", [])
            if str(step.get("uses") or "").startswith("gradle/actions/setup-gradle@")
        ]
        self.assertEqual(len(gradle_steps), 1)
        self.assertIs(
            gradle_steps[0].get("with", {}).get("cache-read-only"),
            True,
        )

    def _run_opensim_workload_select_step(self, env_overrides: dict[str, str]) -> dict[str, str]:
        workflow = self._load_workflow_yaml(".github/workflows/reusable-opensim-live.yml")
        workload_job = workflow["jobs"]["opensim-workload-benchmarks"]
        select_steps = [step for step in workload_job.get("steps", []) if step.get("id") == "select"]
        self.assertEqual(len(select_steps), 1, "Expected a single 'select' step in opensim-workload-benchmarks")
        script = str(select_steps[0].get("run") or "")
        tmpdir = Path(self.enterContext(tempfile.TemporaryDirectory()))
        out_file = tmpdir / "github_output.txt"
        env = {
            "PATH": os.environ.get("PATH", ""),
            "GITHUB_OUTPUT": str(out_file),
            "EVENT_NAME": "",
            "INPUT_PROFILE": "",
            "MATRIX_PROFILE": "",
            **env_overrides,
        }
        proc = subprocess.run(
            ["bash", "-euo", "pipefail", "-c", script],
            cwd=str(self.REPO_ROOT),
            env=env,
            capture_output=True,
            text=True,
            check=False,
        )
        self.assertEqual(proc.returncode, 0, msg=f"stdout:\n{proc.stdout}\nstderr:\n{proc.stderr}")
        return dict(line.split("=", 1) for line in out_file.read_text(encoding="utf-8").splitlines())

    def test_opensim_workload_select_step_gates_profiles_by_event(self) -> None:
        all_profiles = ("sparse-baseline", "dense-pbr", "crowded-avatars", "teleport-churn")

        for event_name in ("pull_request", "merge_group"):
            for profile in all_profiles:
                with self.subTest(event=event_name, profile=profile):
                    out = self._run_opensim_workload_select_step({
                        "EVENT_NAME": event_name,
                        "MATRIX_PROFILE": profile,
                    })
                    self.assertEqual(out, {"run_profile": "true"})

        for profile in all_profiles:
            with self.subTest(event="schedule", profile=profile):
                out = self._run_opensim_workload_select_step({
                    "EVENT_NAME": "schedule",
                    "MATRIX_PROFILE": profile,
                })
                self.assertEqual(out, {"run_profile": "true"})

        for profile in all_profiles:
            with self.subTest(event="workflow_dispatch_all", profile=profile):
                out = self._run_opensim_workload_select_step({
                    "EVENT_NAME": "workflow_dispatch",
                    "INPUT_PROFILE": "all",
                    "MATRIX_PROFILE": profile,
                })
                self.assertEqual(out, {"run_profile": "true"})

        for profile in all_profiles:
            with self.subTest(event="workflow_dispatch_single", profile=profile):
                out = self._run_opensim_workload_select_step({
                    "EVENT_NAME": "workflow_dispatch",
                    "INPUT_PROFILE": "dense-pbr",
                    "MATRIX_PROFILE": profile,
                })
                expected = "true" if profile == "dense-pbr" else "false"
                self.assertEqual(out, {"run_profile": expected})

    def test_opensim_live_workflow_opt_in_pr_workload_job_guards_and_baseline_check(self) -> None:
        caller_workflow = self._load_workflow_yaml(".github/workflows/opensim-live.yml")
        triggers = caller_workflow.get("on") or caller_workflow.get("true") or caller_workflow.get(True) or {}
        dispatch_inputs = triggers.get("workflow_dispatch", {}).get("inputs", {})
        self.assertNotIn("refresh_baseline", dispatch_inputs)
        workflow = self._load_workflow_yaml(".github/workflows/reusable-opensim-live.yml")
        self.assertNotIn("opensim-workload-baseline-refresh", workflow["jobs"])
        self.assertNotIn("opensim-workload-pr", workflow["jobs"])

        workload_job = workflow["jobs"]["opensim-workload-benchmarks"]
        workload_if = str(workload_job.get("if") or "")
        self.assertIn("contains(github.event.pull_request.labels.*.name, 'run-opensim-benchmarks')", workload_if)
        self.assertNotIn("run-opensim-workload", workload_if)

        steps = workload_job["steps"]
        by_id = {s.get("id"): (idx, s) for idx, s in enumerate(steps) if isinstance(s, dict) and s.get("id")}
        self.assertIn("run-workload", by_id)
        self.assertIn("compare-workload-baseline", by_id)
        run_idx, run_step = by_id["run-workload"]
        cmp_idx, cmp_step = by_id["compare-workload-baseline"]
        self.assertLess(run_idx, cmp_idx)

        self.assertEqual(run_step.get("env", {}).get("WORKLOAD_PROFILE"), "${{ matrix.profile }}")
        run_cmd = str(run_step.get("run") or "")
        self.assertIn("python3 tools/opensim/live.py", run_cmd)
        self.assertIn('--profile "${WORKLOAD_PROFILE}"', run_cmd)
        self.assertIn('--samples "${WORKLOAD_SAMPLES}"', run_cmd)
        self.assertIn("WORKLOAD_SAMPLES=5", run_cmd)
        self.assertNotIn("WORKLOAD_SAMPLES=1", run_cmd)
        self.assertIn('--report-dir "build/opensim-workload-reports/${WORKLOAD_PROFILE}"', run_cmd)
        self.assertNotIn("REFRESH_BASELINE", run_cmd)

        gate_steps = workflow["jobs"]["opensim-live-gate"]["steps"]
        junit_step = next(
            (s for s in gate_steps if isinstance(s, dict) and "tools/opensim/report_junit.py" in str(s.get("run") or "")),
            None,
        )
        self.assertIsNotNone(junit_step)
        assert junit_step is not None
        junit_cmd = str(junit_step.get("run") or "")
        self.assertIn("--latency-baseline tools/ci/opensim_live_latency_baseline.json", junit_cmd)
        self.assertIn("--fail-on-latency-regression", junit_cmd)
        self.assertIn("--fail-on-new", junit_cmd)

        self.assertEqual(cmp_step.get("env", {}).get("WORKLOAD_PROFILE"), "${{ matrix.profile }}")
        self.assertEqual(
            cmp_step.get("env", {}).get("WORKLOAD_SAMPLES"),
            "${{ steps.run-workload.outputs.samples || '5' }}",
        )
        cmp_cmd = str(cmp_step.get("run") or "")
        self.assertIn("python3 tools/ci/report_benchmarks.py", cmp_cmd)
        self.assertIn('--results-dir "build/opensim-workload-reports/${WORKLOAD_PROFILE}"', cmp_cmd)
        self.assertIn("--baseline tools/ci/opensim_workload_baseline.json", cmp_cmd)
        self.assertIn('--suite "${WORKLOAD_PROFILE}"', cmp_cmd)
        self.assertIn('--min-samples "${WORKLOAD_SAMPLES}"', cmp_cmd)
        self.assertNotIn("--min-samples 1", cmp_cmd)
        self.assertIn("--fail-on-new", cmp_cmd)
        self.assertNotIn("REFRESH_BASELINE", cmp_cmd)

    def test_opensim_decision_step_handles_api_skip_run_fallback_and_events(self) -> None:
        live_pages: dict[str, tuple[int, object, dict[str, str] | None]] = {}
        api_url, _ = self._start_pr_files_server(live_pages)
        expected_workload_profiles = load_canonical_workload_tier_ids()
        self.assertIsInstance(expected_workload_profiles, list)
        self.assertTrue(expected_workload_profiles)

        def assert_decision_output(
            out: dict[str, str],
            *,
            run_opensim: str,
            big_oar: str,
        ) -> None:
            self.assertEqual(set(out.keys()), {"run_opensim", "big_oar", "workload_profiles"})
            self.assertEqual(out["run_opensim"], run_opensim)
            self.assertEqual(out["big_oar"], big_oar)
            parsed_profiles = json.loads(out["workload_profiles"])
            self.assertIsInstance(parsed_profiles, list)
            self.assertTrue(parsed_profiles)
            self.assertEqual(parsed_profiles, expected_workload_profiles)

        # App-only PR -> skip simulator
        live_pages["/repos/Kaleaon/Linkpoint-Android/pulls/101/files?per_page=100"] = (
            200,
            [{"filename": "app/src/main/kotlin/app/linkpoint/viewer/ui/Hud.kt"}],
            None,
        )
        out = self._run_opensim_decision_step({
            "EVENT_NAME": "pull_request",
            "GITHUB_API_URL": api_url,
            "GITHUB_REPOSITORY": "Kaleaon/Linkpoint-Android",
            "PR_NUMBER": "101",
            "GITHUB_TOKEN": "tok",
        })
        assert_decision_output(out, run_opensim="false", big_oar="false")

        # Core root, protocol, audio, and terrain PRs -> run simulator
        for pr_num, filename in (
            ("102", "core/src/main/kotlin/app/linkpoint/core/ViewerSession.kt"),
            ("108", "core/src/main/kotlin/app/linkpoint/core/net/Circuit.kt"),
            ("109", "core/src/main/kotlin/app/linkpoint/core/audio/AudioEngine.kt"),
            ("110", "core/src/main/kotlin/app/linkpoint/core/terrain/TerrainPatchDecoder.kt"),
        ):
            with self.subTest(opensim_core_pr=filename):
                live_pages[f"/repos/Kaleaon/Linkpoint-Android/pulls/{pr_num}/files?per_page=100"] = (
                    200,
                    [{"filename": filename}],
                    None,
                )
                out = self._run_opensim_decision_step({
                    "EVENT_NAME": "pull_request",
                    "GITHUB_API_URL": api_url,
                    "GITHUB_REPOSITORY": "Kaleaon/Linkpoint-Android",
                    "PR_NUMBER": pr_num,
                    "GITHUB_TOKEN": "tok",
                })
                assert_decision_output(out, run_opensim="true", big_oar="false")

        # Non-protocol core PRs (mcp, wear, unit tests) -> skip simulator
        for pr_num, filename in (
            ("104", "core/src/main/kotlin/app/linkpoint/core/mcp/McpServer.kt"),
            ("106", "core/wear/src/main/kotlin/app/linkpoint/wear/WearSync.kt"),
            ("107", "core/src/test/kotlin/app/linkpoint/core/FooTest.kt"),
        ):
            with self.subTest(non_protocol_core_pr=filename):
                live_pages[f"/repos/Kaleaon/Linkpoint-Android/pulls/{pr_num}/files?per_page=100"] = (
                    200,
                    [{"filename": filename}],
                    None,
                )
                out = self._run_opensim_decision_step({
                    "EVENT_NAME": "pull_request",
                    "GITHUB_API_URL": api_url,
                    "GITHUB_REPOSITORY": "Kaleaon/Linkpoint-Android",
                    "PR_NUMBER": pr_num,
                    "GITHUB_TOKEN": "tok",
                })
                assert_decision_output(out, run_opensim="false", big_oar="false")

        # API error -> fallback to git diff / fail open to run simulator when HEAD^2 is absent
        single_commit_repo = Path(self.enterContext(tempfile.TemporaryDirectory()))
        subprocess.run(["git", "init", "-b", "main"], cwd=str(single_commit_repo), check=True, capture_output=True)
        subprocess.run(["git", "config", "user.email", "test@example.com"], cwd=str(single_commit_repo), check=True)
        subprocess.run(["git", "config", "user.name", "Test User"], cwd=str(single_commit_repo), check=True)
        (single_commit_repo / "README.md").write_text("seed\n", encoding="utf-8")
        subprocess.run(["git", "add", "README.md"], cwd=str(single_commit_repo), check=True)
        subprocess.run(["git", "commit", "-m", "initial"], cwd=str(single_commit_repo), check=True, capture_output=True)
        os.symlink(self.REPO_ROOT / "tools", single_commit_repo / "tools")

        live_pages["/repos/Kaleaon/Linkpoint-Android/pulls/103/files?per_page=100"] = (
            503,
            {"message": "unavailable"},
            None,
        )
        out = self._run_opensim_decision_step(
            {
                "EVENT_NAME": "pull_request",
                "GITHUB_API_URL": api_url,
                "GITHUB_REPOSITORY": "Kaleaon/Linkpoint-Android",
                "PR_NUMBER": "103",
                "GITHUB_TOKEN": "tok",
            },
            cwd=single_commit_repo,
        )
        assert_decision_output(out, run_opensim="true", big_oar="false")

        # merge_group without base sha -> fail open to run simulator
        out = self._run_opensim_decision_step({"EVENT_NAME": "merge_group"})
        assert_decision_output(out, run_opensim="true", big_oar="false")

        # merge_group with explicit MERGE_GROUP_BASE_SHA -> diff against base sha
        base_sha = subprocess.run(
            ["git", "rev-parse", "HEAD"],
            cwd=str(single_commit_repo),
            capture_output=True,
            text=True,
            check=True,
        ).stdout.strip()
        audio_file = single_commit_repo / "core/src/main/kotlin/app/linkpoint/core/audio/AudioEngine.kt"
        audio_file.parent.mkdir(parents=True, exist_ok=True)
        audio_file.write_text("package app.linkpoint.core.audio\n", encoding="utf-8")
        subprocess.run(["git", "add", str(audio_file.relative_to(single_commit_repo))], cwd=str(single_commit_repo), check=True)
        subprocess.run(["git", "commit", "-q", "-m", "touch audio"], cwd=str(single_commit_repo), check=True)
        out = self._run_opensim_decision_step(
            {
                "EVENT_NAME": "merge_group",
                "MERGE_GROUP_BASE_SHA": base_sha,
            },
            cwd=single_commit_repo,
        )
        assert_decision_output(out, run_opensim="true", big_oar="false")

        # schedule -> run live gate without mandatory multi-GB big_oar download (nightly workload profiles run in matrix)
        out = self._run_opensim_decision_step({"EVENT_NAME": "schedule", "INPUT_BIG_OAR": "true"})
        assert_decision_output(out, run_opensim="true", big_oar="false")

        # workflow_dispatch with big_oar=true and false
        out_big = self._run_opensim_decision_step({"EVENT_NAME": "workflow_dispatch", "INPUT_BIG_OAR": "true"})
        assert_decision_output(out_big, run_opensim="true", big_oar="true")
        out_small = self._run_opensim_decision_step({"EVENT_NAME": "workflow_dispatch", "INPUT_BIG_OAR": "false"})
        assert_decision_output(out_small, run_opensim="true", big_oar="false")

    def test_ci_and_pr_audit_workflow_contracts(self) -> None:
        ci_text = (self.REPO_ROOT / ".github/workflows/ci.yml").read_text(encoding="utf-8")
        self.assertIn("types: [opened, synchronize, reopened, ready_for_review, closed]", ci_text)
        ci_workflow = self._load_workflow_yaml(".github/workflows/ci.yml")
        self.assertNotIn("concurrency", ci_workflow)
        ci_jobs = ci_workflow.get("jobs") or {}
        ci_concurrency = (ci_jobs.get("verify") or {}).get("concurrency") or {}
        ci_group = str(ci_concurrency.get("group") or "")
        self.assertNotIn("ci-noop", ci_group)
        self.assertNotIn("github.event.label.name", ci_group)
        self.assertIn("format('ci-dispatch-{0}', github.run_id)", ci_group)
        self.assertIn("format('ci-{0}-{1}', github.workflow, github.event.pull_request.number || github.ref)", ci_group)
        self.assertEqual(
            ci_concurrency.get("cancel-in-progress"),
            "${{ github.event_name == 'pull_request' || github.event_name == 'merge_group' }}",
        )
        guardrails_job = ci_jobs.get("main-static-guardrails") or {}
        self.assertEqual(
            guardrails_job.get("if"),
            "github.event_name == 'push' && github.ref == 'refs/heads/main'",
        )
        guardrails_conc = guardrails_job.get("concurrency") or {}
        guardrails_group = str(guardrails_conc.get("group") or "").strip()
        self.assertIn("github.ref", guardrails_group)
        self.assertNotIn("github.run_id", guardrails_group)
        self.assertNotEqual(guardrails_group, ci_group.strip())
        self.assertIs(guardrails_conc.get("cancel-in-progress"), False)
        prune_workflow = self._load_workflow_yaml(".github/workflows/prune-actions-caches.yml")
        prune_job = (prune_workflow.get("jobs") or {}).get("prune-superseded-caches") or {}
        self.assertEqual(
            " ".join(str(prune_job.get("if") or "").split()),
            "github.ref == 'refs/heads/main' && (github.event_name != 'workflow_run' || github.event.workflow_run.conclusion != 'cancelled')",
        )
        self.assertNotIn("cancel-in-progress: true", ci_text)
        self.assertNotIn(
            "cancel-in-progress: ${{ github.event_name != 'workflow_dispatch' }}",
            ci_text,
        )
        self.assertIn(
            "if: github.event_name != 'pull_request' || (!github.event.pull_request.draft && github.event.action != 'closed' && github.event.pull_request.state != 'closed' && !github.event.pull_request.merged)",
            ci_text,
        )
        self.assertIn("assemble_apks: ${{ github.event_name != 'pull_request' }}", ci_text)
        self.assertNotIn("\n    paths:\n", ci_text)

        reusable_workflow = self._load_workflow_yaml(".github/workflows/reusable-verify.yml")
        preflight_steps = reusable_workflow["jobs"]["detect-changes"]["steps"]
        changes_step = next(step for step in preflight_steps if step.get("id") == "changes")
        changes_env = changes_step.get("env") or {}
        self.assertEqual(changes_env.get("PR_NUMBER"), "${{ github.event.pull_request.number }}")
        self.assertEqual(changes_env.get("PR_EVENT_STATE"), "${{ github.event.pull_request.state }}")
        self.assertEqual(changes_env.get("PR_EVENT_MERGED"), "${{ github.event.pull_request.merged }}")
        changes_script = str(changes_step.get("run") or "")
        self.assertIn("repos/${GITHUB_REPOSITORY}/pulls/${PR_NUMBER}", changes_script)

        # Execute the preflight change-detection guard against a closed/merged PR payload
        # and against a live-merged PR response from `gh api` to verify all downstream
        # verification outputs are forced to false before detect_ci_changes.py runs.
        with tempfile.TemporaryDirectory() as tmpdir:
            tmp_path = Path(tmpdir)
            out_payload = tmp_path / "payload.out"
            env_payload = os.environ.copy()
            env_payload.update(
                {
                    "GITHUB_EVENT_NAME": "pull_request",
                    "GITHUB_REPOSITORY": "Kaleaon/Linkpoint-Android",
                    "GITHUB_OUTPUT": str(out_payload),
                    "PR_NUMBER": "2624",
                    "PR_EVENT_STATE": "closed",
                    "PR_EVENT_MERGED": "true",
                    "MERGE_GROUP_BASE_SHA": "",
                }
            )
            proc_payload = subprocess.run(
                ["bash", "-e", "-c", changes_script],
                cwd=self.REPO_ROOT,
                env=env_payload,
                capture_output=True,
                text=True,
                check=False,
            )
            self.assertEqual(proc_payload.returncode, 0, msg=proc_payload.stderr)
            payload_outputs = dict(
                line.split("=", 1)
                for line in out_payload.read_text(encoding="utf-8").splitlines()
                if "=" in line
            )
            for key in (
                "code",
                "ci_helpers",
                "firestore_rules",
                "spotless",
                "spotless_full",
                "android_spotless",
                "core",
                "mockgrid",
                "jvm_gradle",
                "jvm_tests",
                "app",
                "wear",
                "filament_matc",
                "app_build",
                "app_instrumentation",
                "import_build",
                "benchmarks",
                "sensitive",
                "automerge_eligible",
            ):
                self.assertEqual(payload_outputs.get(key), "false", msg=f"Expected {key}=false for closed PR")
            self.assertEqual(payload_outputs.get("sensitive_categories"), "")

            fake_bin = tmp_path / "bin"
            fake_bin.mkdir()
            fake_gh = fake_bin / "gh"
            fake_gh.write_text("#!/usr/bin/env bash\nprintf 'closed\\ttrue\\n'\n", encoding="utf-8")
            fake_gh.chmod(0o755)
            out_live = tmp_path / "live.out"
            env_live = os.environ.copy()
            env_live.update(
                {
                    "PATH": f"{fake_bin}:{os.environ.get('PATH', '')}",
                    "GITHUB_EVENT_NAME": "pull_request",
                    "GITHUB_REPOSITORY": "Kaleaon/Linkpoint-Android",
                    "GITHUB_OUTPUT": str(out_live),
                    "PR_NUMBER": "2624",
                    "PR_EVENT_STATE": "open",
                    "PR_EVENT_MERGED": "false",
                    "MERGE_GROUP_BASE_SHA": "",
                }
            )
            proc_live = subprocess.run(
                ["bash", "-e", "-c", changes_script],
                cwd=self.REPO_ROOT,
                env=env_live,
                capture_output=True,
                text=True,
                check=False,
            )
            self.assertEqual(proc_live.returncode, 0, msg=proc_live.stderr)
            live_outputs = dict(
                line.split("=", 1)
                for line in out_live.read_text(encoding="utf-8").splitlines()
                if "=" in line
            )
            self.assertEqual(live_outputs.get("app"), "false")
            self.assertEqual(live_outputs.get("app_instrumentation"), "false")
            self.assertEqual(live_outputs.get("jvm_gradle"), "false")
            self.assertEqual(live_outputs.get("benchmarks"), "false")

        audit_text = (self.REPO_ROOT / ".github/workflows/pr-audit.yml").read_text(encoding="utf-8")
        self.assertIn("cron: '*/15 * * * *'", audit_text)
        self.assertNotIn("cron: '0 * * * *'", audit_text)
        self.assertIn("cancel-in-progress: false", audit_text)
        self.assertIn("workflow_dispatch:", audit_text)
        self.assertNotIn("workflow_run:", audit_text)
        self.assertNotIn("- CI", audit_text)
        self.assertNotIn("- Sensitive Path Gate", audit_text)
        self.assertNotIn("- OpenSim Live Tests", audit_text)

    def test_reusable_verify_guards_gradle_and_junit_steps_against_cancelled_runs(self) -> None:
        wf_path = self.REPO_ROOT / ".github/workflows/reusable-verify.yml"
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
        workflow = json.loads(ruby_extract.stdout)
        jobs = workflow.get("jobs", {})
        self.assertIsInstance(jobs, dict)

        gradle_steps: list[tuple[str, str, str]] = []
        gradle_no_daemon_by_job: dict[str, int] = {}
        junit_steps: list[tuple[str, str, str]] = []
        debug_lint_step: dict[str, object] | None = None
        release_lint_step: dict[str, object] | None = None

        for job_id, job in jobs.items():
            for step in job.get("steps", []):
                step_name = str(step.get("name") or "")
                step_run = str(step.get("run") or "")
                step_if = str(step.get("if") or "")
                if "./gradlew" in step_run:
                    build_invocations = step_run.count("./gradlew") - step_run.count("./gradlew --stop")
                    if build_invocations > 0:
                        gradle_steps.append((job_id, step_name, step_if))
                        self.assertNotIn(
                            "always()",
                            step_if,
                            f"Gradle step {job_id!r} / {step_name!r} must not use always() in its if condition",
                        )
                        if "--no-daemon" in step_run:
                            gradle_no_daemon_by_job[job_id] = gradle_no_daemon_by_job.get(job_id, 0) + build_invocations
                if "report_junit.py" in step_run:
                    junit_steps.append((job_id, step_name, step_if))
                if job_id == "app-lint-debug" and step_name == "Run Android Debug Lint":
                    debug_lint_step = step
                if job_id == "lib-lint-debug" and step_name == "Run Android Library Debug Lint":
                    lib_debug_lint_step = step
                if job_id == "app-lint-release" and step_name == "Run Android Release Lint":
                    release_lint_step = step

        self.assertGreater(len(gradle_steps), 0, "Expected at least one ./gradlew step in reusable-verify.yml")
        # app-checks runs app/library checks (with Project Isolation verification
        # consolidated into the primary invocation) and the non-PR verification
        # dependency cache warmup;
        # app-build reuses a single job-scoped Gradle daemon across assembleRelease and
        # the ARM64 instrumentation/benchmark task-graph --dry-run guard, then stops the
        # daemon with if: always() before cache pruning/saving;
        # app-macrobenchmark has a conditional blocking AAR metadata/assembly check (only when
        # inputs.instrumentation_non_blocking is true) plus managed-device tests that combine
        # those tasks on standard runs; benchmarks has pass 1 plus a conditional single-pass
        # p95-only confirmation rerun; wear-test-and-lint runs debug tasks with --no-daemon on
        # single-invocation runs and reuses a job-scoped --daemon (stopped before cache save)
        # across separate debug and release ./gradlew invocations on non-PR runs.
        expected_no_daemon_counts = {
            "app-checks": 2,
            "app-macrobenchmark": 2,
            "benchmarks": 2,
            "wear-test-and-lint": 2,
        }
        self.assertNotIn(
            "app-build",
            gradle_no_daemon_by_job,
            "app-build must reuse a job-scoped Gradle daemon across assembleRelease and the ARM64 dry-run",
        )
        for job_id, count in gradle_no_daemon_by_job.items():
            expected_count = expected_no_daemon_counts.get(job_id, 1)
            self.assertEqual(
                count,
                expected_count,
                f"Job {job_id!r} must invoke ./gradlew with --no-daemon {expected_count} time(s) (found {count})",
            )

        app_build_steps = jobs["app-build"].get("steps", [])
        app_build_restore = next(
            step
            for step in app_build_steps
            if step.get("id") == "restore-build-cache"
        )
        app_build_restore_keys = [
            line.strip()
            for line in str((app_build_restore.get("with") or {}).get("restore-keys") or "").splitlines()
            if line.strip()
        ]
        self.assertEqual(
            app_build_restore_keys,
            [
                "gradle-build-cache-v2-${{ runner.os }}-app-build-",
                "gradle-build-cache-v2-${{ runner.os }}-app-debug-",
                "gradle-build-cache-v2-${{ runner.os }}-core-",
            ],
        )
        app_build_gradle_idx, app_build_gradle_step = next(
            (idx, step)
            for idx, step in enumerate(app_build_steps)
            if step.get("id") == "app-build-gradle"
        )
        app_build_dry_run_idx, app_build_dry_run_step = next(
            (idx, step)
            for idx, step in enumerate(app_build_steps)
            if "--dry-run" in str(step.get("run") or "")
        )
        app_build_stop_idx, app_build_stop_step = next(
            (idx, step)
            for idx, step in enumerate(app_build_steps)
            if "./gradlew --stop" in str(step.get("run") or "")
        )
        app_build_prune_idx = next(
            idx
            for idx, step in enumerate(app_build_steps)
            if "prune_gradle_build_cache.py" in str(step.get("run") or "")
        )
        self.assertNotIn("--no-daemon", str(app_build_gradle_step.get("run") or ""))
        app_build_dry_run_cmd = str(app_build_dry_run_step.get("run") or "")
        self.assertNotIn("--no-daemon", app_build_dry_run_cmd)
        self.assertIn("-Dorg.gradle.unsafe.isolated-projects=false", app_build_dry_run_cmd)
        self.assertIn("--no-configuration-cache", app_build_dry_run_cmd)
        for task in (
            ":app:assembleDebug",
            ":app:assembleDebugAndroidTest",
            ":app:assembleBenchmark",
            ":macrobenchmark:assembleBenchmark",
        ):
            self.assertIn(task, app_build_dry_run_cmd)
        self.assertEqual(str(app_build_stop_step.get("if") or "").strip(), "always()")
        self.assertLess(app_build_gradle_idx, app_build_dry_run_idx)
        self.assertLess(app_build_dry_run_idx, app_build_stop_idx)
        self.assertLess(app_build_stop_idx, app_build_prune_idx)

        wear_tests_step = next(
            step
            for step in jobs["wear-test-and-lint"].get("steps", [])
            if step.get("id") == "wear-tests"
        )
        wear_tests_run = str(wear_tests_step.get("run") or "")
        self.assertIn('DAEMON_FLAG="--no-daemon"', wear_tests_run)
        self.assertIn('DAEMON_FLAG="--daemon"', wear_tests_run)
        self.assertIn("trap './gradlew --stop || true' EXIT", wear_tests_run)
        self.assertLess(
            wear_tests_run.index("./gradlew --stop", wear_tests_run.index('./gradlew "${RELEASE_ARGS[@]}"')),
            wear_tests_run.index('CONFIG_CACHE_AFTER="$(snapshot_config_cache)"'),
            "wear-tests must stop the job-scoped Gradle daemon before snapshotting configuration cache",
        )

        macrobenchmark_steps_by_id = {
            str(step.get("id") or ""): step
            for step in jobs["app-macrobenchmark"].get("steps", [])
            if step.get("id")
        }
        self.assertIn("app-macrobenchmark-check", macrobenchmark_steps_by_id)
        self.assertIn("app-macrobenchmark-tests", macrobenchmark_steps_by_id)

        macrobenchmark_check_step = macrobenchmark_steps_by_id["app-macrobenchmark-check"]
        self.assertEqual(
            macrobenchmark_check_step.get("if"),
            "${{ inputs.instrumentation_non_blocking }}",
        )
        macrobenchmark_check_run = str(macrobenchmark_check_step.get("run") or "")
        self.assertIn(":macrobenchmark:checkBenchmarkAarMetadata", macrobenchmark_check_run)
        self.assertIn(":macrobenchmark:assembleBenchmark", macrobenchmark_check_run)
        self.assertIn("--no-daemon", macrobenchmark_check_run)
        self.assertNotIn("always()", str(macrobenchmark_check_step.get("if") or ""))

        macrobenchmark_tests_step = macrobenchmark_steps_by_id["app-macrobenchmark-tests"]
        self.assertEqual(
            macrobenchmark_tests_step.get("env", {}).get("INSTRUMENTATION_NON_BLOCKING"),
            "${{ inputs.instrumentation_non_blocking }}",
        )
        macrobenchmark_tests_run = str(macrobenchmark_tests_step.get("run") or "")
        self.assertIn(":macrobenchmark:checkBenchmarkAarMetadata", macrobenchmark_tests_run)
        self.assertIn(":macrobenchmark:assembleBenchmark", macrobenchmark_tests_run)
        self.assertIn(":macrobenchmark:pixel6Api34AtdBenchmarkAndroidTest", macrobenchmark_tests_run)
        self.assertIn("--no-daemon", macrobenchmark_tests_run)
        self.assertNotIn("always()", str(macrobenchmark_tests_step.get("if") or ""))

        app_unit_runs = "\n".join(str(step.get("run") or "") for step in jobs["app-unit-tests"].get("steps", []))
        self.assertIn(":app:testDebugUnitTest", app_unit_runs)
        self.assertIn('"-Plinkpoint.testShardIndex=${SHARD_INDEX}"', app_unit_runs)
        self.assertIn("-Plinkpoint.testShardCount=4", app_unit_runs)
        self.assertIn("-Plinkpoint.excludeRoborazzi=true", app_unit_runs)
        self.assertNotIn(":app:verifyRoborazziDebug", app_unit_runs)
        self.assertNotIn(":app:lintDebug", app_unit_runs)
        self.assertNotIn(":app:lintRelease", app_unit_runs)

        app_roborazzi_runs = "\n".join(str(step.get("run") or "") for step in jobs["app-roborazzi"].get("steps", []))
        self.assertIn(":app:verifyRoborazziDebug", app_roborazzi_runs)
        self.assertIn("-Plinkpoint.roborazziOnly=true", app_roborazzi_runs)
        self.assertNotIn(":app:lintDebug", app_roborazzi_runs)
        self.assertNotIn(":app:lintRelease", app_roborazzi_runs)

        app_checks_runs = "\n".join(
            str(step.get("run") or "")
            for step in jobs["app-checks"].get("steps", [])
            if "--dry-run" not in str(step.get("run") or "")
        )
        self.assertNotIn(":app:testDebugUnitTest", app_checks_runs)
        self.assertNotIn(":app:lintDebug", app_checks_runs)
        self.assertNotIn(":app:lintRelease", app_checks_runs)

        core_runs = "\n".join(str(step.get("run") or "") for step in jobs["core-and-mockgrid"].get("steps", []))
        self.assertIn("spotlessCheck", core_runs)
        self.assertIn(":core:test", core_runs)
        self.assertIn(":mockgrid:test", core_runs)
        self.assertNotIn("--no-configuration-cache", core_runs)

        self.assertIn(
            "ci-helper-tests",
            jobs,
            "Expected dedicated parallel 'ci-helper-tests' job in reusable-verify.yml",
        )
        self.assertNotIn(
            "sensitive-path-gate",
            jobs,
            "sensitive-path-gate must live in dedicated .github/workflows/sensitive-path-gate.yml so unapproved sensitive PRs still run downstream verification and review events re-evaluate in seconds",
        )
        detect_job = jobs.get("detect-changes", {})
        self.assertEqual(detect_job.get("name"), "Detect Changes")
        self.assertNotIn("if", detect_job)
        guardrails_job = jobs.get("repo-guardrails", {})
        self.assertEqual(guardrails_job.get("name"), "Repo Guardrails")
        self.assertNotIn("if", guardrails_job)
        root_steps = detect_job.get("steps", []) + guardrails_job.get("steps", [])
        root_helper_steps = [
            step
            for step in root_steps
            if "unittest discover" in str(step.get("run") or "")
            or "run_helper_tests.py" in str(step.get("run") or "")
        ]
        self.assertEqual(root_helper_steps, [])

        helper_job = jobs.get("ci-helper-tests", {})
        self.assertEqual(helper_job.get("needs"), ["detect-changes"])
        self.assertEqual(
            helper_job.get("if"),
            "needs.detect-changes.outputs.ci_helpers == 'true' || github.event_name != 'pull_request'",
        )
        helper_steps = [
            step
            for step in helper_job.get("steps", [])
            if "python3 tools/ci/run_helper_tests.py" in str(step.get("run") or "")
        ]
        self.assertEqual(len(helper_steps), 1)
        self.assertIn("::stop-commands::", str(helper_steps[0].get("run") or ""))
        sensitive_gate_wf = json.loads(
            subprocess.check_output(
                [
                    "ruby",
                    "-ryaml",
                    "-rjson",
                    "-e",
                    'puts JSON.generate(YAML.safe_load(File.read(ARGV[0]), permitted_classes: [Symbol], aliases: true))',
                    str(self.REPO_ROOT / ".github/workflows/reusable-sensitive-path-gate.yml"),
                ],
                text=True,
            )
        )
        sensitive_gate_job = sensitive_gate_wf.get("jobs", {}).get("sensitive-path-gate", {})
        self.assertEqual(sensitive_gate_job.get("name"), "Sensitive Path Gate")

        self.assertIn("app-compile-debug", jobs, "Expected dedicated 'app-compile-debug' warm-up job in reusable-verify.yml")
        self.assertEqual(jobs["app-compile-debug"].get("needs"), ["detect-changes"])
        self.assertEqual(
            jobs["app-compile-debug"].get("if"),
            "needs.detect-changes.outputs.app == 'true'",
        )

        self.assertIn("app-lint-debug", jobs, "Expected dedicated parallel 'app-lint-debug' job in reusable-verify.yml")
        self.assertEqual(jobs["app-lint-debug"].get("needs"), ["detect-changes", "app-compile-debug"])
        self.assertEqual(
            jobs["app-lint-debug"].get("if"),
            "needs.detect-changes.outputs.app == 'true'",
        )
        debug_lint_uses = [str(step.get("uses") or "") for step in jobs["app-lint-debug"].get("steps", [])]
        self.assertIn("./.github/actions/setup-android-sdk", debug_lint_uses)
        self.assertNotIn("./.github/actions/setup-filament-matc", debug_lint_uses)
        self.assertIsNotNone(debug_lint_step, "Expected 'Run Android Debug Lint' step in app-lint-debug")
        assert debug_lint_step is not None
        debug_lint_run = str(debug_lint_step.get("run") or "")
        self.assertIn(":app:lintDebug", debug_lint_run)
        for lib_task in (
            ":viewer-contracts:lintDebug",
            ":world:lintDebug",
            ":viewer-data:lintDebug",
            ":media-audio:lintDebug",
            ":viewer-host:lintDebug",
            ":viewer-theme:lintDebug",
            ":viewer-ui-state:lintDebug",
        ):
            self.assertNotIn(lib_task, debug_lint_run)

        self.assertIn("lib-lint-debug", jobs, "Expected dedicated parallel 'lib-lint-debug' job in reusable-verify.yml")
        self.assertEqual(jobs["lib-lint-debug"].get("needs"), ["detect-changes", "app-compile-debug"])
        self.assertEqual(
            jobs["lib-lint-debug"].get("if"),
            "needs.detect-changes.outputs.app == 'true'",
        )
        lib_debug_lint_uses = [str(step.get("uses") or "") for step in jobs["lib-lint-debug"].get("steps", [])]
        self.assertIn("./.github/actions/setup-android-sdk", lib_debug_lint_uses)
        self.assertNotIn("./.github/actions/setup-filament-matc", lib_debug_lint_uses)
        self.assertIsNotNone(lib_debug_lint_step, "Expected 'Run Android Library Debug Lint' step in lib-lint-debug")
        assert lib_debug_lint_step is not None
        lib_debug_lint_run = str(lib_debug_lint_step.get("run") or "")
        for task in (
            ":viewer-contracts:lintDebug",
            ":world:lintDebug",
            ":viewer-data:lintDebug",
            ":media-audio:lintDebug",
            ":viewer-host:lintDebug",
            ":viewer-theme:lintDebug",
            ":viewer-ui-state:lintDebug",
        ):
            self.assertIn(task, lib_debug_lint_run)
        self.assertNotIn(":app:lintDebug", lib_debug_lint_run)

        fast_wave_needs = [
            "ci-helper-tests",
            "android-spotless",
            "app-compile-debug",
            "app-checks",
            "lib-unit-tests",
            "app-benchmark-dex-check",
            "app-unit-tests",
            "app-roborazzi",
            "app-lint-debug",
            "lib-lint-debug",
        ]
        fast_wave_if = " && ".join(
            f"(needs.{job_id}.result == 'success' || needs.{job_id}.result == 'skipped')"
            for job_id in fast_wave_needs
        )
        self.assertIn("app-lint-release", jobs, "Expected dedicated Stage 2 'app-lint-release' job in reusable-verify.yml")
        self.assertEqual(
            jobs["app-lint-release"].get("needs"),
            ["detect-changes", *fast_wave_needs, "app-build"],
        )
        self.assertEqual(
            jobs["app-lint-release"].get("if"),
            f"${{{{ !cancelled() && needs.detect-changes.result == 'success' && {fast_wave_if} && (needs.app-build.result == 'success' || needs.app-build.result == 'skipped') && github.event_name != 'pull_request' && needs.detect-changes.outputs.app == 'true' }}}}",
        )
        release_lint_uses = [str(step.get("uses") or "") for step in jobs["app-lint-release"].get("steps", [])]
        self.assertIn("./.github/actions/setup-android-sdk", release_lint_uses)
        self.assertNotIn("./.github/actions/setup-filament-matc", release_lint_uses)
        self.assertEqual(
            jobs["app-build"].get("needs"),
            ["detect-changes", *fast_wave_needs],
        )
        self.assertEqual(
            jobs["app-build"].get("if"),
            f"${{{{ !cancelled() && needs.detect-changes.result == 'success' && {fast_wave_if} && inputs.assemble_apks && needs.detect-changes.outputs.app_build == 'true' }}}}",
        )
        self.assertEqual(
            jobs["app-instrumentation"].get("needs"),
            ["detect-changes", *fast_wave_needs],
        )
        self.assertEqual(
            jobs["app-instrumentation"].get("if"),
            f"${{{{ !cancelled() && needs.detect-changes.result == 'success' && {fast_wave_if} && (needs.detect-changes.outputs.app_instrumentation == 'true' || (github.event_name != 'pull_request' && needs.detect-changes.outputs.app == 'true')) }}}}",
        )
        self.assertIn("app-macrobenchmark", jobs, "Expected dedicated Stage 2 'app-macrobenchmark' job in reusable-verify.yml")
        self.assertEqual(
            jobs["app-macrobenchmark"].get("needs"),
            ["detect-changes", *fast_wave_needs],
        )
        self.assertEqual(
            jobs["app-macrobenchmark"].get("if"),
            f"${{{{ !cancelled() && needs.detect-changes.result == 'success' && {fast_wave_if} && (needs.detect-changes.outputs.app_instrumentation == 'true' || (github.event_name != 'pull_request' && needs.detect-changes.outputs.app == 'true')) }}}}",
        )
        self.assertEqual(
            jobs["benchmarks"].get("needs"),
            [
                "detect-changes",
                "ci-helper-tests",
                "core-and-mockgrid",
                "android-spotless",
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
            jobs["benchmarks"].get("if"),
            "${{ !cancelled() && needs.detect-changes.result == 'success' && (needs.ci-helper-tests.result == 'success' || needs.ci-helper-tests.result == 'skipped') && (needs.core-and-mockgrid.result == 'success' || needs.core-and-mockgrid.result == 'skipped') && (needs.android-spotless.result == 'success' || needs.android-spotless.result == 'skipped') && (needs.app-compile-debug.result == 'success' || needs.app-compile-debug.result == 'skipped') && (needs.app-checks.result == 'success' || needs.app-checks.result == 'skipped') && (needs.lib-unit-tests.result == 'success' || needs.lib-unit-tests.result == 'skipped') && (needs.app-benchmark-dex-check.result == 'success' || needs.app-benchmark-dex-check.result == 'skipped') && (needs.app-unit-tests.result == 'success' || needs.app-unit-tests.result == 'skipped') && (needs.app-roborazzi.result == 'success' || needs.app-roborazzi.result == 'skipped') && (needs.app-lint-debug.result == 'success' || needs.app-lint-debug.result == 'skipped') && (needs.lib-lint-debug.result == 'success' || needs.lib-lint-debug.result == 'skipped') && needs.detect-changes.outputs.benchmarks == 'true' }}",
        )
        self.assertIsNotNone(release_lint_step, "Expected 'Run Android Release Lint' step in app-lint-release")
        assert release_lint_step is not None
        self.assertIn(":app:lintRelease", str(release_lint_step.get("run") or ""))

        verify_gate_needs = jobs.get("verify-gate", {}).get("needs", [])
        self.assertIn("ci-helper-tests", verify_gate_needs)
        self.assertIn("android-spotless", verify_gate_needs)
        self.assertNotIn("sensitive-path-gate", verify_gate_needs)
        self.assertIn("app-compile-debug", verify_gate_needs)
        self.assertIn("app-checks", verify_gate_needs)
        self.assertIn("lib-unit-tests", verify_gate_needs)
        self.assertIn("app-benchmark-dex-check", verify_gate_needs)
        self.assertIn("app-unit-tests", verify_gate_needs)
        self.assertIn("app-roborazzi", verify_gate_needs)
        self.assertIn("lib-lint-debug", verify_gate_needs)
        self.assertIn("app-lint-debug", verify_gate_needs)
        self.assertIn("app-lint-release", verify_gate_needs)
        self.assertIn("app-macrobenchmark", verify_gate_needs)
        verify_gate_steps = jobs["verify-gate"].get("steps", [])
        verify_gate_env = verify_gate_steps[0].get("env", {}) if verify_gate_steps else {}
        self.assertEqual(
            verify_gate_env.get("RUN_LIB_LINT_DEBUG"),
            "${{ needs.detect-changes.outputs.app == 'true' }}",
        )
        self.assertEqual(
            verify_gate_env.get("RUN_APP_COMPILE_DEBUG"),
            "${{ needs.detect-changes.outputs.app == 'true' }}",
        )
        self.assertEqual(
            verify_gate_env.get("RUN_APP_ROBORAZZI"),
            "${{ needs.detect-changes.outputs.app == 'true' }}",
        )
        self.assertEqual(
            verify_gate_env.get("RUN_APP_LINT_DEBUG"),
            "${{ needs.detect-changes.outputs.app == 'true' }}",
        )
        verify_gate_runs = "\n".join(str(step.get("run") or "") for step in verify_gate_steps)
        self.assertIn('check_job "app-compile-debug"', verify_gate_runs)
        self.assertIn('check_job "app-checks"', verify_gate_runs)
        self.assertIn('check_job "lib-unit-tests"', verify_gate_runs)
        self.assertIn('check_job "app-benchmark-dex-check"', verify_gate_runs)
        self.assertIn('check_job "app-unit-tests"', verify_gate_runs)
        self.assertIn('check_job "app-roborazzi"', verify_gate_runs)
        self.assertIn('check_job "lib-lint-debug"', verify_gate_runs)
        self.assertIn('check_job "app-lint-debug"', verify_gate_runs)
        self.assertIn('check_job "app-lint-release"', verify_gate_runs)
        self.assertIn('check_job "app-macrobenchmark"', verify_gate_runs)
        self.assertIn('check_job "ci-helper-tests"', verify_gate_runs)

        self.assertEqual(len(junit_steps), 7, f"Expected 7 JUnit report steps in reusable-verify.yml, got {junit_steps}")
        self.assertEqual(
            junit_steps,
            [
                (
                    "core-and-mockgrid",
                    "Publish core & mockgrid JUnit test report",
                    "${{ !cancelled() && needs.detect-changes.outputs.jvm_tests == 'true' && steps.core-mockgrid-tests.outcome != 'skipped' }}",
                ),
                (
                    "lib-unit-tests",
                    "Publish library JUnit test report",
                    "${{ !cancelled() && steps.lib-unit-tests.outcome != 'skipped' }}",
                ),
                (
                    "app-unit-tests",
                    "Publish app JUnit test report",
                    "${{ !cancelled() && steps.app-unit-tests.outcome != 'skipped' }}",
                ),
                (
                    "app-roborazzi",
                    "Publish Roborazzi JUnit test report",
                    "${{ !cancelled() && steps.app-roborazzi.outcome != 'skipped' }}",
                ),
                (
                    "app-instrumentation",
                    "Publish instrumentation JUnit test report",
                    "${{ !cancelled() && steps.app-instrumentation-tests.outcome != 'skipped' }}",
                ),
                (
                    "app-macrobenchmark",
                    "Publish macrobenchmark JUnit test report",
                    "${{ !cancelled() && steps.app-macrobenchmark-tests.outcome != 'skipped' }}",
                ),
                (
                    "wear-test-and-lint",
                    "Publish wear JUnit test report",
                    "${{ !cancelled() && steps.wear-tests.outcome != 'skipped' }}",
                ),
            ],
        )
        for job_id, step_name, step_if in junit_steps:
            self.assertIn(
                "!cancelled()",
                step_if,
                f"JUnit report step {job_id!r} / {step_name!r} must guard on !cancelled()",
            )
            self.assertNotIn(
                "always()",
                step_if,
                f"JUnit report step {job_id!r} / {step_name!r} must not use always()",
            )

        lib_unit_upload_steps = [
            step
            for step in jobs["lib-unit-tests"].get("steps", [])
            if step.get("name") == "Upload library JUnit XML reports"
        ]
        self.assertEqual(len(lib_unit_upload_steps), 1)
        self.assertEqual(
            str(lib_unit_upload_steps[0].get("if") or ""),
            "failure() || cancelled()",
        )

        app_unit_upload_steps = [
            step
            for step in jobs["app-unit-tests"].get("steps", [])
            if step.get("name") == "Upload app JUnit XML reports"
        ]
        self.assertEqual(len(app_unit_upload_steps), 1)
        self.assertEqual(
            str(app_unit_upload_steps[0].get("if") or ""),
            "failure() || cancelled()",
        )

        debug_lint_upload_steps = [
            step
            for step in jobs["app-lint-debug"].get("steps", [])
            if step.get("name") == "Upload Android Debug Lint reports"
        ]
        self.assertEqual(len(debug_lint_upload_steps), 1)
        self.assertEqual(
            str(debug_lint_upload_steps[0].get("if") or ""),
            "failure() || cancelled()",
        )

        lib_debug_lint_upload_steps = [
            step
            for step in jobs["lib-lint-debug"].get("steps", [])
            if step.get("name") == "Upload Android Library Debug Lint reports"
        ]
        self.assertEqual(len(lib_debug_lint_upload_steps), 1)
        self.assertEqual(
            str(lib_debug_lint_upload_steps[0].get("if") or ""),
            "failure() || cancelled()",
        )

        release_lint_upload_steps = [
            step
            for step in jobs["app-lint-release"].get("steps", [])
            if step.get("name") == "Upload Android Release Lint reports"
        ]
        self.assertEqual(len(release_lint_upload_steps), 1)
        self.assertEqual(
            str(release_lint_upload_steps[0].get("if") or ""),
            "failure() || cancelled()",
        )

        verify_gate_if = str(jobs.get("verify-gate", {}).get("if") or "")
        self.assertIn(
            "!cancelled()",
            verify_gate_if,
            "verify-gate job must guard on !cancelled() for required status reporting",
        )
        self.assertNotIn(
            "always()",
            verify_gate_if,
            "verify-gate job must not use always()",
        )

        preflight_outputs = jobs.get("detect-changes", {}).get("outputs", {})
        self.assertEqual(
            preflight_outputs.get("wear"),
            "${{ steps.changes.outputs.wear || 'false' }}",
        )
        wear_job = jobs.get("wear-test-and-lint")
        self.assertIsInstance(wear_job, dict)
        assert isinstance(wear_job, dict)
        self.assertEqual(wear_job.get("needs"), ["detect-changes"])
        self.assertEqual(
            wear_job.get("if"),
            "needs.detect-changes.outputs.wear == 'true'",
        )
        wear_steps = wear_job.get("steps", [])
        wear_uses = [str(step.get("uses") or "") for step in wear_steps]
        self.assertIn("./.github/actions/setup-android-sdk", wear_uses)
        self.assertNotIn("./.github/actions/setup-filament-matc", wear_uses)
        wear_runs = "\n".join(str(step.get("run") or "") for step in wear_steps)
        self.assertIn(":wear:testDebugUnitTest", wear_runs)
        self.assertIn(":wear:checkDebugAarMetadata", wear_runs)
        self.assertIn(":wear:lintDebug", wear_runs)
        self.assertIn(":wear:checkReleaseAarMetadata", wear_runs)
        self.assertIn(":wear:lintRelease", wear_runs)
        self.assertIn(":wear:assembleRelease", wear_runs)
        self.assertIn("--dependency-verification=strict", wear_runs)
        self.assertIn("wear/build/test-results/testDebugUnitTest", wear_runs)
        wear_upload_steps = [
            step
            for step in wear_steps
            if step.get("name") == "Upload wear JUnit XML and Android Lint reports"
        ]
        self.assertEqual(len(wear_upload_steps), 1)
        self.assertEqual(
            str(wear_upload_steps[0].get("if") or ""),
            "failure() || cancelled()",
        )

        self.assertEqual(
            preflight_outputs.get("import_build"),
            "${{ steps.changes.outputs.import_build || 'false' }}",
        )
        import_build_job = jobs.get("import-build-compile")
        self.assertIsInstance(import_build_job, dict)
        assert isinstance(import_build_job, dict)
        self.assertEqual(
            import_build_job.get("needs"),
            ["detect-changes", *fast_wave_needs],
        )
        self.assertEqual(
            import_build_job.get("if"),
            f"${{{{ !cancelled() && needs.detect-changes.result == 'success' && {fast_wave_if} && needs.detect-changes.outputs.import_build == 'true' }}}}",
        )
        import_steps = import_build_job.get("steps", [])
        import_runs = "\n".join(str(step.get("run") or "") for step in import_steps)
        self.assertIn("tools/ci/export_sync_branches.py", import_runs)
        self.assertNotIn("--max-import-files", import_runs)
        self.assertIn(":app:assembleDebug", import_runs)
        self.assertIn("app/build/outputs/apk/debug/app-debug.apk", import_runs)
        self.assertIn("zipfile.ZipFile", import_runs)
        self.assertIn("--dependency-verification=strict", import_runs)

        verify_gate_needs = jobs.get("verify-gate", {}).get("needs", [])
        self.assertIn("wear-test-and-lint", verify_gate_needs)
        self.assertIn("import-build-compile", verify_gate_needs)
        verify_gate_run = "\n".join(
            str(step.get("run") or "") for step in jobs.get("verify-gate", {}).get("steps", [])
        )
        self.assertIn('check_job "wear-test-and-lint"', verify_gate_run)
        self.assertIn('check_job "import-build-compile"', verify_gate_run)

    def test_reusable_verify_runs_unratcheted_spotless_on_merge_group_and_main_push(self) -> None:
        wf_path = self.REPO_ROOT / ".github/workflows/reusable-verify.yml"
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
        workflow = json.loads(ruby_extract.stdout)
        preflight_outputs = workflow["jobs"]["detect-changes"]["outputs"]
        self.assertEqual(
            preflight_outputs.get("spotless_full"),
            "${{ steps.changes.outputs.spotless_full || 'false' }}",
        )
        core_steps = workflow["jobs"]["core-and-mockgrid"]["steps"]
        spotless_step = next(
            step for step in core_steps if step.get("id") == "core-mockgrid-tests"
        )
        self.assertEqual(
            spotless_step.get("env", {}).get("SPOTLESS_FULL"),
            "${{ needs.detect-changes.outputs.spotless_full }}",
        )
        script = str(spotless_step["run"])
        marker = 'if [ "${RUN_CORE}" = "true" ]; then'
        self.assertIn(marker, script)
        spotless_prefix = script.split(marker, 1)[0] + '\nprintf "RATCHET_FROM=%s\\nARGS=%s\\n" "${RATCHET_FROM}" "${GRADLE_ARGS[*]}"\n'

        with tempfile.TemporaryDirectory() as tmp:
            repo = Path(tmp) / "repo"
            repo.mkdir()
            git_env = {
                **os.environ,
                "GIT_AUTHOR_NAME": "Test",
                "GIT_AUTHOR_EMAIL": "test@example.com",
                "GIT_COMMITTER_NAME": "Test",
                "GIT_COMMITTER_EMAIL": "test@example.com",
            }
            subprocess.check_call(["git", "init", "-b", "main"], cwd=repo, stdout=subprocess.DEVNULL)
            (repo / "a.txt").write_text("base\n", encoding="utf-8")
            subprocess.check_call(["git", "add", "a.txt"], cwd=repo, stdout=subprocess.DEVNULL)
            subprocess.check_call(["git", "commit", "-m", "base"], cwd=repo, env=git_env, stdout=subprocess.DEVNULL)
            base_sha = subprocess.check_output(["git", "rev-parse", "HEAD"], cwd=repo, text=True).strip()

            subprocess.check_call(["git", "checkout", "-b", "feature"], cwd=repo, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
            (repo / "b.txt").write_text("feature\n", encoding="utf-8")
            subprocess.check_call(["git", "add", "b.txt"], cwd=repo, stdout=subprocess.DEVNULL)
            subprocess.check_call(["git", "commit", "-m", "feature"], cwd=repo, env=git_env, stdout=subprocess.DEVNULL)
            head_sha = subprocess.check_output(["git", "rev-parse", "HEAD"], cwd=repo, text=True).strip()

            subprocess.check_call(["git", "checkout", "main"], cwd=repo, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
            subprocess.check_call(["git", "merge", "--no-ff", "feature", "-m", "merge pr"], cwd=repo, env=git_env, stdout=subprocess.DEVNULL)

            def run_case(extra_env: dict[str, str]) -> str:
                env = {
                    **os.environ,
                    "RUN_SPOTLESS": "true",
                    "PR_BASE_SHA": "",
                    "PR_HEAD_SHA": "",
                    "PUSH_BEFORE": "",
                    "GITHUB_REF": "",
                    **extra_env,
                }
                proc = subprocess.run(
                    ["bash", "-euo", "pipefail", "-c", spotless_prefix],
                    cwd=repo,
                    env=env,
                    capture_output=True,
                    text=True,
                    check=True,
                )
                return proc.stdout

            for event_name, ref in (
                ("schedule", "refs/heads/main"),
                ("workflow_dispatch", "refs/heads/main"),
                ("merge_group", "refs/heads/gh-readonly-queue/main/pr-1-abc"),
                ("push", "refs/heads/main"),
            ):
                with self.subTest(unratcheted_event=event_name, ref=ref):
                    out = run_case({
                        "GITHUB_EVENT_NAME": event_name,
                        "GITHUB_REF": ref,
                        "PUSH_BEFORE": base_sha,
                    })
                    self.assertIn("Running Spotless in full-repository mode (unratcheted)", out)
                    self.assertIn("RATCHET_FROM=none", out)
                    self.assertIn("ARGS=spotlessCheck -PspotlessRatchetFrom=none", out)

            pr_merge_out = run_case({
                "GITHUB_EVENT_NAME": "pull_request",
                "PR_BASE_SHA": base_sha,
                "PR_HEAD_SHA": head_sha,
                "SPOTLESS_FULL": "false",
            })
            self.assertIn(f"Running Spotless (ratcheted from {base_sha})", pr_merge_out)
            self.assertIn(f"RATCHET_FROM={base_sha}", pr_merge_out)

            pr_formatter_config_out = run_case({
                "GITHUB_EVENT_NAME": "pull_request",
                "PR_BASE_SHA": base_sha,
                "PR_HEAD_SHA": head_sha,
                "SPOTLESS_FULL": "true",
            })
            self.assertIn("Running Spotless in full-repository mode (unratcheted)", pr_formatter_config_out)
            self.assertIn("RATCHET_FROM=none", pr_formatter_config_out)
            self.assertIn("ARGS=spotlessCheck -PspotlessRatchetFrom=none", pr_formatter_config_out)

            non_main_push_out = run_case({
                "GITHUB_EVENT_NAME": "push",
                "GITHUB_REF": "refs/heads/feature",
                "PUSH_BEFORE": base_sha,
            })
            self.assertIn(f"Running Spotless (ratcheted from {base_sha})", non_main_push_out)
            self.assertIn(f"RATCHET_FROM={base_sha}", non_main_push_out)

    def test_app_build_excludes_lint_vital_release_while_app_lint_release_runs_full_lint(self) -> None:
        wf_path = self.REPO_ROOT / ".github/workflows/reusable-verify.yml"
        ci_path = self.REPO_ROOT / ".github/workflows/ci.yml"
        ruby_extract = subprocess.run(
            [
                "ruby",
                "-ryaml",
                "-rjson",
                "-e",
                (
                    'out = ARGV.map { |p| YAML.safe_load(File.read(p, encoding: "UTF-8"), '
                    "permitted_classes: [Symbol], aliases: true) }; "
                    "puts JSON.generate(out)"
                ),
                str(wf_path),
                str(ci_path),
            ],
            capture_output=True,
            text=True,
            check=True,
        )
        workflow, ci_workflow = json.loads(ruby_extract.stdout)
        jobs = workflow["jobs"]

        app_build_runs = [
            str(step.get("run") or "")
            for step in jobs["app-build"]["steps"]
            if isinstance(step, dict) and "./gradlew" in str(step.get("run") or "")
        ]
        self.assertTrue(app_build_runs, "Expected a ./gradlew step in app-build")
        app_build_cmd = " ".join(app_build_runs)
        self.assertIn(":app:checkReleaseAarMetadata", app_build_cmd)
        self.assertIn(":app:assembleRelease", app_build_cmd)
        self.assertRegex(app_build_cmd, r"(?:^|\s)-x\s+lintVitalRelease(?:\s|$)")
        self.assertNotIn("-x :app:lintVitalRelease", app_build_cmd)

        app_lint_runs = [
            str(step.get("run") or "")
            for step in jobs["app-lint-release"]["steps"]
            if isinstance(step, dict) and "./gradlew" in str(step.get("run") or "")
        ]
        self.assertTrue(app_lint_runs, "Expected a ./gradlew step in app-lint-release")
        app_lint_cmd = " ".join(app_lint_runs)
        self.assertIn(":app:lintRelease", app_lint_cmd)

        self.assertIn("app-lint-release", jobs["verify-gate"]["needs"])
        ci_assemble_apks = str(ci_workflow["jobs"]["verify"]["with"]["assemble_apks"])
        self.assertIn("github.event_name != 'pull_request'", ci_assemble_apks)

    def _collect_gmd_workflow_inputs(self) -> tuple[set[str], set[str]]:
        workflow = self._load_workflow_yaml(".github/workflows/reusable-verify.yml")
        jobs = workflow["jobs"]
        script_re = re.compile(r"\b(tools/ci/[A-Za-z0-9_.-]+\.py)\b")
        baseline_re = re.compile(r"\b(tools/ci/[A-Za-z0-9_.-]+\.json)\b")

        discovered_scripts: set[str] = set()
        discovered_baselines: set[str] = set()
        for job_name in ("app-instrumentation", "app-macrobenchmark"):
            steps = jobs[job_name]["steps"]
            for step in steps:
                if not isinstance(step, dict):
                    continue
                run_script = str(step.get("run") or "")
                discovered_scripts.update(script_re.findall(run_script))
                discovered_baselines.update(baseline_re.findall(run_script))
        return discovered_scripts, discovered_baselines

    def _find_uncovered_gmd_workflow_inputs(self) -> list[str]:
        allowlist = frozenset({"tools/ci/report_junit.py"})
        scripts, baselines = self._collect_gmd_workflow_inputs()
        all_inputs = scripts | baselines
        self.assertTrue(
            all_inputs - allowlist,
            "Expected app-instrumentation and app-macrobenchmark to invoke at least one blocking tools/ci script or baseline",
        )
        uncovered: list[str] = []
        for rel_path in sorted(all_inputs - allowlist):
            flags = detector.classify_changed_files([rel_path])
            if not flags["app_instrumentation"]:
                uncovered.append(rel_path)
        return uncovered

    def test_gmd_workflow_scripts_and_baselines_trigger_app_instrumentation(self) -> None:
        allowlist = frozenset({"tools/ci/report_junit.py"})
        scripts, baselines = self._collect_gmd_workflow_inputs()
        all_inputs = scripts | baselines

        for rel_path in sorted(all_inputs):
            self.assertTrue(
                (self.REPO_ROOT / rel_path).is_file(),
                f"GMD workflow input referenced by reusable-verify.yml does not exist: {rel_path}",
            )

        for allowlisted_path in sorted(allowlist):
            self.assertIn(
                allowlisted_path,
                all_inputs,
                f"Stale allowlist entry not referenced by GMD jobs in reusable-verify.yml: {allowlisted_path}",
            )
            self.assertFalse(
                detector.classify_changed_files([allowlisted_path])["app_instrumentation"],
                f"Expected allowlisted helper {allowlisted_path} to keep app_instrumentation=False",
            )
        uncovered = self._find_uncovered_gmd_workflow_inputs()
        self.assertEqual(
            uncovered,
            [],
            "Blocking tools/ci scripts and JSON config or baseline files used by app-instrumentation / "
            f"app-macrobenchmark must trigger app_instrumentation=True (update APP_INSTRUMENTATION_RE): {uncovered}",
        )

    def test_gmd_workflow_input_parity_fails_when_blocking_input_omitted(self) -> None:
        blocking_rules = (
            ("tools/ci/macrobenchmark_baseline.json", r"|tools/ci/macrobenchmark_baseline\.json$"),
            ("tools/ci/device_baseline_ratchet.py", r"|tools/ci/device_baseline_ratchet\.py$"),
            ("tools/ci/device_baseline_ratchet.json", r"|tools/ci/device_baseline_ratchet\.json$"),
            ("tools/ci/pss_soak_baseline.json", r"|tools/ci/pss_soak_baseline\.json$"),
            ("tools/ci/report_pss_soak.py", r"|tools/ci/report_pss_soak\.py$"),
            ("tools/ci/thermal_stability_baseline.json", r"|tools/ci/thermal_stability_baseline\.json$"),
            ("tools/ci/verify_thermal_stability_report.py", r"|tools/ci/verify_thermal_stability_report\.py$"),
            ("tools/ci/report_benchmarks.py", r"|tools/ci/report_benchmarks\.py$"),
        )
        for rel_path, rule_fragment in blocking_rules:
            with self.subTest(omitted_input=rel_path):
                narrowed_pattern = detector.APP_INSTRUMENTATION_RE.pattern.replace(rule_fragment, "")
                self.assertNotEqual(
                    narrowed_pattern,
                    detector.APP_INSTRUMENTATION_RE.pattern,
                    f"Expected APP_INSTRUMENTATION_RE to include {rule_fragment}",
                )
                with mock.patch.object(detector, "APP_INSTRUMENTATION_RE", re.compile(narrowed_pattern)):
                    uncovered = self._find_uncovered_gmd_workflow_inputs()
                self.assertIn(
                    rel_path,
                    uncovered,
                    f"Expected parity check to report {rel_path} as uncovered when omitted, got: {uncovered}",
                )

    def test_ccache_matc_hardening_and_native_occlusion_wiring(self) -> None:
        setup_ccache = self._load_workflow_yaml(".github/actions/setup-ccache/action.yml")
        install_steps = [
            step
            for step in setup_ccache["runs"]["steps"]
            if isinstance(step, dict) and step.get("id") == "install-ccache"
        ]
        self.assertEqual(len(install_steps), 1)
        self.assertIn("CCACHE_COMPILERCHECK=content", str(install_steps[0].get("run") or ""))

        reusable = self._load_workflow_yaml(".github/workflows/reusable-verify.yml")
        jobs = reusable["jobs"]

        compile_steps = jobs["app-compile-debug"]["steps"]
        compile_uses = [str(step.get("uses") or "") for step in compile_steps if isinstance(step, dict)]
        self.assertIn("./.github/actions/setup-filament-matc", compile_uses)
        compile_gradle = [
            str(step.get("run") or "")
            for step in compile_steps
            if isinstance(step, dict) and step.get("id") == "app-compile-debug"
        ]
        self.assertEqual(len(compile_gradle), 1)
        self.assertIn(":app:compileFilamentMaterials", compile_gradle[0])

        checks_steps = jobs["app-checks"]["steps"]
        checks_matc_steps = [
            step
            for step in checks_steps
            if isinstance(step, dict) and step.get("uses") == "./.github/actions/setup-filament-matc"
        ]
        self.assertEqual(len(checks_matc_steps), 0)
        checks_gradle = [
            str(step.get("run") or "")
            for step in checks_steps
            if isinstance(step, dict) and step.get("id") == "app-checks"
        ]
        self.assertEqual(len(checks_gradle), 1)
        self.assertIn(":app:testNativeOcclusion", checks_gradle[0])

        spotless_apply = self._load_workflow_yaml(".github/workflows/spotless-apply.yml")
        spotless_uses = [
            str(step.get("uses") or "")
            for step in spotless_apply["jobs"]["apply"]["steps"]
            if isinstance(step, dict)
        ]
        self.assertNotIn("./.github/actions/setup-filament-matc", spotless_uses)


class AndroidTestInstrumentationParityTest(unittest.TestCase):
    REPO_ROOT = Path(__file__).resolve().parents[2]
    MAIN_KOTLIN_ROOT = REPO_ROOT / "app/src/main/kotlin"
    ANDROID_TEST_ROOT = REPO_ROOT / "app/src/androidTest"
    MACROBENCHMARK_ROOT = REPO_ROOT / "macrobenchmark/src"
    _TRACKED_PACKAGE_PREFIXES = ("app.linkpoint.viewer", "app.linkpoint.core")

    _KOTLIN_NON_CODE_RE = re.compile(
        r'"""[\s\S]*?"""'
        r'|"(?:\\.|[^"\\])*"'
        r"|'(?:\\.|[^'\\])*'"
        r"|/\*[\s\S]*?\*/"
        r"|//[^\n]*"
    )
    _PACKAGE_RE = re.compile(r"^\s*package\s+([\w.]+)", re.M)
    _IMPORT_ALL_RE = re.compile(
        r"^\s*import\s+([\w.]+)\.(\*|[A-Za-z_]\w*)(?:\s+as\s+([A-Za-z_]\w*))?\s*$",
        re.M,
    )
    _TOP_LEVEL_TYPE_RE = re.compile(
        r"^(?:@\w+(?:\([^)]*\))?\s+)*"
        r"(?:(?:public|internal|private|sealed|data|value|inline|abstract|open|final|enum|annotation|expect|actual|fun)\s+)*"
        r"(?:class|interface|object|typealias)\s+([A-Z][A-Za-z0-9_]*)",
        re.M,
    )
    _TOP_LEVEL_MEMBER_RE = re.compile(
        r"^(?:@\w+(?:\([^)]*\))?\s+)*"
        r"(?:(?:public|internal|private|inline|suspend|const|override|expect|actual)\s+)*"
        r"(?:fun|val|var)\s+(?:<[^>]+>\s+)?(?:[A-Za-z0-9_<>.,? ]+\.)?([A-Za-z_][A-Za-z0-9_]*)",
        re.M,
    )

    @classmethod
    def _index_kotlin_roots(
        cls,
        kotlin_roots: Iterable[Path],
    ) -> tuple[dict[tuple[str, str], set[str]], dict[tuple[str, str], set[str]], dict[str, set[str]]]:
        type_symbols: dict[tuple[str, str], set[str]] = {}
        all_symbols: dict[tuple[str, str], set[str]] = {}
        pkg_files: dict[str, set[str]] = {}

        for kotlin_root in kotlin_roots:
            if not kotlin_root.is_dir():
                continue
            for kt_file in sorted(kotlin_root.rglob("*.kt")):
                text = kt_file.read_text(encoding="utf-8")
                pkg_match = cls._PACKAGE_RE.search(text)
                if not pkg_match:
                    continue
                pkg = pkg_match.group(1)
                rel_path = kt_file.relative_to(cls.REPO_ROOT).as_posix()
                pkg_files.setdefault(pkg, set()).add(rel_path)

                for match in cls._TOP_LEVEL_TYPE_RE.finditer(text):
                    name = match.group(1)
                    type_symbols.setdefault((pkg, name), set()).add(rel_path)
                    all_symbols.setdefault((pkg, name), set()).add(rel_path)
                for match in cls._TOP_LEVEL_MEMBER_RE.finditer(text):
                    name = match.group(1)
                    all_symbols.setdefault((pkg, name), set()).add(rel_path)

        return type_symbols, all_symbols, pkg_files

    @classmethod
    def _index_main_kotlin_symbols(
        cls,
    ) -> tuple[dict[tuple[str, str], set[str]], dict[tuple[str, str], set[str]], dict[str, set[str]]]:
        kotlin_roots = (
            cls.MAIN_KOTLIN_ROOT,
            cls.REPO_ROOT / "core/src/main/kotlin",
            cls.REPO_ROOT / "core/src/testFixtures/kotlin",
            cls.REPO_ROOT / "viewer-contracts/src/main/kotlin",
            cls.REPO_ROOT / "world/src/main/kotlin",
            cls.REPO_ROOT / "world/src/testFixtures/kotlin",
            cls.REPO_ROOT / "viewer-data/src/main/kotlin",
            cls.REPO_ROOT / "media-audio/src/main/kotlin",
            cls.REPO_ROOT / "viewer-host/src/main/kotlin",
            cls.REPO_ROOT / "viewer-theme/src/main/kotlin",
            cls.REPO_ROOT / "viewer-ui-state/src/main/kotlin",
            cls.REPO_ROOT / "viewer-ui-components/src/main/kotlin",
            cls.REPO_ROOT / "viewer-host-ui/src/main/kotlin",
            cls.REPO_ROOT / "feature-build-studio/src/main/kotlin",
            cls.REPO_ROOT / "feature-settings/src/main/kotlin",
            cls.REPO_ROOT / "wear-contract/src/main/kotlin",
        )
        return cls._index_kotlin_roots(kotlin_roots)

    @classmethod
    def _is_tracked_package(cls, pkg: str) -> bool:
        return any(pkg == prefix or pkg.startswith(f"{prefix}.") for prefix in cls._TRACKED_PACKAGE_PREFIXES)

    @classmethod
    def _resolve_symbol_files(
        cls,
        prefix: str,
        tail: str,
        all_symbols: dict[tuple[str, str], set[str]],
        pkg_files: dict[str, set[str]],
    ) -> set[str]:
        if tail == "*":
            return pkg_files.get(prefix, set())
        matched_files = all_symbols.get((prefix, tail), set())
        if not matched_files:
            cur = prefix
            while "." in cur and not matched_files:
                cur_pkg, outer = cur.rsplit(".", 1)
                matched_files = all_symbols.get((cur_pkg, outer), set())
                cur = cur_pkg
        return matched_files

    @classmethod
    def _collect_android_test_production_files(cls) -> tuple[dict[str, set[str]], list[str]]:
        type_symbols, all_symbols, pkg_files = cls._index_main_kotlin_symbols()
        test_roots = tuple(root for root in (cls.ANDROID_TEST_ROOT, cls.MACROBENCHMARK_ROOT) if root.is_dir())
        _, test_only_symbols, test_only_pkg_files = cls._index_kotlin_roots(test_roots)
        referenced_by: dict[str, set[str]] = {}
        unresolved_imports: list[str] = []

        test_files = sorted(kt_file for root in test_roots for kt_file in root.rglob("*.kt"))
        for test_file in test_files:
            test_rel = test_file.relative_to(cls.REPO_ROOT).as_posix()
            code = cls._KOTLIN_NON_CODE_RE.sub(" ", test_file.read_text(encoding="utf-8"))
            pkg_match = cls._PACKAGE_RE.search(code)
            test_pkg = pkg_match.group(1) if pkg_match else ""

            explicitly_imported_names: set[str] = set()
            for imp_match in cls._IMPORT_ALL_RE.finditer(code):
                prefix, tail, alias = imp_match.group(1), imp_match.group(2), imp_match.group(3)
                if tail != "*":
                    explicitly_imported_names.add(alias or tail)
                if not cls._is_tracked_package(prefix):
                    continue
                matched_files = cls._resolve_symbol_files(prefix, tail, all_symbols, pkg_files)
                if not matched_files:
                    if cls._resolve_symbol_files(prefix, tail, test_only_symbols, test_only_pkg_files):
                        continue
                    unresolved_imports.append(f"{test_rel}: import {prefix}.{tail}")
                for prod_rel in matched_files:
                    referenced_by.setdefault(prod_rel, set()).add(test_rel)

            if cls._is_tracked_package(test_pkg):
                same_pkg_types = sorted(
                    name
                    for (pkg, name) in type_symbols
                    if pkg == test_pkg and name not in explicitly_imported_names
                )
                for type_name in same_pkg_types:
                    if re.search(rf"\b{re.escape(type_name)}\b", code):
                        for prod_rel in type_symbols[(test_pkg, type_name)]:
                            referenced_by.setdefault(prod_rel, set()).add(test_rel)

        return referenced_by, unresolved_imports

    def _find_uncovered_android_test_files(self) -> list[str]:
        referenced_by, unresolved_imports = self._collect_android_test_production_files()
        self.assertEqual(
            unresolved_imports,
            [],
            f"Unresolved app.linkpoint.viewer.*/app.linkpoint.core.* imports in app/src/androidTest/ or macrobenchmark/src/: {unresolved_imports}",
        )
        self.assertTrue(
            referenced_by,
            "Expected app/src/androidTest/ and macrobenchmark/src/ to reference at least one production/testFixture Kotlin file",
        )
        uncovered: list[str] = []
        for prod_rel in sorted(referenced_by):
            flags = detector.classify_changed_files([prod_rel])
            if not flags["app_instrumentation"]:
                tests = ", ".join(sorted(referenced_by[prod_rel]))
                uncovered.append(f"{prod_rel} (referenced by {tests})")
        return uncovered

    def test_all_android_test_referenced_production_files_trigger_app_instrumentation(self) -> None:
        uncovered = self._find_uncovered_android_test_files()
        self.assertEqual(
            uncovered,
            [],
            "Production and testFixture files referenced by app/src/androidTest/ or macrobenchmark/src/ must trigger app_instrumentation=True "
            f"(update APP_INSTRUMENTATION_RE in tools/ci/detect_ci_changes.py): {uncovered}",
        )

    def test_parity_check_fails_when_allowlist_rule_omits_referenced_production_file(self) -> None:
        cases = (
            (
                "|world/src/main/",
                "world/src/main/kotlin/app/linkpoint/viewer/world/NativeJ2kDecoder.kt",
            ),
            (
                "|core/src/testFixtures/",
                "core/src/testFixtures/kotlin/app/linkpoint/core/benchmark/CanonicalWorkloads.kt",
            ),
            (
                "tools|",
                "core/src/main/kotlin/app/linkpoint/core/tools/MapTiles.kt",
            ),
        )
        for rule_fragment, expected_uncovered in cases:
            with self.subTest(omitted_rule=rule_fragment):
                narrowed_pattern = detector.APP_INSTRUMENTATION_RE.pattern.replace(
                    rule_fragment,
                    "",
                )
                self.assertNotEqual(
                    narrowed_pattern,
                    detector.APP_INSTRUMENTATION_RE.pattern,
                    f"Expected APP_INSTRUMENTATION_RE to include {rule_fragment}",
                )
                with mock.patch.object(detector, "APP_INSTRUMENTATION_RE", re.compile(narrowed_pattern)):
                    uncovered = self._find_uncovered_android_test_files()
                self.assertTrue(
                    any(expected_uncovered in item for item in uncovered),
                    f"Expected {expected_uncovered} to be reported as uncovered, got: {uncovered}",
                )


class BuildConfigCiRoutingParityTest(unittest.TestCase):
    REPO_ROOT = Path(__file__).resolve().parents[2]
    _STABILITY_CALL_START_RE = re.compile(
        r"stabilityConfigurationFiles?\s*\.\s*(?:add|addAll|set)\s*\(",
        re.M,
    )
    _STABILITY_FILE_ARG_RE = re.compile(
        r"((?:(?:isolated\s*\.\s*)?rootProject\s*\.\s*|rootProjectDir\s*\.\s*))?(?:(?:layout\s*\.\s*)?projectDirectory\s*\.\s*)?file\s*\(\s*\"([^\"]+)\"\s*\)",
    )
    _RUNTIME_PROJECT_DEP_RE = re.compile(
        r'\b(?:api|implementation|runtimeOnly)\s*\(\s*project\(\s*":([a-z0-9-]+)"\s*\)\s*\)',
    )
    _GRADLE_TOKEN_RE = re.compile(
        r'"""[\s\S]*?"""|"(?:\\.|[^"\\])*"|/\*[\s\S]*?\*/|//[^\n]*',
    )

    @classmethod
    def _collect_transitive_runtime_modules(cls, root_module: str) -> set[str]:
        discovered: set[str] = set()
        queue: list[str] = [root_module]
        visited: set[str] = set()
        while queue:
            module = queue.pop(0)
            if module in visited:
                continue
            visited.add(module)
            gradle_file = cls.REPO_ROOT / module / "build.gradle.kts"
            if not gradle_file.is_file():
                continue
            text = cls._GRADLE_TOKEN_RE.sub(
                lambda match: "" if match.group(0).startswith(("//", "/*")) else match.group(0),
                gradle_file.read_text(encoding="utf-8"),
            )
            for match in cls._RUNTIME_PROJECT_DEP_RE.finditer(text):
                dep_module = match.group(1)
                if dep_module not in discovered:
                    discovered.add(dep_module)
                    queue.append(dep_module)
        return discovered

    @classmethod
    def _extract_balanced_call_body(cls, text: str, open_paren_index: int) -> str:
        depth = 0
        in_string = False
        escaped = False
        for idx in range(open_paren_index, len(text)):
            ch = text[idx]
            if in_string:
                if escaped:
                    escaped = False
                elif ch == "\\":
                    escaped = True
                elif ch == '"':
                    in_string = False
                continue
            if ch == '"':
                in_string = True
            elif ch == "(":
                depth += 1
            elif ch == ")":
                depth -= 1
                if depth == 0:
                    return text[open_paren_index + 1 : idx]
        return text[open_paren_index + 1 :]

    @classmethod
    def _parse_stability_config_files(cls, gradle_rel_path: str) -> list[str]:
        gradle_path = cls.REPO_ROOT / gradle_rel_path
        text = gradle_path.read_text(encoding="utf-8")
        module_dir = Path(gradle_rel_path).parent
        discovered: list[str] = []
        for call_match in cls._STABILITY_CALL_START_RE.finditer(text):
            call_body = cls._extract_balanced_call_body(text, call_match.end() - 1)
            for file_match in cls._STABILITY_FILE_ARG_RE.finditer(call_body):
                is_root_project = bool(file_match.group(1))
                raw_path = file_match.group(2)
                resolved = Path(raw_path) if is_root_project else (module_dir / raw_path)
                rel_path = resolved.as_posix()
                if rel_path not in discovered:
                    discovered.append(rel_path)
        return discovered

    def test_compose_stability_config_files_trigger_module_ci_flags(self) -> None:
        module_expectations = (
            ("app/build.gradle.kts", ("app", "app_build", "app_instrumentation")),
            ("wear/build.gradle.kts", ("wear",)),
        )
        for gradle_rel_path, required_flags in module_expectations:
            with self.subTest(gradle_file=gradle_rel_path):
                stability_files = self._parse_stability_config_files(gradle_rel_path)
                self.assertTrue(
                    stability_files,
                    f"Expected at least one stabilityConfigurationFiles entry in {gradle_rel_path}",
                )
                for rel_path in stability_files:
                    with self.subTest(gradle_file=gradle_rel_path, stability_file=rel_path):
                        self.assertTrue(
                            (self.REPO_ROOT / rel_path).is_file(),
                            f"Stability config file referenced by {gradle_rel_path} does not exist: {rel_path}",
                        )
                        flags = detector.classify_changed_files([rel_path])
                        for flag_name in required_flags:
                            self.assertTrue(
                                flags[flag_name],
                                f"Expected {rel_path} (from {gradle_rel_path}) to set {flag_name}=True; got {flags}",
                            )

    def test_required_import_build_files_trigger_import_build_flag(self) -> None:
        self.assertTrue(REQUIRED_IMPORT_BUILD_FILES, "Expected REQUIRED_IMPORT_BUILD_FILES to be non-empty")
        for rel_path in REQUIRED_IMPORT_BUILD_FILES:
            with self.subTest(required_import_build_file=rel_path):
                flags = detector.classify_changed_files([rel_path])
                self.assertTrue(
                    flags["import_build"],
                    f"Expected REQUIRED_IMPORT_BUILD_FILES entry {rel_path} to set import_build=True; got {flags}",
                )

    def test_needs_ci_helper_tests_and_cli_check_ci_helpers(self) -> None:
        matching_paths = (
            "tools/ci/run_helper_tests.py",
            "tools/opensim/live.py",
            ".github/workflows/ci.yml",
            ".githooks/pre-commit",
            "gradle/verification-metadata.xml",
        )
        non_matching_paths = (
            "app/src/main/kotlin/Example.kt",
            "core/src/main/kotlin/Core.kt",
            "world/src/main/kotlin/World.kt",
            "wear/src/main/kotlin/Wear.kt",
            "README.md",
            "docs/AUTO-PUBLISH.md",
            "tools/ci/README.md",
        )
        for path in matching_paths:
            with self.subTest(matching=path):
                self.assertTrue(detector.needs_ci_helper_tests([path]))
                proc = subprocess.run(
                    [sys.executable, str(self.REPO_ROOT / "tools/ci/detect_ci_changes.py"), "--check-ci-helpers"],
                    input=f"{path}\n",
                    capture_output=True,
                    text=True,
                    check=False,
                )
                self.assertEqual(proc.returncode, 0, msg=proc.stderr)
                self.assertEqual(proc.stdout.strip(), "true")

        for path in non_matching_paths:
            with self.subTest(non_matching=path):
                self.assertFalse(detector.needs_ci_helper_tests([path]))
                proc = subprocess.run(
                    [sys.executable, str(self.REPO_ROOT / "tools/ci/detect_ci_changes.py"), "--check-ci-helpers"],
                    input=f"{path}\n",
                    capture_output=True,
                    text=True,
                    check=False,
                )
                self.assertEqual(proc.returncode, 0, msg=proc.stderr)
                self.assertEqual(proc.stdout.strip(), "false")

        self.assertFalse(detector.needs_ci_helper_tests([]))
        proc_empty = subprocess.run(
            [sys.executable, str(self.REPO_ROOT / "tools/ci/detect_ci_changes.py"), "--check-ci-helpers"],
            input="",
            capture_output=True,
            text=True,
            check=False,
        )
        self.assertEqual(proc_empty.returncode, 0, msg=proc_empty.stderr)
        self.assertEqual(proc_empty.stdout.strip(), "false")

    def test_needs_precommit_roborazzi_and_cli_check_precommit_roborazzi(self) -> None:
        prefixes = detector.get_app_library_module_prefixes()
        for expected_prefix in (
            "viewer-contracts/",
            "world/",
            "viewer-data/",
            "media-audio/",
            "viewer-host/",
        ):
            self.assertIn(expected_prefix, prefixes)
        self.assertNotIn("wear-contract/", prefixes)

        matching_paths = (
            "app/src/main/kotlin/app/linkpoint/viewer/ui/ExampleScreen.kt",
            "app/src/main/kotlin/app/linkpoint/viewer/theme/Colors.kt",
            "app/src/main/kotlin/app/linkpoint/viewer/layout/HudLayout.kt",
            "app/src/main/design-tokens/canonical-tokens.json",
            "app/src/main/res/values/colors.xml",
            "app/src/test/kotlin/app/linkpoint/viewer/ui/ExampleSnapshotTest.kt",
            "app/src/test/snapshots/example_snapshot.png",
            "app/build.gradle.kts",
            "gradle/libs.versions.toml",
            "viewer-contracts/src/main/kotlin/app/linkpoint/contracts/ExampleContract.kt",
            "world/src/main/kotlin/app/linkpoint/world/ExampleWorld.kt",
            "viewer-data/src/main/kotlin/app/linkpoint/data/ExampleData.kt",
            "media-audio/src/main/kotlin/app/linkpoint/mediaaudio/ExampleAudio.kt",
            "viewer-host/src/main/kotlin/app/linkpoint/viewer/host/ExampleHost.kt",
            "wear-contract/src/main/kotlin/app/linkpoint/core/wear/WearDataLayerContract.kt",
            "wear-contract/build.gradle.kts",
        )
        non_matching_paths = (
            "core/src/main/kotlin/Example.kt",
            "mockgrid/src/main/kotlin/Example.kt",
            "app/src/main/kotlin/app/linkpoint/viewer/world/WorldRenderer.kt",
            "wear/src/main/kotlin/Wear.kt",
            "wear-contract/src/test/kotlin/app/linkpoint/core/wear/WearDataLayerContractTest.kt",
            "README.md",
            "docs/AUTO-PUBLISH.md",
            "media-audio/README.md",
            "viewer-host/README.md",
            "wear-contract/README.md",
        )
        for path in matching_paths:
            with self.subTest(matching=path):
                self.assertTrue(detector.needs_precommit_roborazzi([path]))
                proc = subprocess.run(
                    [
                        sys.executable,
                        str(self.REPO_ROOT / "tools/ci/detect_ci_changes.py"),
                        "--check-precommit-roborazzi",
                    ],
                    input=f"{path}\n",
                    capture_output=True,
                    text=True,
                    check=False,
                )
                self.assertEqual(proc.returncode, 0, msg=proc.stderr)
                self.assertEqual(proc.stdout.strip(), "true")

        for path in non_matching_paths:
            with self.subTest(non_matching=path):
                self.assertFalse(detector.needs_precommit_roborazzi([path]))
                proc = subprocess.run(
                    [
                        sys.executable,
                        str(self.REPO_ROOT / "tools/ci/detect_ci_changes.py"),
                        "--check-precommit-roborazzi",
                    ],
                    input=f"{path}\n",
                    capture_output=True,
                    text=True,
                    check=False,
                )
                self.assertEqual(proc.returncode, 0, msg=proc.stderr)
                self.assertEqual(proc.stdout.strip(), "false")

        self.assertFalse(detector.needs_precommit_roborazzi([]))
        proc_empty = subprocess.run(
            [
                sys.executable,
                str(self.REPO_ROOT / "tools/ci/detect_ci_changes.py"),
                "--check-precommit-roborazzi",
            ],
            input="",
            capture_output=True,
            text=True,
            check=False,
        )
        self.assertEqual(proc_empty.returncode, 0, msg=proc_empty.stderr)
        self.assertEqual(proc_empty.stdout.strip(), "false")

        proc_flag = subprocess.run(
            [
                sys.executable,
                str(self.REPO_ROOT / "tools/ci/detect_ci_changes.py"),
                "--check-precommit-roborazzi",
                "--path",
                "viewer-host/src/main/kotlin/ExampleHost.kt",
            ],
            capture_output=True,
            text=True,
            check=False,
        )
        self.assertEqual(proc_flag.returncode, 0, msg=proc_flag.stderr)
        self.assertEqual(proc_flag.stdout.strip(), "true")

    def test_transitive_app_runtime_library_modules_trigger_app_instrumentation(self) -> None:
        runtime_modules = self._collect_transitive_runtime_modules("app")
        self.assertIn("core", runtime_modules)
        self.assertIn("wear-contract", runtime_modules)

        for module in sorted(runtime_modules):
            build_script_path = f"{module}/build.gradle.kts"
            with self.subTest(module=module, path=build_script_path):
                flags = detector.classify_changed_files([build_script_path])
                self.assertTrue(
                    flags["app_instrumentation"],
                    f"Expected {build_script_path} to set app_instrumentation=True; got {flags}",
                )

            if module == "core":
                main_sample_path = "core/src/main/kotlin/app/linkpoint/core/Example.kt"
            else:
                main_sample_path = f"{module}/src/main/kotlin/Example.kt"
            with self.subTest(module=module, path=main_sample_path):
                flags = detector.classify_changed_files([main_sample_path])
                self.assertTrue(
                    flags["app_instrumentation"],
                    f"Expected {main_sample_path} to set app_instrumentation=True; got {flags}",
                )

    def test_viewer_theme_palettes_path_triggers_benchmarks(self) -> None:
        flags = detector.classify_changed_files(
            ["viewer-theme/src/main/kotlin/app/linkpoint/viewer/theme/Palettes.kt"]
        )
        self.assertTrue(flags["benchmarks"], f"Expected benchmarks=True for viewer-theme Palettes.kt; got {flags}")
        self.assertTrue(flags["app"], f"Expected app=True for viewer-theme Palettes.kt; got {flags}")


if __name__ == "__main__":
    unittest.main()
