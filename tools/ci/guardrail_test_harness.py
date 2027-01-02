#!/usr/bin/env python3
"""Shared isolated repository fixture harness for check_repo_guardrails tests."""

from __future__ import annotations

from collections.abc import Iterable
import json
import os
import shutil
import stat
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import report_benchmarks  # noqa: E402

REPO_ROOT = Path(__file__).resolve().parents[2]

FIXTURE_DIRS = (
    ".githooks",
    ".github",
    "core/src/liveTest",
    "gradle/wrapper",
    "tools/ci",
    "tools/opensim",
)

SNAPSHOT_DIRS = (
    *FIXTURE_DIRS,
    "app/src/main/kotlin",
    "app/src/main/res",
    "app/src/test/kotlin",
    "app/src/test/snapshots",
    "wear/src/main/res",
    "world/src/main/kotlin",
)

FIXTURE_FILES = (
    ".coderabbit.yaml",
    ".gitattributes",
    ".revyl/config.yaml",
    "AGENTS.md",
    "README.md",
    "app/build.gradle.kts",
    "app/src/benchmark/res/xml/network_security_config.xml",
    "app/src/debug/res/xml/network_security_config.xml",
    "app/src/main/AndroidManifest.xml",
    "app/src/main/baseline-prof.txt",
    # Native texcomp header and benchmark source: check_benchmark_coverage_guardrail.py
    # (run by the guardrails) verifies every compressed Format enumerator is benchmarked,
    # so isolated fixtures must include both files.
    "app/src/main/cpp/linkpoint_texcomp.h",
    "app/src/test/cpp/linkpoint_texcomp_benchmark.cpp",
    # Mirrored design contracts: check_contract_provenance.py (run by the
    # guardrails) requires all mirrored contracts and release-manifest.json in the
    # fixture, or every fixture test fails on missing-contract errors masking the
    # guardrail under test.
    "app/src/main/design-tokens/canonical-tokens.json",
    "app/src/main/design-tokens/icon-registry.v1.json",
    "app/src/main/design-tokens/release-manifest.json",
    "app/src/main/design-tokens/skin-contracts.v1.json",
    "app/src/main/design-tokens/skin-contracts.v2.json",
    "app/src/test/resources/navigation/declutter-contracts.v1.json",
    "app/src/test/resources/navigation/navigation-taxonomy.v1.json",
    "app/src/test/resources/screen-catalog.json",
    "app/src/test/resources/android-overlay-allowlist.json",
    "wear/src/test/resources/contracts/wear-companion-tokens.v1.json",
    "wear/src/test/resources/contracts/wearable-component-states.v1.json",
    "wear/src/test/resources/contracts/wearable-ergonomics.v1.json",
    "build-logic/src/main/kotlin/app/linkpoint/buildlogic/AndroidComposeLibraryConventionPlugin.kt",
    "build-logic/src/main/kotlin/app/linkpoint/buildlogic/AndroidLibraryConventionPlugin.kt",
    "build-logic/src/main/kotlin/app/linkpoint/buildlogic/AndroidLibraryRobolectricConventionPlugin.kt",
    "build-logic/src/main/kotlin/app/linkpoint/buildlogic/TestConfigHelpers.kt",
    "app/src/test/resources/localization/glossary_rules.json",
    "app/src/test/resources/robolectric.properties",
    "config/compose-stability/core.conf",
    "config/compose-stability/world.conf",
    "config/compose-stability/viewer-contracts.conf",
    "config/compose-stability/viewer-data.conf",
    "config/compose-stability/media-audio.conf",
    "config/compose-stability/viewer-host.conf",
    "config/compose-stability/viewer-theme.conf",
    "config/compose-stability/viewer-ui-state.conf",
    "core/build.gradle.kts",
    "core/src/main/kotlin/app/linkpoint/core/diagnostics/PerfettoTraceCatalog.kt",
    "core/src/testFixtures/kotlin/app/linkpoint/core/LiveLatencyMetrics.kt",
    "docs/AUTO-PUBLISH.md",
    "docs/android-kotlin-README.md",
    "gradle.properties",
    "gradle/libs.versions.toml",
    "gradle/verification-metadata.xml",
    "gradlew",
    "macrobenchmark/build.gradle.kts",
    "macrobenchmark/src/main/AndroidManifest.xml",
    "macrobenchmark/src/main/res/xml/network_security_config.xml",
    "media-audio/build.gradle.kts",
    "media-audio/src/main/AndroidManifest.xml",
    "media-audio/src/test/kotlin/app/linkpoint/viewer/mediaaudio/TestMediaAudioApp.kt",
    "media-audio/src/test/resources/robolectric.properties",
    "mockgrid/build.gradle.kts",
    "settings.gradle.kts",
    "tools/compile_materials.sh",
    "viewer-contracts/build.gradle.kts",
    "viewer-data/build.gradle.kts",
    "viewer-data/src/test/kotlin/app/linkpoint/viewer/data/TestViewerDataApp.kt",
    "viewer-data/src/test/resources/robolectric.properties",
    "viewer-host/build.gradle.kts",
    "viewer-host/src/test/kotlin/app/linkpoint/viewer/TestViewerHostApp.kt",
    "viewer-host/src/test/resources/robolectric.properties",
    "viewer-theme/build.gradle.kts",
    "viewer-ui-state/build.gradle.kts",
    "wear/build.gradle.kts",
    "wear/src/main/AndroidManifest.xml",
    "wear/src/main/kotlin/app/linkpoint/wear/ui/GeneratedWearDesignTokens.kt",
    "wear/src/main/kotlin/app/linkpoint/wear/ui/WearStatusPalette.kt",
    "wear/src/test/kotlin/app/linkpoint/wear/TestWearApp.kt",
    "wear/src/test/resources/robolectric.properties",
    "world/build.gradle.kts",
    "world/src/test/kotlin/app/linkpoint/viewer/world/TestWorldApp.kt",
    "world/src/test/resources/robolectric.properties",
)

STUB_STRINGS_XML = (
    '<?xml version="1.0" encoding="utf-8"?>\n'
    "<resources>\n"
    '    <string name="app_name">Linkpoint</string>\n'
    '    <string name="stub_greeting">Hello</string>\n'
    "</resources>\n"
)

STUB_ALLOWLIST_HEADER = (
    "# Allowlist of legacy Android unit tests that read production .kt source files\n"
    "# Format: <repo-relative-path> <max_scraping_checks>\n"
)


def _stub_polling_guardrail_test(module_name: str, package_name: str) -> str:
    return (
        f"package {package_name}\n"
        "\n"
        "import app.linkpoint.core.WallClockPollingScanner\n"
        "\n"
        "class NoWallClockPollingGuardrailTest {\n"
        "    fun verifyGuardrails() {\n"
        f'        WallClockPollingScanner.verifyNoWallClockPolling("{module_name}")\n'
        f'        WallClockPollingScanner.verifyRealDispatcherBaseline("{module_name}")\n'
        "    }\n"
        "}\n"
    )


STUB_POLLING_GUARDRAIL_TEST = _stub_polling_guardrail_test("app", "app.linkpoint.viewer")


def _set_tree_writable(root: Path, *, writable: bool) -> None:
    if writable:
        for dirpath, dirnames, filenames in os.walk(root, topdown=True):
            os.chmod(dirpath, os.stat(dirpath).st_mode | stat.S_IWUSR)
            for name in filenames:
                path = os.path.join(dirpath, name)
                if not os.path.islink(path):
                    os.chmod(path, os.stat(path).st_mode | stat.S_IWUSR)
    else:
        for dirpath, dirnames, filenames in os.walk(root, topdown=False):
            for name in filenames:
                path = os.path.join(dirpath, name)
                if not os.path.islink(path):
                    os.chmod(path, os.stat(path).st_mode & ~0o222)
            os.chmod(dirpath, os.stat(dirpath).st_mode & ~0o222)


class CheckRepoGuardrailsTestBase(unittest.TestCase):
    """Shared read-only snapshot fixture and runner base class for guardrail tests."""

    _snapshot_tmpdir: tempfile.TemporaryDirectory[str]
    _snapshot_root: Path

    @classmethod
    def setUpClass(cls) -> None:
        super().setUpClass()
        cls._snapshot_tmpdir = tempfile.TemporaryDirectory()
        try:
            root = Path(cls._snapshot_tmpdir.name)
            for rel_dir in FIXTURE_DIRS:
                shutil.copytree(
                    REPO_ROOT / rel_dir,
                    root / rel_dir,
                    ignore=shutil.ignore_patterns("__pycache__", "*.pyc"),
                )
            for rel_file in FIXTURE_FILES:
                dest = root / rel_file
                dest.parent.mkdir(parents=True, exist_ok=True)
                shutil.copy2(REPO_ROOT / rel_file, dest)

            # Stub large XML resource and Kotlin test trees to keep isolated tests fast.
            stub_strings = root / "app/src/main/res/values/strings.xml"
            stub_strings.parent.mkdir(parents=True, exist_ok=True)
            stub_strings.write_text(STUB_STRINGS_XML, encoding="utf-8")

            wear_stub_strings = root / "wear/src/main/res/values/strings.xml"
            wear_stub_strings.parent.mkdir(parents=True, exist_ok=True)
            wear_stub_strings.write_text(STUB_STRINGS_XML, encoding="utf-8")

            (root / "app/src/test/kotlin/app/linkpoint/viewer/ui").mkdir(
                parents=True, exist_ok=True
            )
            polling_guardrail_stub = (
                root / "app/src/test/kotlin/app/linkpoint/viewer/NoWallClockPollingGuardrailTest.kt"
            )
            polling_guardrail_stub.write_text(STUB_POLLING_GUARDRAIL_TEST, encoding="utf-8")
            shutil.copy2(
                REPO_ROOT / "app/src/test/kotlin/app/linkpoint/viewer/TestLinkpointApp.kt",
                root / "app/src/test/kotlin/app/linkpoint/viewer/TestLinkpointApp.kt",
            )
            # Stub overlay registry/spec + snapshots so check_overlay_snapshot_drift.py
            # passes on the fixture instead of masking every other guardrail result.
            overlay_ui_dir = root / "app/src/test/kotlin/app/linkpoint/viewer/ui"
            (overlay_ui_dir / "OverlayRegistry.kt").write_text(
                "package app.linkpoint.viewer.ui\n"
                "\n"
                "// Stub overlay registry for guardrail fixture tests.\n"
                "object OverlayRegistryStub {\n"
                "    val entry = CatalogOverlayEntry(\n"
                '        surfaceId = "stub_overlay",\n'
                "        archetype = OverlayArchetype.STUB,\n"
                '        sourceFile = "Stub.kt",\n'
                "    )\n"
                "}\n",
                encoding="utf-8",
            )
            (overlay_ui_dir / "OverlayRegistryConcreteEntries.kt").write_text(
                "package app.linkpoint.viewer.ui\n"
                "\n"
                "// Stub concrete overlay entries for guardrail fixture tests.\n"
                "object OverlayRegistryConcreteEntriesStub {\n"
                "    val entry = ConcreteOverlayEntry(\n"
                '        surfaceId = "stub_overlay",\n'
                "        archetype = OverlayArchetype.STUB,\n"
                "    )\n"
                "}\n",
                encoding="utf-8",
            )
            (overlay_ui_dir / "OverlayRegistryEmbeddedEntries.kt").write_text(
                "package app.linkpoint.viewer.ui\n"
                "\n"
                "// Stub embedded overlay entries for guardrail fixture tests.\n"
                "object OverlayRegistryEmbeddedEntriesStub\n",
                encoding="utf-8",
            )
            (overlay_ui_dir / "CatalogOverlayVisualSnapshotTest.kt").write_text(
                "package app.linkpoint.viewer.ui\n"
                "\n"
                "// Stub overlay snapshot spec for guardrail fixture tests.\n"
                "object CatalogOverlayVisualSnapshotSpecStub {\n"
                '    const val BUCKET_STUB = "stub"\n'
                "    val REQUIRED_FORM_FACTOR_BUCKETS: List<String> = listOf(BUCKET_STUB)\n"
                "    val STRESS_BUCKETS: List<String> = listOf(BUCKET_STUB)\n"
                "    val CORE_CONCRETE_OVERLAY_BUCKETS: List<String> = listOf(BUCKET_STUB)\n"
                "}\n",
                encoding="utf-8",
            )
            snapshots_dir = root / "app/src/test/snapshots"
            snapshots_dir.mkdir(parents=True, exist_ok=True)
            (snapshots_dir / "overlay_catalog_stub_overlay_stub.png").write_bytes(
                b"\x89PNG\r\n\x1a\n"
            )
            (root / "app/src/main/kotlin/app/linkpoint/viewer/ui").mkdir(
                parents=True, exist_ok=True
            )
            host_dir = root / "app/src/main/kotlin/app/linkpoint/viewer/host"
            host_dir.mkdir(parents=True, exist_ok=True)
            (host_dir / "AppViewerUiNamedResources.kt").write_text(
                "package app.linkpoint.viewer.host\n"
                "\n"
                "// Stub named viewer resource table for guardrail fixture tests.\n"
                "internal object AppViewerUiNamedResources {\n"
                "    fun resolveStringRes(name: String): Int? = null\n"
                "    fun resolvePluralRes(name: String): Int? = null\n"
                "}\n",
                encoding="utf-8",
            )
            (root / "world/src/main/kotlin").mkdir(
                parents=True, exist_ok=True
            )

            allowlist_path = root / "tools/ci/source_scraping_test_allowlist.txt"
            allowlist_path.write_text(STUB_ALLOWLIST_HEADER, encoding="utf-8")

            stranded_allowlist_path = root / "tools/ci/stranded_app_test_allowlist.txt"
            stranded_allowlist_path.write_text(
                "# Stub stranded app test allowlist for fixture tests.\n"
                "app/src/test/kotlin/app/linkpoint/viewer/NoWallClockPollingGuardrailTest.kt\n"
                "app/src/test/kotlin/app/linkpoint/viewer/ui/CatalogOverlayVisualSnapshotTest.kt\n",
                encoding="utf-8",
            )

            composable_size_allowlist_path = (
                root / "tools/ci/composable_function_size_allowlist.txt"
            )
            composable_size_allowlist_path.write_text(
                "# Stub composable function size allowlist for fixture tests.\n",
                encoding="utf-8",
            )

            kotlin_function_size_allowlist_path = (
                root / "tools/ci/kotlin_function_size_allowlist.txt"
            )
            kotlin_function_size_allowlist_path.write_text(
                "# Stub kotlin function size allowlist for fixture tests.\n",
                encoding="utf-8",
            )

            timeout_rule_allowlist_path = root / "tools/ci/test_timeout_rule_allowlist.txt"
            timeout_rule_allowlist_path.write_text(
                "# Stub test timeout rule allowlist for fixture tests.\n",
                encoding="utf-8",
            )

            robolectric_native_graphics_allowlist_path = (
                root / "tools/ci/robolectric_native_graphics_allowlist.txt"
            )
            robolectric_native_graphics_allowlist_path.write_text(
                "# Stub Robolectric native graphics allowlist for fixture tests.\n",
                encoding="utf-8",
            )

            test_kotlin_file_size_allowlist_path = (
                root / "tools/ci/test_kotlin_file_size_allowlist.txt"
            )
            test_kotlin_file_size_allowlist_path.write_text(
                "# Stub Kotlin test file size allowlist for fixture tests.\n",
                encoding="utf-8",
            )

            real_dispatcher_baseline_path = root / "tools/ci/real_dispatcher_test_baseline.txt"
            real_dispatcher_baseline_path.write_text(
                "# Stub real-dispatcher test baseline for fixture tests.\n",
                encoding="utf-8",
            )

            compose_stability_dir = root / "config/compose-stability"
            compose_stability_dir.mkdir(parents=True, exist_ok=True)
            for conf_name in (
                "core.conf",
                "world.conf",
                "viewer-contracts.conf",
                "viewer-data.conf",
                "media-audio.conf",
                "viewer-host.conf",
                "viewer-theme.conf",
                "viewer-ui-state.conf",
            ):
                (compose_stability_dir / conf_name).write_text(
                    f"// Stub {conf_name} for fixture tests.\n",
                    encoding="utf-8",
                )

            shard_timings_path = root / "tools/ci/app_test_shard_timings.json"
            shard_timings_path.write_text(
                json.dumps(
                    {
                        "schemaVersion": 1,
                        "source": "app/build/test-results/testDebugUnitTest",
                        "classCount": 1,
                        "totalSeconds": 0.1,
                        "classTimingsSeconds": {
                            "app/linkpoint/viewer/NoWallClockPollingGuardrailTest": 0.1,
                        },
                    },
                    indent=2,
                )
                + "\n",
                encoding="utf-8",
            )

            # Stamp the fixture's benchmark_baseline.json with valid main-branch CI
            # provenance so unrelated guardrail tests isolate their own assertions
            # under unconditional --require-run-provenance.
            fixture_bench_baseline = root / "tools/ci/benchmark_baseline.json"
            bench_doc = json.loads(fixture_bench_baseline.read_text(encoding="utf-8"))
            bench_commit = bench_doc.setdefault("commit", {})
            bench_commit["ref"] = "main"
            bench_commit["workflow"] = "Benchmark Baseline Refresh"
            bench_commit["runId"] = "567890123"
            bench_commit["benchmarksSha256"] = report_benchmarks.compute_benchmarks_digest(
                bench_doc["benchmarks"]
            )
            fixture_bench_baseline.write_text(
                json.dumps(bench_doc, indent=2) + "\n",
                encoding="utf-8",
            )

            _set_tree_writable(root, writable=False)
            cls._snapshot_root = root
        except Exception:
            if Path(cls._snapshot_tmpdir.name).exists():
                _set_tree_writable(Path(cls._snapshot_tmpdir.name), writable=True)
            cls._snapshot_tmpdir.cleanup()
            raise

    @classmethod
    def tearDownClass(cls) -> None:
        try:
            if hasattr(cls, "_snapshot_root") and cls._snapshot_root.exists():
                _set_tree_writable(cls._snapshot_root, writable=True)
            if hasattr(cls, "_snapshot_tmpdir"):
                cls._snapshot_tmpdir.cleanup()
        finally:
            super().tearDownClass()

    def _create_repo_fixture(self, writable_dirs: Iterable[str] = ()) -> Path:
        writable = set(writable_dirs)
        unknown = writable - set(SNAPSHOT_DIRS)
        if unknown:
            raise ValueError(f"Unknown writable_dirs entries: {sorted(unknown)}")

        tmpdir = Path(self.enterContext(tempfile.TemporaryDirectory()))
        for rel_dir in SNAPSHOT_DIRS:
            src = self._snapshot_root / rel_dir
            dest = tmpdir / rel_dir
            if rel_dir in writable:
                shutil.copytree(src, dest)
                _set_tree_writable(dest, writable=True)
            elif rel_dir == "tools/ci" and (
                "app/src/main/res" in writable or "wear/src/main/res" in writable
            ):
                # sort_string_catalogs.py resolves REPO_ROOT via Path(__file__).resolve();
                # materialize it in the fixture when app or wear res directories are writable.
                dest.mkdir(parents=True, exist_ok=True)
                for entry in src.iterdir():
                    target = dest / entry.name
                    if entry.name == "sort_string_catalogs.py":
                        shutil.copy2(entry, target)
                        os.chmod(target, target.stat().st_mode | stat.S_IWUSR)
                    else:
                        target.symlink_to(entry, target_is_directory=entry.is_dir())
            else:
                dest.parent.mkdir(parents=True, exist_ok=True)
                dest.symlink_to(src, target_is_directory=True)
        for rel_file in FIXTURE_FILES:
            dest = tmpdir / rel_file
            dest.parent.mkdir(parents=True, exist_ok=True)
            shutil.copy2(self._snapshot_root / rel_file, dest)
            os.chmod(dest, dest.stat().st_mode | stat.S_IWUSR)
        for module_name, package_name in (
            ("media-audio", "app.linkpoint.viewer.mediaaudio"),
            ("viewer-contracts", "app.linkpoint.viewer.contracts"),
            ("viewer-data", "app.linkpoint.viewer.data"),
            ("viewer-host", "app.linkpoint.viewer"),
            ("viewer-theme", "app.linkpoint.viewer.theme"),
            ("viewer-ui-state", "app.linkpoint.viewer.uistate"),
            ("wear", "app.linkpoint.wear"),
            ("world", "app.linkpoint.viewer.world"),
        ):
            polling_stub = (
                tmpdir
                / module_name
                / "src/test/kotlin"
                / Path(*package_name.split("."))
                / "NoWallClockPollingGuardrailTest.kt"
            )
            polling_stub.parent.mkdir(parents=True, exist_ok=True)
            polling_stub.write_text(
                _stub_polling_guardrail_test(module_name, package_name),
                encoding="utf-8",
            )
        return tmpdir

    def _run_guardrails(
        self,
        root: Path,
        *args: str,
        env_overrides: dict[str, str] | None = None,
    ) -> subprocess.CompletedProcess[str]:
        env = os.environ.copy()
        if env_overrides:
            env.update(env_overrides)
        return subprocess.run(
            [str(root / "tools/ci/check_repo_guardrails.sh"), *args],
            cwd=root,
            env=env,
            capture_output=True,
            text=True,
            check=False,
        )

    def _register_synthetic_app_test_timing(self, fixture: Path, class_rel_path: str) -> None:
        timings_path = fixture / "tools/ci/app_test_shard_timings.json"
        payload = json.loads(timings_path.read_text(encoding="utf-8"))
        timings = payload.setdefault("classTimingsSeconds", {})
        timings[class_rel_path] = 0.1
        payload["classCount"] = len(timings)
        payload["totalSeconds"] = round(sum(timings.values()), 3)
        timings_path.write_text(json.dumps(payload, indent=2) + "\n", encoding="utf-8")

    def _register_synthetic_stranded_app_test(self, fixture: Path, rel_path: str) -> None:
        # Synthetic app tests created by these fixture cases reference no :app
        # declaration, so register them in the fixture's stranded allowlist;
        # the cases exercise source-scraping rules, not stranded-test rules.
        allowlist_path = fixture / "tools/ci/stranded_app_test_allowlist.txt"
        allowlist_path.write_text(
            allowlist_path.read_text(encoding="utf-8") + f"{rel_path}\n",
            encoding="utf-8",
        )
