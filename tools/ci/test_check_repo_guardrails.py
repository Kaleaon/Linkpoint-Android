#!/usr/bin/env python3
"""Unit tests for tools/ci/check_repo_guardrails.sh."""

from __future__ import annotations

from collections.abc import Iterable
import json
import os
import re
import shutil
import stat
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import parallel_unittest  # noqa: E402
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
    # Mirrored design contracts: check_contract_provenance.py (run by the
    # guardrails) requires all mirrored contracts in the fixture, or every fixture test
    # fails on missing-contract errors masking the guardrail under test.
    "app/src/main/design-tokens/canonical-tokens.json",
    "app/src/main/design-tokens/icon-registry.v1.json",
    "app/src/main/design-tokens/skin-contracts.v1.json",
    "app/src/main/design-tokens/skin-contracts.v2.json",
    "app/src/test/resources/navigation/declutter-contracts.v1.json",
    "app/src/test/resources/navigation/navigation-taxonomy.v1.json",
    "app/src/test/resources/screen-catalog.json",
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


class CheckRepoGuardrailsTest(unittest.TestCase):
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

            composable_size_allowlist_dir = (
                root / "tools/ci/allowlists/composable_function_size"
            )
            shutil.rmtree(composable_size_allowlist_dir, ignore_errors=True)
            composable_size_allowlist_dir.mkdir(parents=True, exist_ok=True)

            kotlin_function_size_allowlist_dir = (
                root / "tools/ci/allowlists/kotlin_function_size"
            )
            shutil.rmtree(kotlin_function_size_allowlist_dir, ignore_errors=True)
            kotlin_function_size_allowlist_dir.mkdir(parents=True, exist_ok=True)

            timeout_rule_allowlist_path = root / "tools/ci/test_timeout_rule_allowlist.txt"
            timeout_rule_allowlist_path.write_text(
                "# Stub test timeout rule allowlist for fixture tests.\n",
                encoding="utf-8",
            )

            real_dispatcher_baseline_path = (
                root / "tools/ci/real_dispatcher_test_baseline.txt"
            )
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

    def test_passes_with_current_reusable_verify_workflow(self) -> None:
        # Isolated fixture smoke test covering the copied .github/workflows/reusable-verify.yml
        # without scanning the live repository tree.
        fixture = self._create_repo_fixture()
        result = self._run_guardrails(fixture)
        self.assertEqual(
            result.returncode,
            0,
            msg=f"Expected exit code 0.\nstdout:\n{result.stdout}\nstderr:\n{result.stderr}",
        )

    def test_fails_when_string_catalog_is_out_of_order(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=("app/src/main/res",))
        catalog = fixture / "app/src/main/res/values/strings.xml"
        original = catalog.read_text(encoding="utf-8")
        unsorted = original.replace(
            "</resources>",
            '    <string name="aaa_out_of_order_probe">Out of order</string>\n</resources>',
            1,
        )
        self.assertNotEqual(original, unsorted)
        catalog.write_text(unsorted, encoding="utf-8")

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("not alphabetically sorted", result.stderr)
        self.assertIn("python3 tools/ci/sort_string_catalogs.py --fix", result.stderr)

    def test_fails_when_base_string_embeds_literal_plural_suffix(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=("app/src/main/res",))
        catalog = fixture / "app/src/main/res/values/strings.xml"
        original = catalog.read_text(encoding="utf-8")
        with_suffix = original.replace(
            "</resources>",
            '    <string name="z_probe_plural_suffix">Expected %1$d argument(s)</string>\n</resources>',
            1,
        )
        self.assertNotEqual(original, with_suffix)
        catalog.write_text(with_suffix, encoding="utf-8")

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("check_xml_localization_guardrails error", result.stderr)
        self.assertIn("[plural_suffix]", result.stderr)

    def test_fails_when_benchmark_baseline_is_malformed(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=("tools/ci",))
        baseline = fixture / "tools/ci/benchmark_baseline.json"
        data = json.loads(baseline.read_text(encoding="utf-8"))
        data["defaults"]["softThresholdPct"] = 200.0
        data["defaults"]["hardThresholdPct"] = 100.0
        baseline.write_text(json.dumps(data, indent=2) + "\n", encoding="utf-8")

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("Baseline validation failed", result.stderr)
        self.assertIn("softThresholdPct", result.stderr)

    def test_jvm_benchmark_strict_mode_rejects_missing_workflow_or_run_id_and_accepts_provenanced_baseline(
        self,
    ) -> None:
        for missing_field in ("workflow", "runId"):
            with self.subTest(missing_field=missing_field):
                fixture = self._create_repo_fixture(writable_dirs=("tools/ci",))
                baseline = fixture / "tools/ci/benchmark_baseline.json"
                data = json.loads(baseline.read_text(encoding="utf-8"))
                data["commit"]["ref"] = "main"
                data["commit"]["workflow"] = "Benchmark Baseline Refresh"
                data["commit"]["runId"] = "567890123"
                data["commit"]["benchmarksSha256"] = report_benchmarks.compute_benchmarks_digest(data["benchmarks"])
                del data["commit"][missing_field]
                baseline.write_text(json.dumps(data, indent=2) + "\n", encoding="utf-8")

                result = self._run_guardrails(
                    fixture,
                    env_overrides={"JVM_BENCHMARK_STRICT": "1"},
                )
                self.assertNotEqual(result.returncode, 0)
                self.assertIn("Baseline validation failed", result.stderr)
                self.assertIn(missing_field, result.stderr)

        # Feature-branch commit.ref is rejected under strict provenance even when workflow and runId are present.
        fixture_bad_ref = self._create_repo_fixture(writable_dirs=("tools/ci",))
        baseline_bad_ref = fixture_bad_ref / "tools/ci/benchmark_baseline.json"
        data_bad_ref = json.loads(baseline_bad_ref.read_text(encoding="utf-8"))
        data_bad_ref["commit"]["ref"] = "stitch/feature-branch"
        data_bad_ref["commit"]["workflow"] = "Benchmark Baseline Refresh"
        data_bad_ref["commit"]["runId"] = "567890123"
        data_bad_ref["commit"]["benchmarksSha256"] = report_benchmarks.compute_benchmarks_digest(
            data_bad_ref["benchmarks"]
        )
        baseline_bad_ref.write_text(json.dumps(data_bad_ref, indent=2) + "\n", encoding="utf-8")
        result_bad_ref = self._run_guardrails(
            fixture_bad_ref,
            env_overrides={"JVM_BENCHMARK_STRICT": "1"},
        )
        self.assertNotEqual(result_bad_ref.returncode, 0)
        self.assertIn("Baseline validation failed", result_bad_ref.stderr)
        self.assertIn("commit.ref", result_bad_ref.stderr)

        # With main-branch ref, commit.workflow, commit.runId, sha, and digest present,
        # strict mode passes.
        fixture_valid = self._create_repo_fixture(writable_dirs=("tools/ci",))
        baseline_valid = fixture_valid / "tools/ci/benchmark_baseline.json"
        data_valid = json.loads(baseline_valid.read_text(encoding="utf-8"))
        data_valid["commit"]["ref"] = "main"
        data_valid["commit"]["workflow"] = "Benchmark Baseline Refresh"
        data_valid["commit"]["runId"] = "567890123"
        data_valid["commit"]["benchmarksSha256"] = report_benchmarks.compute_benchmarks_digest(data_valid["benchmarks"])
        baseline_valid.write_text(json.dumps(data_valid, indent=2) + "\n", encoding="utf-8")

        result_valid = self._run_guardrails(
            fixture_valid,
            env_overrides={"JVM_BENCHMARK_STRICT": "1"},
        )
        self.assertEqual(
            result_valid.returncode,
            0,
            msg=f"Expected exit code 0.\nstdout:\n{result_valid.stdout}\nstderr:\n{result_valid.stderr}",
        )

    def test_jvm_benchmark_auto_ratchet_enforces_provenance_when_partial_metadata_present(
        self,
    ) -> None:
        for present_field, missing_field, present_value in (
            ("workflow", "runId", "Benchmark Baseline Refresh"),
            ("runId", "workflow", "567890123"),
        ):
            with self.subTest(present_field=present_field, missing_field=missing_field):
                fixture = self._create_repo_fixture(writable_dirs=("tools/ci",))
                baseline = fixture / "tools/ci/benchmark_baseline.json"
                data = json.loads(baseline.read_text(encoding="utf-8"))
                data["commit"]["ref"] = "main"
                data["commit"].pop("workflow", None)
                data["commit"].pop("runId", None)
                data["commit"][present_field] = present_value
                baseline.write_text(json.dumps(data, indent=2) + "\n", encoding="utf-8")

                result = self._run_guardrails(fixture)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn("Baseline validation failed", result.stderr)
                self.assertIn(missing_field, result.stderr)

    def test_app_test_shard_timings_strict_ratchet_enforces_provenance_and_rejects_synthetic(
        self,
    ) -> None:
        fixture = self._create_repo_fixture(writable_dirs=("tools/ci",))
        manifest_path = fixture / "tools/ci/app_test_shard_timings.json"
        data = json.loads(manifest_path.read_text(encoding="utf-8"))
        data.pop("provenance", None)
        manifest_path.write_text(json.dumps(data, indent=2) + "\n", encoding="utf-8")

        result_strict_fail = self._run_guardrails(
            fixture,
            env_overrides={"APP_TEST_SHARD_TIMINGS_STRICT": "1"},
        )
        self.assertNotEqual(result_strict_fail.returncode, 0)
        self.assertIn("check_test_shard_timings_manifest error", result_strict_fail.stderr)
        self.assertIn("provenance", result_strict_fail.stderr)

        # Replacing synthetic weights with measured non-grid timings + valid provenance passes strict mode.
        keys = sorted(data["classTimingsSeconds"].keys())
        measured = {
            key: round(0.113 + ((idx % 17) * 0.179) + ((idx % 5) * 0.017) + (idx * 0.001), 3)
            for idx, key in enumerate(keys)
        }
        valid_doc = {
            "schemaVersion": 1,
            "source": "App Test Shard Timings Refresh (4-Shard Full Replace)",
            "provenance": {
                "workflow": "App Test Shard Timings Refresh",
                "runId": "52900012345",
                "commitSha": "a" * 40,
                "shardCount": 4,
            },
            "classCount": len(measured),
            "totalSeconds": round(sum(measured.values()), 3),
            "classTimingsSeconds": measured,
        }
        manifest_path.write_text(json.dumps(valid_doc, indent=2) + "\n", encoding="utf-8")

        result_strict_pass = self._run_guardrails(
            fixture,
            env_overrides={"APP_TEST_SHARD_TIMINGS_STRICT": "1"},
        )
        self.assertEqual(
            result_strict_pass.returncode,
            0,
            msg=f"Expected exit code 0.\nstdout:\n{result_strict_pass.stdout}\nstderr:\n{result_strict_pass.stderr}",
        )

    def test_app_test_shard_timings_auto_ratchet_enforces_when_provenance_present(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=("app/src/test/kotlin", "tools/ci"))
        test_dir = fixture / "app/src/test/kotlin/app/linkpoint/viewer"
        test_dir.mkdir(parents=True, exist_ok=True)
        manifest_path = fixture / "tools/ci/app_test_shard_timings.json"
        data = json.loads(manifest_path.read_text(encoding="utf-8"))
        timings = dict(data["classTimingsSeconds"])
        for idx in range(12):
            name = f"SyntheticRatchet{idx:02d}Test"
            (test_dir / f"{name}.kt").write_text(
                f"package app.linkpoint.viewer\nclass {name}\n",
                encoding="utf-8",
            )
            timings[f"app/linkpoint/viewer/{name}"] = round(0.2 + 0.3 * idx, 3)
        ordered = {k: timings[k] for k in sorted(timings)}
        # Adding a provenance block on top of synthetic weights must auto-ratchet and fail closed
        # even when APP_TEST_SHARD_TIMINGS_STRICT is 0.
        doc = {
            "schemaVersion": 1,
            "source": "App Test Shard Timings Refresh (4-Shard Full Replace)",
            "provenance": {
                "workflow": "App Test Shard Timings Refresh",
                "runId": "52900012345",
                "commitSha": "a" * 40,
                "shardCount": 4,
            },
            "classCount": len(ordered),
            "totalSeconds": round(sum(ordered.values()), 3),
            "classTimingsSeconds": ordered,
        }
        manifest_path.write_text(json.dumps(doc, indent=2) + "\n", encoding="utf-8")

        result = self._run_guardrails(
            fixture,
            env_overrides={"APP_TEST_SHARD_TIMINGS_STRICT": "0"},
        )
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("check_test_shard_timings_manifest error", result.stderr)
        self.assertIn("synthetic linear step grids", result.stderr)

        # Partial provenance (missing runId) must also fail closed under auto-ratchet.
        doc["provenance"] = {"workflow": "App Test Shard Timings Refresh"}
        manifest_path.write_text(json.dumps(doc, indent=2) + "\n", encoding="utf-8")
        result_partial = self._run_guardrails(
            fixture,
            env_overrides={"APP_TEST_SHARD_TIMINGS_STRICT": "0"},
        )
        self.assertNotEqual(result_partial.returncode, 0)
        self.assertIn("check_test_shard_timings_manifest error", result_partial.stderr)
        self.assertIn("runId", result_partial.stderr)

    def test_helper_test_shard_timings_strict_and_drift_guardrail(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=("tools/ci",))
        manifest_path = fixture / "tools/ci/helper_test_shard_timings.json"
        data = json.loads(manifest_path.read_text(encoding="utf-8"))
        data.pop("provenance", None)
        manifest_path.write_text(json.dumps(data, indent=2) + "\n", encoding="utf-8")

        # Strict mode fails when provenance is absent.
        result_strict_fail = self._run_guardrails(
            fixture,
            env_overrides={"HELPER_TEST_SHARD_TIMINGS_STRICT": "1"},
        )
        self.assertNotEqual(result_strict_fail.returncode, 0)
        self.assertIn("check_helper_test_shard_timings_manifest error", result_strict_fail.stderr)
        self.assertIn("provenance", result_strict_fail.stderr)

        # Partial provenance auto-ratchets and fails even without strict env var.
        partial_data = dict(data)
        partial_data["provenance"] = {"workflow": "CI"}
        manifest_path.write_text(json.dumps(partial_data, indent=2) + "\n", encoding="utf-8")
        result_partial = self._run_guardrails(
            fixture,
            env_overrides={"HELPER_TEST_SHARD_TIMINGS_STRICT": "0"},
        )
        self.assertNotEqual(result_partial.returncode, 0)
        self.assertIn("check_helper_test_shard_timings_manifest error", result_partial.stderr)
        self.assertIn("runId", result_partial.stderr)

        # Valid provenance passes strict mode.
        valid_data = dict(data)
        valid_data["provenance"] = {
            "workflow": "CI",
            "runId": "52900012345",
            "commitSha": "a" * 40,
            "shardCount": 4,
        }
        manifest_path.write_text(json.dumps(valid_data, indent=2) + "\n", encoding="utf-8")
        result_strict_pass = self._run_guardrails(
            fixture,
            env_overrides={"HELPER_TEST_SHARD_TIMINGS_STRICT": "1"},
        )
        self.assertEqual(
            result_strict_pass.returncode,
            0,
            msg=f"Expected exit code 0.\nstdout:\n{result_strict_pass.stdout}\nstderr:\n{result_strict_pass.stderr}",
        )

        # Deleting a helper test module without updating the manifest fails guardrails.
        (fixture / "tools/ci/test_baseline_common.py").unlink()
        result_stale = self._run_guardrails(fixture)
        self.assertNotEqual(result_stale.returncode, 0)
        self.assertIn("check_helper_test_shard_timings_manifest error", result_stale.stderr)
        self.assertIn("stale module entry", result_stale.stderr)

    def test_jvm_benchmark_provenance_ratchet_and_pre_calibration_warning(
        self,
    ) -> None:
        """check_repo_guardrails.sh rejects partial provenance or feature-branch ref on calibrated baselines, warns on legacy pre-calibration baselines, and rejects all gaps when JVM_BENCHMARK_STRICT=1."""
        for label, mutate, strict_val, expected_token in (
            (
                "missing_workflow_with_runId",
                lambda d: d["commit"].pop("workflow", None),
                "0",
                "workflow",
            ),
            (
                "missing_runId_with_workflow",
                lambda d: d["commit"].pop("runId", None),
                "0",
                "runId",
            ),
            (
                "feature_branch_ref_with_ci_provenance",
                lambda d: d["commit"].__setitem__("ref", "stitch/feature-branch"),
                "0",
                "commit.ref",
            ),
            (
                "missing_both_under_strict_mode",
                lambda d: (d["commit"].pop("workflow", None), d["commit"].pop("runId", None)),
                "1",
                "workflow",
            ),
        ):
            with self.subTest(case=label):
                fixture = self._create_repo_fixture(writable_dirs=("tools/ci",))
                baseline = fixture / "tools/ci/benchmark_baseline.json"
                data = json.loads(baseline.read_text(encoding="utf-8"))
                mutate(data)
                baseline.write_text(json.dumps(data, indent=2) + "\n", encoding="utf-8")

                result = self._run_guardrails(
                    fixture,
                    env_overrides={"JVM_BENCHMARK_STRICT": strict_val},
                )
                self.assertNotEqual(result.returncode, 0)
                self.assertIn("Baseline validation failed", result.stderr)
                self.assertIn(expected_token, result.stderr)

        # Legacy pre-calibration baseline (no workflow/runId) emits a CI warning and passes
        # until JVM_BENCHMARK_STRICT=1 or promote_device_baselines.apply_ci_ratchets locks it.
        fixture_legacy = self._create_repo_fixture(writable_dirs=("tools/ci",))
        baseline_legacy = fixture_legacy / "tools/ci/benchmark_baseline.json"
        data_legacy = json.loads(baseline_legacy.read_text(encoding="utf-8"))
        data_legacy["commit"].pop("workflow", None)
        data_legacy["commit"].pop("runId", None)
        data_legacy["commit"]["ref"] = "stitch/feature-branch"
        baseline_legacy.write_text(json.dumps(data_legacy, indent=2) + "\n", encoding="utf-8")
        result_legacy = self._run_guardrails(
            fixture_legacy,
            env_overrides={"JVM_BENCHMARK_STRICT": "0"},
        )
        self.assertEqual(result_legacy.returncode, 0, msg=result_legacy.stderr)
        self.assertIn("::warning title=benchmark_baseline.json%3A%3Aprovenance::", result_legacy.stdout)

    def test_jvm_benchmark_rejects_mismatched_digest_even_without_strict_mode(
        self,
    ) -> None:
        fixture = self._create_repo_fixture(writable_dirs=("tools/ci",))
        baseline = fixture / "tools/ci/benchmark_baseline.json"
        data = json.loads(baseline.read_text(encoding="utf-8"))
        data["commit"]["benchmarksSha256"] = report_benchmarks.compute_benchmarks_digest(
            data["benchmarks"]
        )
        first_key = next(iter(data["benchmarks"]))
        data["benchmarks"][first_key]["median"] = float(data["benchmarks"][first_key]["median"]) + 1.0
        baseline.write_text(json.dumps(data, indent=2) + "\n", encoding="utf-8")

        result = self._run_guardrails(
            fixture,
            env_overrides={"JVM_BENCHMARK_STRICT": "0"},
        )
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("Baseline validation failed", result.stderr)
        self.assertIn("benchmarksSha256", result.stderr)

    def test_jvm_benchmark_promoted_ratchet_triggers_provenance_on_benchmarks_sha256(
        self,
    ) -> None:
        import promote_device_baselines

        fixture = self._create_repo_fixture(writable_dirs=("tools/ci",))
        promote_device_baselines.apply_ci_ratchets(fixture, {"jvm_benchmark"})

        baseline = fixture / "tools/ci/benchmark_baseline.json"
        data = json.loads(baseline.read_text(encoding="utf-8"))
        data["commit"]["ref"] = "main"
        data["commit"].pop("workflow", None)
        data["commit"].pop("runId", None)
        data["commit"]["benchmarksSha256"] = report_benchmarks.compute_benchmarks_digest(
            data["benchmarks"]
        )
        baseline.write_text(json.dumps(data, indent=2) + "\n", encoding="utf-8")

        result = self._run_guardrails(
            fixture,
            env_overrides={"JVM_BENCHMARK_STRICT": "0"},
        )
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("Baseline validation failed", result.stderr)
        self.assertIn("workflow", result.stderr)

        # Even if workflow, runId, AND benchmarksSha256 are all stripped and
        # JVM_BENCHMARK_STRICT=0, the promoted ratchet enforces --require-run-provenance unconditionally.
        data["commit"].pop("benchmarksSha256", None)
        data["commit"]["ref"] = "main"
        baseline.write_text(json.dumps(data, indent=2) + "\n", encoding="utf-8")
        result_stripped = self._run_guardrails(
            fixture,
            env_overrides={"JVM_BENCHMARK_STRICT": "0"},
        )
        self.assertNotEqual(result_stripped.returncode, 0)
        self.assertIn("Baseline validation failed", result_stripped.stderr)
        self.assertIn("workflow", result_stripped.stderr)

    def test_fails_when_benchmark_refresh_workflow_passes_warn_on_spread(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=(".github",))
        workflow = fixture / ".github/workflows/benchmark-baseline-refresh.yml"
        content = workflow.read_text(encoding="utf-8")
        self.assertNotIn("--warn-on-spread", content)
        workflow.write_text(
            content.replace(
                "--require-static-benchmark-metrics",
                "--require-static-benchmark-metrics \\\n            --warn-on-spread",
                1,
            ),
            encoding="utf-8",
        )
        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("--warn-on-spread", result.stderr)

    def test_fails_when_benchmark_record_workflow_requests_write_or_writes_baseline(self) -> None:
        fixture_write = self._create_repo_fixture(writable_dirs=(".github",))
        workflow_write = fixture_write / ".github/workflows/benchmark-record.yml"
        content_write = workflow_write.read_text(encoding="utf-8")
        self.assertIn("contents: read", content_write)
        workflow_write.write_text(
            content_write.replace("contents: read", "contents: write", 1),
            encoding="utf-8",
        )
        result_write = self._run_guardrails(fixture_write)
        self.assertNotEqual(result_write.returncode, 0)
        self.assertIn("benchmark-record.yml", result_write.stderr)
        self.assertIn("contents: write", result_write.stderr)

        fixture_baseline = self._create_repo_fixture(writable_dirs=(".github",))
        workflow_baseline = fixture_baseline / ".github/workflows/benchmark-record.yml"
        content_baseline = workflow_baseline.read_text(encoding="utf-8")
        workflow_baseline.write_text(
            content_baseline + "\n          # --write-baseline tools/ci/benchmark_baseline.json\n",
            encoding="utf-8",
        )
        result_baseline = self._run_guardrails(fixture_baseline)
        self.assertNotEqual(result_baseline.returncode, 0)
        self.assertIn("benchmark-record.yml", result_baseline.stderr)
        self.assertIn("--write-baseline", result_baseline.stderr)

    def test_fails_when_opensim_live_latency_baseline_is_malformed(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=("tools/ci",))
        baseline = fixture / "tools/ci/opensim_live_latency_baseline.json"
        data = json.loads(baseline.read_text(encoding="utf-8"))
        data["defaults"]["softThresholdPct"] = 200.0
        data["defaults"]["hardThresholdPct"] = 100.0
        baseline.write_text(json.dumps(data, indent=2) + "\n", encoding="utf-8")

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("Latency baseline validation failed", result.stderr)
        self.assertIn("softThresholdPct", result.stderr)

    def test_fails_when_opensim_live_latency_baseline_has_blinding_floor(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=("tools/ci",))
        baseline = fixture / "tools/ci/opensim_live_latency_baseline.json"
        data = json.loads(baseline.read_text(encoding="utf-8"))
        first_key = next(iter(data["metrics"]))
        data["metrics"][first_key]["minDeltaMs"] = 1000.0
        baseline.write_text(json.dumps(data, indent=2) + "\n", encoding="utf-8")

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("Latency baseline validation failed", result.stderr)
        self.assertIn("blinding minDeltaMs", result.stderr)

    def test_fails_when_opensim_live_latency_baseline_has_blinding_min_abs_noise_floor(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=("tools/ci",))
        baseline = fixture / "tools/ci/opensim_live_latency_baseline.json"
        data = json.loads(baseline.read_text(encoding="utf-8"))
        first_key = next(iter(data["metrics"]))
        data["metrics"][first_key]["minAbsNoiseFloorMs"] = 200.0
        baseline.write_text(json.dumps(data, indent=2) + "\n", encoding="utf-8")

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("Latency baseline validation failed", result.stderr)
        self.assertIn("blinding effective noise floor", result.stderr)

    def test_opensim_live_latency_strict_mode_rejects_pending_calibration_and_enforces_outliers(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=("tools/ci",))
        baseline = fixture / "tools/ci/opensim_live_latency_baseline.json"
        data = json.loads(baseline.read_text(encoding="utf-8"))

        # Under OPENSIM_LIVE_LATENCY_STRICT=1, --allow-pending-calibration must never be passed,
        # so any baseline carrying pendingCalibration fails closed.
        strict_pending = self._run_guardrails(
            fixture,
            env_overrides={"OPENSIM_LIVE_LATENCY_STRICT": "1"},
        )
        self.assertNotEqual(strict_pending.returncode, 0)
        self.assertIn("Latency baseline validation failed", strict_pending.stderr)
        self.assertIn("pendingCalibration", strict_pending.stderr)

        # A calibrated baseline (matching instrumentationSha256, no pendingCalibration, no outliers)
        # passes under OPENSIM_LIVE_LATENCY_STRICT=1.
        import report_junit

        expected_digest = report_junit.compute_live_instrumentation_digest(fixture)
        calibrated = {
            "schemaVersion": data["schemaVersion"],
            "generatedAtUtc": data["generatedAtUtc"],
            "commit": {
                **data["commit"],
                "instrumentationSha256": expected_digest,
            },
            "environment": data["environment"],
            "defaults": data["defaults"],
            "metrics": {
                "OpenSimLiveTest.logsInAndStreamsTheRegion::login": {"elapsedMs": 75.0},
                "OpenSimLiveTest.logsInAndStreamsTheRegion::region_handshake": {"elapsedMs": 12.0},
                "OpenSimLiveSessionTest.teleportHome::inter_region_teleport_home": {"elapsedMs": 3100.0},
                "OpenSimLiveSessionTest.teleportToTheNeighbourAndBackByName::chat_echo": {"elapsedMs": 60.0},
            },
            "telemetry": data.get("telemetry", {}),
        }
        baseline.write_text(json.dumps(calibrated, indent=2) + "\n", encoding="utf-8")
        strict_ok = self._run_guardrails(
            fixture,
            env_overrides={"OPENSIM_LIVE_LATENCY_STRICT": "1"},
        )
        self.assertEqual(
            strict_ok.returncode,
            0,
            msg=f"Expected strict mode to pass on calibrated baseline.\nstdout:\n{strict_ok.stdout}\nstderr:\n{strict_ok.stderr}",
        )

        # Injecting a teleport stall outlier (> 20s) fails closed under OPENSIM_LIVE_LATENCY_STRICT=1.
        teleport_outlier = json.loads(json.dumps(calibrated))
        teleport_outlier["metrics"]["OpenSimLiveSessionTest.teleportHome::inter_region_teleport_home"][
            "elapsedMs"
        ] = 35445.3
        baseline.write_text(json.dumps(teleport_outlier, indent=2) + "\n", encoding="utf-8")
        strict_teleport_fail = self._run_guardrails(
            fixture,
            env_overrides={"OPENSIM_LIVE_LATENCY_STRICT": "1"},
        )
        self.assertNotEqual(strict_teleport_fail.returncode, 0)
        self.assertIn("teleport stall outlier", strict_teleport_fail.stderr)

        # Injecting a chat_echo stall outlier (> 5s) fails closed under OPENSIM_LIVE_LATENCY_STRICT=1.
        chat_outlier = json.loads(json.dumps(calibrated))
        chat_outlier["metrics"]["OpenSimLiveSessionTest.teleportToTheNeighbourAndBackByName::chat_echo"][
            "elapsedMs"
        ] = 9221.3
        baseline.write_text(json.dumps(chat_outlier, indent=2) + "\n", encoding="utf-8")
        strict_chat_fail = self._run_guardrails(
            fixture,
            env_overrides={"OPENSIM_LIVE_LATENCY_STRICT": "1"},
        )
        self.assertNotEqual(strict_chat_fail.returncode, 0)
        self.assertIn("chat_echo stall outlier", strict_chat_fail.stderr)

    def test_opensim_live_latency_ratchet_enforces_provenance_and_positive_elapsed_ms(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=("tools/ci",))
        baseline = fixture / "tools/ci/opensim_live_latency_baseline.json"
        data = json.loads(baseline.read_text(encoding="utf-8"))

        # Stripping both commit.workflow and commit.runId must fail guardrails by default
        # without setting OPENSIM_LIVE_LATENCY_STRICT=1.
        missing_both = json.loads(json.dumps(data))
        missing_both["commit"].pop("workflow", None)
        missing_both["commit"].pop("runId", None)
        baseline.write_text(json.dumps(missing_both, indent=2) + "\n", encoding="utf-8")
        result_missing_both = self._run_guardrails(fixture)
        self.assertNotEqual(result_missing_both.returncode, 0)
        self.assertIn("Latency baseline validation failed", result_missing_both.stderr)
        self.assertIn("workflow", result_missing_both.stderr)

        # Stripping commit.workflow alone must fail guardrails by default.
        missing_workflow = json.loads(json.dumps(data))
        missing_workflow["commit"].pop("workflow", None)
        baseline.write_text(json.dumps(missing_workflow, indent=2) + "\n", encoding="utf-8")
        result_missing_workflow = self._run_guardrails(fixture)
        self.assertNotEqual(result_missing_workflow.returncode, 0)
        self.assertIn("Latency baseline validation failed", result_missing_workflow.stderr)
        self.assertIn("workflow", result_missing_workflow.stderr)

        # Stripping commit.runId alone must fail guardrails by default.
        missing_run_id = json.loads(json.dumps(data))
        missing_run_id["commit"].pop("runId", None)
        baseline.write_text(json.dumps(missing_run_id, indent=2) + "\n", encoding="utf-8")
        result_missing_run_id = self._run_guardrails(fixture)
        self.assertNotEqual(result_missing_run_id.returncode, 0)
        self.assertIn("Latency baseline validation failed", result_missing_run_id.stderr)
        self.assertIn("runId", result_missing_run_id.stderr)

        # Injecting 0.0 elapsedMs must fail guardrails even with valid provenance metadata.
        zero_with_provenance = json.loads(json.dumps(data))
        zero_with_provenance["metrics"][
            "OpenSimLiveTest.logsInAndStreamsTheRegion::region_handshake"
        ]["elapsedMs"] = 0.0
        baseline.write_text(json.dumps(zero_with_provenance, indent=2) + "\n", encoding="utf-8")
        result_zero_default = self._run_guardrails(fixture)
        self.assertNotEqual(result_zero_default.returncode, 0)
        self.assertIn("Latency baseline validation failed", result_zero_default.stderr)
        self.assertIn("elapsedMs", result_zero_default.stderr)

        # Setting 0.0 elapsedMs still fails even if allowZeroElapsedMs: true is set.
        zero_allow = json.loads(json.dumps(data))
        zero_allow["metrics"]["OpenSimLiveTest.logsInAndStreamsTheRegion::region_handshake"] = {
            "elapsedMs": 0.0,
            "allowZeroElapsedMs": True,
        }
        baseline.write_text(json.dumps(zero_allow, indent=2) + "\n", encoding="utf-8")
        result_zero = self._run_guardrails(fixture)
        self.assertNotEqual(result_zero.returncode, 0)
        self.assertIn("Latency baseline validation failed", result_zero.stderr)
        self.assertIn("elapsedMs", result_zero.stderr)

    def test_opensim_workload_ratchet_enforces_provenance_when_commit_metadata_present(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=("tools/ci",))
        baseline = fixture / "tools/ci/opensim_workload_baseline.json"
        data = json.loads(baseline.read_text(encoding="utf-8"))
        data["commit"]["workflow"] = "Benchmark Baseline Refresh"
        baseline.write_text(json.dumps(data, indent=2) + "\n", encoding="utf-8")

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("Baseline validation failed", result.stderr)
        self.assertIn("runId", result.stderr)

    def test_fails_when_wear_string_catalog_is_out_of_order(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=("wear/src/main/res",))
        catalog = fixture / "wear/src/main/res/values/strings.xml"
        original = catalog.read_text(encoding="utf-8")
        unsorted = original.replace(
            "</resources>",
            '    <string name="aaa_out_of_order_probe">Out of order</string>\n</resources>',
            1,
        )
        self.assertNotEqual(original, unsorted)
        catalog.write_text(unsorted, encoding="utf-8")

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("not alphabetically sorted", result.stderr)
        self.assertIn("wear/src/main/res/values/strings.xml", result.stderr)
        self.assertIn("python3 tools/ci/sort_string_catalogs.py --fix", result.stderr)

    def test_fails_when_gitattributes_omits_android_strings_merge_driver(self) -> None:
        fixture = self._create_repo_fixture()
        gitattributes = fixture / ".gitattributes"
        original = gitattributes.read_text(encoding="utf-8")
        updated = "\n".join(
            line for line in original.splitlines() if "merge=android-strings" not in line
        ) + "\n"
        self.assertNotEqual(original, updated)
        gitattributes.write_text(updated, encoding="utf-8")

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("merge=android-strings", result.stderr)

    def test_fails_when_gitattributes_omits_wear_android_strings_merge_driver(self) -> None:
        fixture = self._create_repo_fixture()
        gitattributes = fixture / ".gitattributes"
        original = gitattributes.read_text(encoding="utf-8")
        updated = "\n".join(
            line
            for line in original.splitlines()
            if "wear/src/main/res/values*/strings*.xml" not in line
        ) + "\n"
        self.assertNotEqual(original, updated)
        gitattributes.write_text(updated, encoding="utf-8")

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("wear/src/main/res/values*/strings*.xml", result.stderr)
        self.assertIn("merge=android-strings", result.stderr)

    def test_skips_wear_string_guardrails_when_wear_module_is_absent(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=("app/src/main/res", "wear/src/main/res"))
        (fixture / "wear/build.gradle.kts").unlink()
        (fixture / "wear/src/main/AndroidManifest.xml").unlink()
        shutil.rmtree(fixture / "wear/src/main/res")

        gitattributes = fixture / ".gitattributes"
        original = gitattributes.read_text(encoding="utf-8")
        updated = "\n".join(
            line
            for line in original.splitlines()
            if "wear/src/main/res/values*/strings*.xml" not in line
        ) + "\n"
        self.assertNotEqual(original, updated)
        gitattributes.write_text(updated, encoding="utf-8")

        result = self._run_guardrails(fixture)
        self.assertEqual(
            result.returncode,
            0,
            msg=f"Expected exit code 0 without wear module.\nstdout:\n{result.stdout}\nstderr:\n{result.stderr}",
        )

    def test_fails_when_gitattributes_omits_verification_metadata_merge_driver(self) -> None:
        fixture = self._create_repo_fixture()
        gitattributes = fixture / ".gitattributes"
        original = gitattributes.read_text(encoding="utf-8")
        updated = "\n".join(
            line for line in original.splitlines() if "merge=gradle-verification-metadata" not in line
        ) + "\n"
        self.assertNotEqual(original, updated)
        gitattributes.write_text(updated, encoding="utf-8")

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("merge=gradle-verification-metadata", result.stderr)

    def test_fails_when_merge_strings_xml_is_not_executable(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=("tools/ci",))
        driver = fixture / "tools/ci/merge_strings_xml.py"
        driver.chmod(driver.stat().st_mode & ~0o111)

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("tools/ci/merge_strings_xml.py", result.stderr)
        self.assertIn("not executable on disk", result.stderr)

    def test_fails_when_merge_verification_metadata_xml_is_not_executable(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=("tools/ci",))
        driver = fixture / "tools/ci/merge_verification_metadata_xml.py"
        driver.chmod(driver.stat().st_mode & ~0o111)

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("tools/ci/merge_verification_metadata_xml.py", result.stderr)
        self.assertIn("not executable on disk", result.stderr)

    def test_fails_when_gitattributes_omits_ci_ratchet_or_helper_timings_merge_drivers(self) -> None:
        for attr in ("merge=ci-ratchet-allowlist", "merge=helper-timings-json"):
            with self.subTest(attr=attr):
                fixture = self._create_repo_fixture()
                gitattributes = fixture / ".gitattributes"
                original = gitattributes.read_text(encoding="utf-8")
                updated = "\n".join(
                    line for line in original.splitlines() if attr not in line
                ) + "\n"
                self.assertNotEqual(original, updated)
                gitattributes.write_text(updated, encoding="utf-8")

                result = self._run_guardrails(fixture)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn(attr, result.stderr)

    def test_fails_when_new_ci_merge_drivers_are_not_executable(self) -> None:
        for rel in ("tools/ci/merge_ratchet_allowlist.py", "tools/ci/merge_helper_timings_json.py"):
            with self.subTest(driver=rel):
                fixture = self._create_repo_fixture(writable_dirs=("tools/ci",))
                driver = fixture / rel
                driver.chmod(driver.stat().st_mode & ~0o111)

                result = self._run_guardrails(fixture)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn(rel, result.stderr)
                self.assertIn("not executable on disk", result.stderr)

    def test_fails_when_repo_guardrails_step_is_gated_by_if(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=(".github",))
        workflow_path = fixture / ".github/workflows/reusable-verify.yml"
        content = workflow_path.read_text(encoding="utf-8")
        target = (
            "      - name: Verify repository guardrails\n"
            "        if: steps.changes.outputs.pr_closed != 'true'\n"
            "        env:\n"
            "          PR_BASE_SHA: ${{ github.event.pull_request.base.sha }}\n"
            "          MERGE_GROUP_BASE_SHA: ${{ github.event.merge_group.base_sha }}\n"
            "        run: |"
        )
        replacement = (
            "      - name: Verify repository guardrails\n"
            "        if: github.event_name != 'pull_request'\n"
            "        env:\n"
            "          PR_BASE_SHA: ${{ github.event.pull_request.base.sha }}\n"
            "          MERGE_GROUP_BASE_SHA: ${{ github.event.merge_group.base_sha }}\n"
            "        run: |"
        )
        self.assertIn(target, content)
        workflow_path.write_text(content.replace(target, replacement, 1), encoding="utf-8")

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("job detect-changes", result.stderr)
        self.assertIn("steps.changes.outputs.pr_closed != 'true'", result.stderr)

    def test_fails_when_detect_changes_omits_guardrail_step(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=(".github",))
        workflow_path = fixture / ".github/workflows/reusable-verify.yml"
        content = workflow_path.read_text(encoding="utf-8")
        guardrail_step = (
            "      - name: Verify repository guardrails\n"
            "        if: steps.changes.outputs.pr_closed != 'true'\n"
            "        env:\n"
            "          PR_BASE_SHA: ${{ github.event.pull_request.base.sha }}\n"
            "          MERGE_GROUP_BASE_SHA: ${{ github.event.merge_group.base_sha }}\n"
            "        run: |\n"
            "          test -x tools/ci/check_repo_guardrails.sh\n"
            "          ./tools/ci/check_repo_guardrails.sh\n"
        )
        self.assertIn(guardrail_step, content)
        workflow_path.write_text(content.replace(guardrail_step, "", 1), encoding="utf-8")

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("job detect-changes", result.stderr)
        self.assertIn("must include a step running tools/ci/check_repo_guardrails.sh", result.stderr)

    def test_fails_when_downstream_job_omits_detect_changes_need(self) -> None:
        downstream_jobs = (
            ("ci-helper-tests", "    name: CI & OpenSim Helper Unit Tests (Shard ${{ matrix.shard_index }}/4)\n", "    needs: [detect-changes]\n"),
            ("core-and-mockgrid", "    name: Core & MockGrid JVM Tests\n", "    needs: [detect-changes]\n"),
            ("android-spotless", "    name: Android Spotless\n", "    needs: [detect-changes]\n"),
            ("lib-compile-debug", "    name: Android Library Debug Compile Warm-Up\n", "    needs: [detect-changes]\n"),
            ("app-compile-debug", "    name: Android App Debug Compile Warm-Up\n", "    needs: [detect-changes, lib-compile-debug]\n"),
            ("app-checks", "    name: Android App Checks & Native Host Tests\n", "    needs: [detect-changes, lib-compile-debug, app-compile-debug]\n"),
            ("lib-unit-tests", "    name: Android Library Unit Tests (Shard ${{ matrix.shard_index }}/3)\n", "    needs: [detect-changes, lib-compile-debug]\n"),
            ("app-benchmark-dex-check", "    name: Android App Benchmark DEX Check\n", "    needs: [detect-changes, lib-compile-debug, app-compile-debug]\n"),
            ("app-unit-tests", "    name: Android App Unit Tests (Shard ${{ matrix.shard_index }}/4)\n", "    needs: [detect-changes, lib-compile-debug, app-compile-debug]\n"),
            ("app-roborazzi", "    name: Android App Roborazzi Snapshots\n", "    needs: [detect-changes, lib-compile-debug, app-compile-debug]\n"),
            ("app-lint-debug", "    name: Android App Debug Lint\n", "    needs: [detect-changes, lib-compile-debug, app-compile-debug]\n"),
            ("lib-lint-debug", "    name: Android Library Debug Lint\n", "    needs: [detect-changes, lib-compile-debug]\n"),
            ("app-lint-release", "    name: Android App Release Lint\n", "    needs: [detect-changes]\n"),
            ("lib-lint-release", "    name: Android Library Release Lint\n", "    needs: [detect-changes]\n"),
            ("app-build", "    name: Android App Debug & Release APKs\n", "    needs: [detect-changes]\n"),
            ("app-instrumentation", "    name: Android App Instrumentation & JNI Tests\n", "    needs: [detect-changes, ci-helper-tests, core-and-mockgrid, android-spotless, lib-compile-debug, app-compile-debug, app-checks, lib-unit-tests, app-benchmark-dex-check, app-unit-tests, app-roborazzi, app-lint-debug, lib-lint-debug]\n"),
            ("app-macrobenchmark", "    name: Android App Macrobenchmarks\n", "    needs: [detect-changes, ci-helper-tests, core-and-mockgrid, android-spotless, lib-compile-debug, app-compile-debug, app-checks, lib-unit-tests, app-benchmark-dex-check, app-unit-tests, app-roborazzi, app-lint-debug, lib-lint-debug]\n"),
            ("wear-test-and-lint", "    name: Wear OS Unit Tests & Lint\n", "    needs: [detect-changes]\n"),
            ("import-build-compile", "    name: Slim Import-Build Compile Check\n", "    needs: [detect-changes, ci-helper-tests, core-and-mockgrid, android-spotless, lib-compile-debug, app-compile-debug, app-checks, lib-unit-tests, app-benchmark-dex-check, app-unit-tests, app-roborazzi, app-lint-debug, lib-lint-debug]\n"),
            ("benchmarks", "    name: JVM Benchmarks\n", "    needs: [detect-changes, ci-helper-tests, core-and-mockgrid, android-spotless, lib-compile-debug, app-compile-debug, app-checks, lib-unit-tests, app-benchmark-dex-check, app-unit-tests, app-roborazzi, app-lint-debug, lib-lint-debug]\n"),
            (
                "verify-gate",
                "    name: Verify Gate\n",
                "    needs: [detect-changes, ci-helper-tests, core-and-mockgrid, android-spotless, lib-compile-debug, app-compile-debug, app-checks, lib-unit-tests, app-benchmark-dex-check, app-unit-tests, app-roborazzi, app-lint-debug, lib-lint-debug, app-lint-release, lib-lint-release, app-build, app-instrumentation, app-macrobenchmark, wear-test-and-lint, import-build-compile, benchmarks]\n",
            ),
        )
        for job_id, name_line, needs_line in downstream_jobs:
            with self.subTest(job_id=job_id):
                fixture = self._create_repo_fixture(writable_dirs=(".github",))
                workflow_path = fixture / ".github/workflows/reusable-verify.yml"
                content = workflow_path.read_text(encoding="utf-8")
                target = f"{name_line}{needs_line}"
                self.assertIn(target, content)
                workflow_path.write_text(content.replace(target, name_line, 1), encoding="utf-8")

                result = self._run_guardrails(fixture)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn(f"job {job_id}", result.stderr)
                self.assertIn("must declare needs: [detect-changes]", result.stderr)

    def test_fails_when_standalone_repo_guardrails_job_or_needs_reference_is_added(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=(".github",))
        workflow_path = fixture / ".github/workflows/reusable-verify.yml"
        content = workflow_path.read_text(encoding="utf-8")
        target = (
            "  app-checks:\n"
            "    name: Android App Checks & Native Host Tests\n"
            "    needs: [detect-changes, lib-compile-debug, app-compile-debug]\n"
        )
        self.assertIn(target, content)
        workflow_path.write_text(
            content.replace(
                target,
                "  app-checks:\n"
                "    name: Android App Checks & Native Host Tests\n"
                "    needs: [detect-changes, repo-guardrails, lib-compile-debug, app-compile-debug]\n",
                1,
            ),
            encoding="utf-8",
        )
        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("job app-checks): must not depend on removed repo-guardrails job", result.stderr)

        fixture_standalone = self._create_repo_fixture(writable_dirs=(".github",))
        workflow_standalone = fixture_standalone / ".github/workflows/reusable-verify.yml"
        content_standalone = workflow_standalone.read_text(encoding="utf-8")
        ci_helper_anchor = "  ci-helper-tests:\n"
        self.assertIn(ci_helper_anchor, content_standalone)
        workflow_standalone.write_text(
            content_standalone.replace(
                ci_helper_anchor,
                "  repo-guardrails:\n"
                "    name: Repo Guardrails\n"
                "    runs-on: ubuntu-latest\n"
                "    steps:\n"
                "      - run: ./tools/ci/check_repo_guardrails.sh\n\n"
                + ci_helper_anchor,
                1,
            ),
            encoding="utf-8",
        )
        result_standalone = self._run_guardrails(fixture_standalone)
        self.assertNotEqual(result_standalone.returncode, 0)
        self.assertIn("must not define a separate repo-guardrails job", result_standalone.stderr)

        fixture2 = self._create_repo_fixture(writable_dirs=(".github",))
        workflow_path2 = fixture2 / ".github/workflows/reusable-verify.yml"
        content2 = workflow_path2.read_text(encoding="utf-8")
        gate_target = (
            "  verify-gate:\n"
            "    name: Verify Gate\n"
            "    needs: [detect-changes, ci-helper-tests, core-and-mockgrid, android-spotless, lib-compile-debug, app-compile-debug, app-checks, lib-unit-tests, app-benchmark-dex-check, app-unit-tests, app-roborazzi, app-lint-debug, lib-lint-debug, app-lint-release, lib-lint-release, app-build, app-instrumentation, app-macrobenchmark, wear-test-and-lint, import-build-compile, benchmarks]\n"
        )
        self.assertIn(gate_target, content2)
        workflow_path2.write_text(
            content2.replace(
                gate_target,
                "  verify-gate:\n"
                "    name: Verify Gate\n"
                "    needs: [detect-changes, repo-guardrails, ci-helper-tests, core-and-mockgrid, android-spotless, lib-compile-debug, app-compile-debug, app-checks, lib-unit-tests, app-benchmark-dex-check, app-unit-tests, app-roborazzi, app-lint-debug, lib-lint-debug, app-lint-release, lib-lint-release, app-build, app-instrumentation, app-macrobenchmark, wear-test-and-lint, import-build-compile, benchmarks]\n",
                1,
            ),
            encoding="utf-8",
        )
        result2 = self._run_guardrails(fixture2)
        self.assertNotEqual(result2.returncode, 0)
        self.assertIn("job verify-gate): must not depend on removed repo-guardrails job", result2.stderr)

    def test_passes_when_verify_gate_uses_not_cancelled(self) -> None:
        fixture = self._create_repo_fixture()
        workflow_path = fixture / ".github/workflows/reusable-verify.yml"
        content = workflow_path.read_text(encoding="utf-8")
        self.assertIn("    if: ${{ !cancelled() }}\n", content)

        result = self._run_guardrails(fixture)
        self.assertEqual(
            result.returncode,
            0,
            msg=f"Expected exit code 0.\nstdout:\n{result.stdout}\nstderr:\n{result.stderr}",
        )

    def test_fails_when_verify_gate_uses_always(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=(".github",))
        workflow_path = fixture / ".github/workflows/reusable-verify.yml"
        content = workflow_path.read_text(encoding="utf-8")
        target = (
            "  verify-gate:\n"
            "    name: Verify Gate\n"
            "    needs: [detect-changes, ci-helper-tests, core-and-mockgrid, android-spotless, lib-compile-debug, app-compile-debug, app-checks, lib-unit-tests, app-benchmark-dex-check, app-unit-tests, app-roborazzi, app-lint-debug, lib-lint-debug, app-lint-release, lib-lint-release, app-build, app-instrumentation, app-macrobenchmark, wear-test-and-lint, import-build-compile, benchmarks]\n"
            "    if: ${{ !cancelled() }}\n"
        )
        replacement = (
            "  verify-gate:\n"
            "    name: Verify Gate\n"
            "    needs: [detect-changes, ci-helper-tests, core-and-mockgrid, android-spotless, lib-compile-debug, app-compile-debug, app-checks, lib-unit-tests, app-benchmark-dex-check, app-unit-tests, app-roborazzi, app-lint-debug, lib-lint-debug, app-lint-release, lib-lint-release, app-build, app-instrumentation, app-macrobenchmark, wear-test-and-lint, import-build-compile, benchmarks]\n"
            "    if: always()\n"
        )
        self.assertIn(target, content)
        workflow_path.write_text(content.replace(target, replacement, 1), encoding="utf-8")

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("job verify-gate", result.stderr)
        self.assertIn("!cancelled()", result.stderr)

    def test_fails_when_verify_gate_omits_if_condition(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=(".github",))
        workflow_path = fixture / ".github/workflows/reusable-verify.yml"
        content = workflow_path.read_text(encoding="utf-8")
        target = (
            "  verify-gate:\n"
            "    name: Verify Gate\n"
            "    needs: [detect-changes, ci-helper-tests, core-and-mockgrid, android-spotless, lib-compile-debug, app-compile-debug, app-checks, lib-unit-tests, app-benchmark-dex-check, app-unit-tests, app-roborazzi, app-lint-debug, lib-lint-debug, app-lint-release, lib-lint-release, app-build, app-instrumentation, app-macrobenchmark, wear-test-and-lint, import-build-compile, benchmarks]\n"
            "    if: ${{ !cancelled() }}\n"
        )
        replacement = (
            "  verify-gate:\n"
            "    name: Verify Gate\n"
            "    needs: [detect-changes, ci-helper-tests, core-and-mockgrid, android-spotless, lib-compile-debug, app-compile-debug, app-checks, lib-unit-tests, app-benchmark-dex-check, app-unit-tests, app-roborazzi, app-lint-debug, lib-lint-debug, app-lint-release, lib-lint-release, app-build, app-instrumentation, app-macrobenchmark, wear-test-and-lint, import-build-compile, benchmarks]\n"
        )
        self.assertIn(target, content)
        workflow_path.write_text(content.replace(target, replacement, 1), encoding="utf-8")

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("job verify-gate", result.stderr)
        self.assertIn("!cancelled()", result.stderr)

    def test_passes_with_current_refresh_verification_workflow(self) -> None:
        fixture = self._create_repo_fixture()
        workflow_path = fixture / ".github/workflows/refresh-verification-metadata.yml"
        content = workflow_path.read_text(encoding="utf-8")
        self.assertEqual(content.count("resolveVerificationDependencies"), 2)
        self.assertEqual(content.count(":app:compileDebugAndroidTestKotlin"), 2)

        result = self._run_guardrails(fixture)
        self.assertEqual(
            result.returncode,
            0,
            msg=f"Expected exit code 0.\nstdout:\n{result.stdout}\nstderr:\n{result.stderr}",
        )

    def test_fails_when_pr_audit_workflow_drops_default_branch_checkout_pin(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=(".github",))
        workflow_path = fixture / ".github/workflows/pr-audit.yml"
        content = workflow_path.read_text(encoding="utf-8")
        target = "          ref: ${{ github.event.repository.default_branch }}\n"
        self.assertIn(target, content)
        workflow_path.write_text(content.replace(target, "", 1), encoding="utf-8")

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("pr-audit.yml", result.stderr)
        self.assertIn("must pin ref to ${{ github.event.repository.default_branch }}", result.stderr)

    def test_fails_when_pr_audit_workflow_drops_persist_credentials_false(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=(".github",))
        workflow_path = fixture / ".github/workflows/pr-audit.yml"
        content = workflow_path.read_text(encoding="utf-8")
        target = "          persist-credentials: false\n"
        self.assertIn(target, content)
        workflow_path.write_text(content.replace(target, "", 1), encoding="utf-8")

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("pr-audit.yml", result.stderr)
        self.assertIn("must set persist-credentials: false", result.stderr)

    def test_fails_when_pr_audit_workflow_unguards_workflow_dispatch(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=(".github",))
        workflow_path = fixture / ".github/workflows/pr-audit.yml"
        content = workflow_path.read_text(encoding="utf-8")
        target = (
            "      (github.event_name == 'workflow_dispatch' &&\n"
            "       github.ref == format('refs/heads/{0}', github.event.repository.default_branch)) ||\n"
        )
        replacement = "      github.event_name == 'workflow_dispatch' ||\n"
        self.assertIn(target, content)
        workflow_path.write_text(content.replace(target, replacement, 1), encoding="utf-8")

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("pr-audit.yml", result.stderr)
        self.assertIn("must guard workflow_dispatch to the default branch", result.stderr)

    def test_fails_when_refresh_workflow_adds_issue_comment_trigger(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=(".github",))
        workflow_path = fixture / ".github/workflows/refresh-verification-metadata.yml"
        content = workflow_path.read_text(encoding="utf-8")
        target = "on:\n  workflow_dispatch:\n"
        replacement = "on:\n  issue_comment:\n    types: [created]\n  workflow_dispatch:\n"
        self.assertIn(target, content)
        workflow_path.write_text(content.replace(target, replacement, 1), encoding="utf-8")

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("refresh-verification-metadata.yml", result.stderr)
        self.assertIn("must not use issue_comment trigger", result.stderr)

    def test_fails_when_refresh_write_step_omits_android_test_task(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=(".github",))
        workflow_path = fixture / ".github/workflows/refresh-verification-metadata.yml"
        content = workflow_path.read_text(encoding="utf-8")
        target = (
            "            :app:compileDebugAndroidTestKotlin \\\n"
            "            :app:compileReleaseKotlin \\\n"
        )
        replacement = "            :app:compileReleaseKotlin \\\n"
        self.assertIn(target, content)
        workflow_path.write_text(content.replace(target, replacement, 1), encoding="utf-8")

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("refresh-verification-metadata.yml", result.stderr)
        self.assertIn(
            "write-verification-metadata step must include :app:compileDebugAndroidTestKotlin",
            result.stderr,
        )

    def test_fails_when_refresh_strict_reverify_step_omits_android_test_task(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=(".github",))
        workflow_path = fixture / ".github/workflows/refresh-verification-metadata.yml"
        content = workflow_path.read_text(encoding="utf-8")
        target = (
            "            :app:compileDebugAndroidTestKotlin \\\n"
            "            :app:compileReleaseKotlin \\\n"
        )
        replacement = "            :app:compileReleaseKotlin \\\n"
        self.assertEqual(content.count(target), 2)
        workflow_path.write_text(replacement.join(content.rsplit(target, 1)), encoding="utf-8")

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("refresh-verification-metadata.yml", result.stderr)
        self.assertIn(
            "strict re-verification step must include :app:compileDebugAndroidTestKotlin",
            result.stderr,
        )

    def test_fails_when_refresh_android_test_task_is_commented_out(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=(".github",))
        workflow_path = fixture / ".github/workflows/refresh-verification-metadata.yml"
        content = workflow_path.read_text(encoding="utf-8")
        target = "            :app:compileDebugAndroidTestKotlin \\\n"
        replacement = "            # :app:compileDebugAndroidTestKotlin \\\n"
        self.assertEqual(content.count(target), 2)
        workflow_path.write_text(content.replace(target, replacement), encoding="utf-8")

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn(
            "write-verification-metadata step must include :app:compileDebugAndroidTestKotlin",
            result.stderr,
        )
        self.assertIn(
            "strict re-verification step must include :app:compileDebugAndroidTestKotlin",
            result.stderr,
        )

    def test_fails_when_refresh_steps_omit_core_benchmark_or_live_compile_tasks(self) -> None:
        for task in (":core:compileBenchmarkTestKotlin", ":core:compileLiveTestKotlin"):
            with self.subTest(step="write", task=task):
                fixture = self._create_repo_fixture(writable_dirs=(".github",))
                workflow_path = fixture / ".github/workflows/refresh-verification-metadata.yml"
                content = workflow_path.read_text(encoding="utf-8")
                target = f"            {task} \\\n"
                self.assertEqual(content.count(target), 2)
                workflow_path.write_text(content.replace(target, "", 1), encoding="utf-8")

                result = self._run_guardrails(fixture)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn(
                    f"write-verification-metadata step must include {task}",
                    result.stderr,
                )

            with self.subTest(step="strict", task=task):
                fixture = self._create_repo_fixture(writable_dirs=(".github",))
                workflow_path = fixture / ".github/workflows/refresh-verification-metadata.yml"
                content = workflow_path.read_text(encoding="utf-8")
                target = f"            {task} \\\n"
                self.assertEqual(content.count(target), 2)
                first_idx = content.index(target)
                second_idx = content.index(target, first_idx + len(target))
                updated = content[:second_idx] + content[second_idx + len(target) :]
                workflow_path.write_text(updated, encoding="utf-8")

                result = self._run_guardrails(fixture)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn(
                    f"strict re-verification step must include {task}",
                    result.stderr,
                )

    def test_fails_when_refresh_compute_job_grants_write_permissions(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=(".github",))
        workflow_path = fixture / ".github/workflows/refresh-verification-metadata.yml"
        content = workflow_path.read_text(encoding="utf-8")
        target = "    permissions:\n      contents: read\n"
        replacement = "    permissions:\n      contents: write\n"
        self.assertIn(target, content)
        workflow_path.write_text(content.replace(target, replacement, 1), encoding="utf-8")

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("job compute-refresh", result.stderr)
        self.assertIn("permissions must be strictly {contents: read}", result.stderr)

    def test_fails_when_refresh_compute_job_references_refresh_token(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=(".github",))
        workflow_path = fixture / ".github/workflows/refresh-verification-metadata.yml"
        content = workflow_path.read_text(encoding="utf-8")
        target = "          GH_TOKEN: ${{ github.token }}\n"
        replacement = "          GH_TOKEN: ${{ secrets.VERIFICATION_REFRESH_TOKEN || github.token }}\n"
        self.assertIn(target, content)
        workflow_path.write_text(content.replace(target, replacement, 1), encoding="utf-8")

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("job compute-refresh", result.stderr)
        self.assertIn("must not reference VERIFICATION_REFRESH_TOKEN", result.stderr)

    def test_fails_when_refresh_compute_checkout_persists_credentials(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=(".github",))
        workflow_path = fixture / ".github/workflows/refresh-verification-metadata.yml"
        content = workflow_path.read_text(encoding="utf-8")
        target = (
            "          ref: ${{ steps.validate.outputs.head_sha }}\n"
            "          fetch-depth: 0\n"
            "          persist-credentials: false\n"
        )
        replacement = (
            "          ref: ${{ steps.validate.outputs.head_sha }}\n"
            "          fetch-depth: 0\n"
        )
        self.assertIn(target, content)
        workflow_path.write_text(content.replace(target, replacement, 1), encoding="utf-8")

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("job compute-refresh", result.stderr)
        self.assertIn("persist-credentials: false", result.stderr)

    def test_fails_when_refresh_commit_job_omits_compute_needs(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=(".github",))
        workflow_path = fixture / ".github/workflows/refresh-verification-metadata.yml"
        content = workflow_path.read_text(encoding="utf-8")
        target = "    needs: [compute-refresh]\n"
        self.assertIn(target, content)
        workflow_path.write_text(content.replace(target, "", 1), encoding="utf-8")

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("job commit-and-comment", result.stderr)
        self.assertIn("needs must include compute-refresh", result.stderr)

    def test_fails_when_refresh_commit_job_invokes_gradlew(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=(".github",))
        workflow_path = fixture / ".github/workflows/refresh-verification-metadata.yml"
        content = workflow_path.read_text(encoding="utf-8")
        target = '          git commit -m "chore(deps): refresh gradle/verification-metadata.xml"\n'
        replacement = (
            "          ./gradlew :core:test --no-daemon\n"
            '          git commit -m "chore(deps): refresh gradle/verification-metadata.xml"\n'
        )
        self.assertIn(target, content)
        workflow_path.write_text(content.replace(target, replacement, 1), encoding="utf-8")

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("job commit-and-comment", result.stderr)
        self.assertIn("must not invoke ./gradlew", result.stderr)

    def test_fails_when_refresh_compute_job_uses_writable_gradle_cache(self) -> None:
        for case_name, replacement in (
            ("explicit_false", "          cache-read-only: false\n"),
            ("omitted", ""),
        ):
            with self.subTest(case=case_name):
                fixture = self._create_repo_fixture(writable_dirs=(".github",))
                workflow_path = fixture / ".github/workflows/refresh-verification-metadata.yml"
                content = workflow_path.read_text(encoding="utf-8")
                target = "          cache-read-only: true\n"
                self.assertIn(target, content)
                workflow_path.write_text(
                    content.replace(target, replacement, 1), encoding="utf-8"
                )

                result = self._run_guardrails(fixture)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn("job compute-refresh", result.stderr)
                self.assertIn("cache-read-only: true", result.stderr)

    def test_fails_when_refresh_compute_job_writes_actions_cache(self) -> None:
        for case_name, action_ref in (
            ("cache_save", "actions/cache/save@55cc8345863c7cc4c66a329aec7e433d2d1c52a9"),
            ("cache_read_write", "actions/cache@55cc8345863c7cc4c66a329aec7e433d2d1c52a9"),
        ):
            with self.subTest(case=case_name):
                fixture = self._create_repo_fixture(writable_dirs=(".github",))
                workflow_path = fixture / ".github/workflows/refresh-verification-metadata.yml"
                content = workflow_path.read_text(encoding="utf-8")
                target = "        uses: actions/cache/restore@55cc8345863c7cc4c66a329aec7e433d2d1c52a9 # v6.1.0\n"
                replacement = f"        uses: {action_ref} # v6.1.0\n"
                self.assertIn(target, content)
                workflow_path.write_text(
                    content.replace(target, replacement, 1), encoding="utf-8"
                )

                result = self._run_guardrails(fixture)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn("job compute-refresh", result.stderr)
                self.assertIn("must not write GitHub Actions caches", result.stderr)

    def test_fails_when_refresh_write_command_omits_no_configuration_cache(self) -> None:
        for case_name, occurrence in (("jvm_write_cmd", 0), ("android_write_cmd", 1)):
            with self.subTest(case=case_name):
                fixture = self._create_repo_fixture(writable_dirs=(".github",))
                workflow_path = fixture / ".github/workflows/refresh-verification-metadata.yml"
                content = workflow_path.read_text(encoding="utf-8")
                target = (
                    "            --export-keys \\\n"
                    "            --no-configuration-cache \\\n"
                )
                replacement = "            --export-keys \\\n"
                self.assertEqual(content.count(target), 2)
                if occurrence == 0:
                    updated = content.replace(target, replacement, 1)
                else:
                    updated = replacement.join(content.rsplit(target, 1))
                workflow_path.write_text(updated, encoding="utf-8")

                result = self._run_guardrails(fixture)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn("job compute-refresh", result.stderr)
                self.assertIn(
                    "every --write-verification-metadata command must pass --no-configuration-cache",
                    result.stderr,
                )

    def test_fails_when_refresh_write_command_omits_no_build_cache(self) -> None:
        for case_name, occurrence in (("jvm_write_cmd", 0), ("android_write_cmd", 1)):
            with self.subTest(case=case_name):
                fixture = self._create_repo_fixture(writable_dirs=(".github",))
                workflow_path = fixture / ".github/workflows/refresh-verification-metadata.yml"
                content = workflow_path.read_text(encoding="utf-8")
                target = (
                    "            --no-configuration-cache \\\n"
                    "            --no-build-cache \\\n"
                )
                replacement = (
                    "            --no-configuration-cache \\\n"
                    "            --build-cache \\\n"
                )
                self.assertEqual(content.count(target), 2)
                if occurrence == 0:
                    updated = content.replace(target, replacement, 1)
                else:
                    updated = replacement.join(content.rsplit(target, 1))
                workflow_path.write_text(updated, encoding="utf-8")

                result = self._run_guardrails(fixture)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn("job compute-refresh", result.stderr)
                self.assertIn(
                    "every --write-verification-metadata command must pass --no-build-cache",
                    result.stderr,
                )

    def test_fails_when_refresh_steps_or_docs_omit_build_logic_compile_test_kotlin(
        self,
    ) -> None:
        target = "            :build-logic:compileTestKotlin \\\n"

        with self.subTest(step="write"):
            fixture = self._create_repo_fixture(writable_dirs=(".github",))
            workflow_path = fixture / ".github/workflows/refresh-verification-metadata.yml"
            content = workflow_path.read_text(encoding="utf-8")
            self.assertEqual(content.count(target), 2)
            workflow_path.write_text(content.replace(target, "", 1), encoding="utf-8")

            result = self._run_guardrails(fixture)
            self.assertNotEqual(result.returncode, 0)
            self.assertIn(
                "write-verification-metadata step must include :build-logic:compileTestKotlin",
                result.stderr,
            )

        with self.subTest(step="strict"):
            fixture = self._create_repo_fixture(writable_dirs=(".github",))
            workflow_path = fixture / ".github/workflows/refresh-verification-metadata.yml"
            content = workflow_path.read_text(encoding="utf-8")
            self.assertEqual(content.count(target), 2)
            first_idx = content.index(target)
            second_idx = content.index(target, first_idx + len(target))
            updated = content[:second_idx] + content[second_idx + len(target) :]
            workflow_path.write_text(updated, encoding="utf-8")

            result = self._run_guardrails(fixture)
            self.assertNotEqual(result.returncode, 0)
            self.assertIn(
                "strict re-verification step must include :build-logic:compileTestKotlin",
                result.stderr,
            )

        for rel_path in ("AGENTS.md", "docs/AUTO-PUBLISH.md"):
            with self.subTest(doc=rel_path, missing=":build-logic:compileTestKotlin"):
                fixture = self._create_repo_fixture()
                doc_path = fixture / rel_path
                content = doc_path.read_text(encoding="utf-8")
                idx = content.index("--write-verification-metadata")
                start = content.rfind("`", 0, idx)
                end = content.find("`", idx)
                cmd = content[start : end + 1]
                self.assertIn(" :build-logic:compileTestKotlin ", cmd)
                updated_cmd = cmd.replace(" :build-logic:compileTestKotlin ", " ", 1)
                doc_path.write_text(
                    content[:start] + updated_cmd + content[end + 1 :],
                    encoding="utf-8",
                )

                result = self._run_guardrails(fixture)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn(
                    f"{rel_path}: local --write-verification-metadata command must include :build-logic:compileTestKotlin",
                    result.stderr,
                )

    def test_fails_when_refresh_steps_omit_build_logic_compile_kotlin_or_uncached_strict_reverify(
        self,
    ) -> None:
        target = "            :build-logic:compileKotlin \\\n"

        with self.subTest(step="write"):
            fixture = self._create_repo_fixture(writable_dirs=(".github",))
            workflow_path = fixture / ".github/workflows/refresh-verification-metadata.yml"
            content = workflow_path.read_text(encoding="utf-8")
            self.assertEqual(content.count(target), 2)
            workflow_path.write_text(content.replace(target, "", 1), encoding="utf-8")

            result = self._run_guardrails(fixture)
            self.assertNotEqual(result.returncode, 0)
            self.assertIn(
                "write-verification-metadata step must include :build-logic:compileKotlin",
                result.stderr,
            )

        with self.subTest(step="strict"):
            fixture = self._create_repo_fixture(writable_dirs=(".github",))
            workflow_path = fixture / ".github/workflows/refresh-verification-metadata.yml"
            content = workflow_path.read_text(encoding="utf-8")
            self.assertEqual(content.count(target), 2)
            first_idx = content.index(target)
            second_idx = content.index(target, first_idx + len(target))
            updated = content[:second_idx] + content[second_idx + len(target) :]
            workflow_path.write_text(updated, encoding="utf-8")

            result = self._run_guardrails(fixture)
            self.assertNotEqual(result.returncode, 0)
            self.assertIn(
                "strict re-verification step must include :build-logic:compileKotlin",
                result.stderr,
            )

        with self.subTest(step="strict_no_build_cache"):
            fixture = self._create_repo_fixture(writable_dirs=(".github",))
            workflow_path = fixture / ".github/workflows/refresh-verification-metadata.yml"
            content = workflow_path.read_text(encoding="utf-8")
            strict_target = (
                "            --dependency-verification=strict \\\n"
                "            --no-build-cache \\\n"
            )
            strict_replacement = (
                "            --dependency-verification=strict \\\n"
                "            --build-cache \\\n"
            )
            self.assertEqual(content.count(strict_target), 1)
            workflow_path.write_text(
                content.replace(strict_target, strict_replacement, 1),
                encoding="utf-8",
            )

            result = self._run_guardrails(fixture)
            self.assertNotEqual(result.returncode, 0)
            self.assertIn(
                "strict re-verification command running :build-logic:compileKotlin must pass --no-build-cache",
                result.stderr,
            )

    def test_fails_when_docs_omit_build_logic_compile_kotlin_or_no_build_cache(self) -> None:
        for rel_path in ("AGENTS.md", "docs/AUTO-PUBLISH.md"):
            with self.subTest(doc=rel_path, missing=":build-logic:compileKotlin"):
                fixture = self._create_repo_fixture()
                doc_path = fixture / rel_path
                content = doc_path.read_text(encoding="utf-8")
                idx = content.index("--write-verification-metadata")
                start = content.rfind("`", 0, idx)
                end = content.find("`", idx)
                cmd = content[start : end + 1]
                self.assertIn(" :build-logic:compileKotlin ", cmd)
                updated_cmd = cmd.replace(" :build-logic:compileKotlin ", " ", 1)
                doc_path.write_text(
                    content[:start] + updated_cmd + content[end + 1 :],
                    encoding="utf-8",
                )

                result = self._run_guardrails(fixture)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn(
                    f"{rel_path}: local --write-verification-metadata command must include :build-logic:compileKotlin",
                    result.stderr,
                )

            with self.subTest(doc=rel_path, missing="--no-build-cache"):
                fixture = self._create_repo_fixture()
                doc_path = fixture / rel_path
                content = doc_path.read_text(encoding="utf-8")
                idx = content.index("--write-verification-metadata")
                start = content.rfind("`", 0, idx)
                end = content.find("`", idx)
                cmd = content[start : end + 1]
                self.assertIn(" --no-build-cache", cmd)
                updated_cmd = cmd.replace(" --no-build-cache", "", 1)
                doc_path.write_text(
                    content[:start] + updated_cmd + content[end + 1 :],
                    encoding="utf-8",
                )

                result = self._run_guardrails(fixture)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn(
                    f"{rel_path}: local --write-verification-metadata command must pass --no-build-cache",
                    result.stderr,
                )

    def test_fails_when_refresh_compute_job_omits_head_outputs(self) -> None:
        for case_name, target in (
            (
                "missing_outputs_block",
                "    outputs:\n"
                "      head_sha: ${{ steps.validate.outputs.head_sha }}\n"
                "      head_ref: ${{ steps.validate.outputs.head_ref }}\n",
            ),
            (
                "missing_head_sha",
                "      head_sha: ${{ steps.validate.outputs.head_sha }}\n",
            ),
            (
                "missing_head_ref",
                "      head_ref: ${{ steps.validate.outputs.head_ref }}\n",
            ),
        ):
            with self.subTest(case=case_name):
                fixture = self._create_repo_fixture(writable_dirs=(".github",))
                workflow_path = fixture / ".github/workflows/refresh-verification-metadata.yml"
                content = workflow_path.read_text(encoding="utf-8")
                self.assertIn(target, content)
                workflow_path.write_text(content.replace(target, "", 1), encoding="utf-8")

                result = self._run_guardrails(fixture)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn("job compute-refresh", result.stderr)
                self.assertIn(
                    "outputs must export head_sha and head_ref from steps.validate.outputs",
                    result.stderr,
                )

    def test_fails_when_refresh_commit_job_omits_head_sha_verification(self) -> None:
        for case_name, target, expected_err in (
            (
                "missing_head_sha_env",
                "          EXPECTED_HEAD_SHA: ${{ needs.compute-refresh.outputs.head_sha }}\n",
                "needs.compute-refresh.outputs.head_sha",
            ),
            (
                "missing_head_ref_env",
                "          EXPECTED_HEAD_REF: ${{ needs.compute-refresh.outputs.head_ref }}\n",
                "needs.compute-refresh.outputs.head_ref",
            ),
        ):
            with self.subTest(case=case_name):
                fixture = self._create_repo_fixture(writable_dirs=(".github",))
                workflow_path = fixture / ".github/workflows/refresh-verification-metadata.yml"
                content = workflow_path.read_text(encoding="utf-8")
                self.assertIn(target, content)
                workflow_path.write_text(content.replace(target, "", 1), encoding="utf-8")

                result = self._run_guardrails(fixture)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn("job commit-and-comment", result.stderr)
                self.assertIn(expected_err, result.stderr)

    def test_fails_when_publish_build_exports_any_job_output(self) -> None:
        for output_key, output_expr in (
            ("artifact_name", "${{ steps.apk.outputs.artifact_name }}"),
            ("apk_sha256", "${{ steps.apk.outputs.sha256 }}"),
            ("version_name", "${{ steps.version.outputs.name }}"),
        ):
            with self.subTest(output_key=output_key):
                fixture = self._create_repo_fixture(writable_dirs=(".github",))
                workflow_path = fixture / ".github/workflows/publish.yml"
                content = workflow_path.read_text(encoding="utf-8")
                target = (
                    "    timeout-minutes: 60\n"
                    "    permissions:\n"
                    "      contents: read\n"
                    "    steps:\n"
                )
                replacement = (
                    "    timeout-minutes: 60\n"
                    "    permissions:\n"
                    "      contents: read\n"
                    "    outputs:\n"
                    f"      {output_key}: {output_expr}\n"
                    "    steps:\n"
                )
                self.assertIn(target, content)
                workflow_path.write_text(content.replace(target, replacement, 1), encoding="utf-8")

                result = self._run_guardrails(fixture)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn("publish.yml (job build)", result.stderr)
                self.assertIn("must not export job outputs", result.stderr)
                self.assertIn(output_key, result.stderr)

    def test_fails_when_publish_release_download_uses_build_outputs(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=(".github",))
        workflow_path = fixture / ".github/workflows/publish.yml"
        content = workflow_path.read_text(encoding="utf-8")
        target = (
            "        with:\n"
            "          name: release-apk-${{ github.run_number }}\n"
            "          path: release-assets\n"
        )
        replacement = (
            "        with:\n"
            "          name: ${{ needs.build.outputs.artifact_name }}\n"
            "          path: release-assets\n"
        )
        self.assertIn(target, content)
        workflow_path.write_text(content.replace(target, replacement, 1), encoding="utf-8")

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("publish.yml (job release", result.stderr)
        self.assertIn("must not reference needs.build.outputs.", result.stderr)

    def test_fails_when_publish_release_step_references_build_outputs_in_env_run_or_if(self) -> None:
        cases = (
            (
                "env",
                "          VERSION_CODE: ${{ steps.metadata.outputs.version_code }}\n",
                "          VERSION_CODE: ${{ needs.build.outputs.version_code }}\n",
                "env.VERSION_CODE",
            ),
            (
                "run",
                '            echo "Automatic build of \\`main\\` at ${COMMIT_SHA}."\n',
                '            echo "Version: ${{ needs.build.outputs.version_name }}"\n',
                "run must not reference needs.build.outputs.",
            ),
            (
                "if",
                "      - name: Prepare GitHub Release notes\n"
                "        if: steps.release-guard.outputs.should_publish == 'true'\n",
                "      - name: Prepare GitHub Release notes\n"
                "        if: needs.build.outputs.has_native_symbols == 'true'\n",
                "if must not reference needs.build.outputs.",
            ),
        )
        for field_name, target, replacement, expected_msg in cases:
            with self.subTest(field=field_name):
                fixture = self._create_repo_fixture(writable_dirs=(".github",))
                workflow_path = fixture / ".github/workflows/publish.yml"
                content = workflow_path.read_text(encoding="utf-8")
                self.assertIn(target, content)
                workflow_path.write_text(content.replace(target, replacement, 1), encoding="utf-8")

                result = self._run_guardrails(fixture)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn("publish.yml (job release", result.stderr)
                self.assertIn("must not reference needs.build.outputs.", result.stderr)
                self.assertIn(expected_msg, result.stderr)

    def test_fails_when_publish_upload_and_download_artifact_names_mismatch(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=(".github",))
        workflow_path = fixture / ".github/workflows/publish.yml"
        content = workflow_path.read_text(encoding="utf-8")
        target = (
            "        with:\n"
            "          name: release-apk-${{ github.run_number }}\n"
            "          path: release-assets\n"
        )
        replacement = (
            "        with:\n"
            "          name: linkpoint-mismatched-apk-${{ github.run_number }}\n"
            "          path: release-assets\n"
        )
        self.assertIn(target, content)
        workflow_path.write_text(content.replace(target, replacement, 1), encoding="utf-8")

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("publish.yml (job release", result.stderr)
        self.assertIn("must match jobs.build release upload name", result.stderr)

    def test_fails_when_publish_release_download_omits_artifact_name(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=(".github",))
        workflow_path = fixture / ".github/workflows/publish.yml"
        content = workflow_path.read_text(encoding="utf-8")
        target = (
            "        with:\n"
            "          name: release-apk-${{ github.run_number }}\n"
            "          path: release-assets\n"
        )
        replacement = (
            "        with:\n"
            "          path: release-assets\n"
        )
        self.assertIn(target, content)
        workflow_path.write_text(content.replace(target, replacement, 1), encoding="utf-8")

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("publish.yml (job release", result.stderr)
        self.assertIn("actions/download-artifact must specify a non-empty name", result.stderr)

    def test_fails_when_publish_release_upload_embeds_run_attempt(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=(".github",))
        workflow_path = fixture / ".github/workflows/publish.yml"
        content = workflow_path.read_text(encoding="utf-8")
        target = (
            "        with:\n"
            "          name: release-apk-${{ github.run_number }}\n"
            "          path: dist/*\n"
        )
        replacement = (
            "        with:\n"
            "          name: release-apk-${{ github.run_number }}-${{ github.run_attempt }}\n"
            "          path: dist/*\n"
        )
        self.assertIn(target, content)
        workflow_path.write_text(content.replace(target, replacement, 1), encoding="utf-8")

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("publish.yml (job build", result.stderr)
        self.assertIn("release actions/upload-artifact name must not include github.run_attempt", result.stderr)

    def test_fails_when_publish_release_download_embeds_run_attempt(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=(".github",))
        workflow_path = fixture / ".github/workflows/publish.yml"
        content = workflow_path.read_text(encoding="utf-8")
        target = (
            "        with:\n"
            "          name: release-apk-${{ github.run_number }}\n"
            "          path: release-assets\n"
        )
        replacement = (
            "        with:\n"
            "          name: release-apk-${{ github.run_number }}-${{ github.run_attempt }}\n"
            "          path: release-assets\n"
        )
        self.assertIn(target, content)
        workflow_path.write_text(content.replace(target, replacement, 1), encoding="utf-8")

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("publish.yml (job release", result.stderr)
        self.assertIn("actions/download-artifact name must not include github.run_attempt", result.stderr)

    def test_fails_when_publish_release_upload_omits_overwrite_true(self) -> None:
        cases = (
            (
                "omitted",
                "          retention-days: 7\n"
                "          overwrite: true\n",
                "          retention-days: 7\n",
            ),
            (
                "false",
                "          retention-days: 7\n"
                "          overwrite: true\n",
                "          retention-days: 7\n"
                "          overwrite: false\n",
            ),
        )
        for case_name, target, replacement in cases:
            with self.subTest(case=case_name):
                fixture = self._create_repo_fixture(writable_dirs=(".github",))
                workflow_path = fixture / ".github/workflows/publish.yml"
                content = workflow_path.read_text(encoding="utf-8")
                self.assertIn(target, content)
                workflow_path.write_text(content.replace(target, replacement, 1), encoding="utf-8")

                result = self._run_guardrails(fixture)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn("publish.yml (job build", result.stderr)
                self.assertIn("release actions/upload-artifact must set overwrite: true", result.stderr)

    def test_fails_when_publish_release_create_omits_draft_flag(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=(".github",))
        workflow_path = fixture / ".github/workflows/publish.yml"
        content = workflow_path.read_text(encoding="utf-8")
        target = (
            '            gh release create "$RELEASE_TAG" \\\n'
            '              --draft \\\n'
        )
        replacement = '            gh release create "$RELEASE_TAG" \\\n'
        self.assertIn(target, content)
        workflow_path.write_text(content.replace(target, replacement, 1), encoding="utf-8")

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("publish.yml (job release)", result.stderr)
        self.assertIn("every gh release create invocation must pass --draft", result.stderr)

    def test_fails_when_publish_release_omits_draft_promotion(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=(".github",))
        workflow_path = fixture / ".github/workflows/publish.yml"
        content = workflow_path.read_text(encoding="utf-8")
        target = '            gh release edit "$RELEASE_TAG" --draft=false --latest="${IS_LATEST}"\n'
        replacement = '            gh release edit "$RELEASE_TAG" --latest="${IS_LATEST}"\n'
        self.assertIn(target, content)
        workflow_path.write_text(content.replace(target, replacement, 1), encoding="utf-8")

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("publish.yml (job release)", result.stderr)
        self.assertIn("must promote draft release via gh release edit --draft=false", result.stderr)

    def test_fails_when_publish_release_upload_omits_clobber(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=(".github",))
        workflow_path = fixture / ".github/workflows/publish.yml"
        content = workflow_path.read_text(encoding="utf-8")
        target = '            if gh release upload "$RELEASE_TAG" "${ASSETS[@]}" --clobber; then\n'
        replacement = '            if gh release upload "$RELEASE_TAG" "${ASSETS[@]}"; then\n'
        self.assertIn(target, content)
        workflow_path.write_text(content.replace(target, replacement, 1), encoding="utf-8")

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("publish.yml (job release)", result.stderr)
        self.assertIn("must upload release assets via gh release upload with --clobber", result.stderr)

    def test_fails_when_publish_release_declares_environment_or_secrets(self) -> None:
        cases = (
            (
                "production_release_env",
                "      group: publish-release-main\n"
                "      cancel-in-progress: false\n",
                "      group: publish-release-main\n"
                "      cancel-in-progress: false\n"
                "    environment: production-release\n",
                "must not declare environment",
            ),
            (
                "staging_env_mapping",
                "      group: publish-release-main\n"
                "      cancel-in-progress: false\n",
                "      group: publish-release-main\n"
                "      cancel-in-progress: false\n"
                "    environment:\n"
                "      name: staging\n",
                "must not declare environment",
            ),
            (
                "secret_in_env",
                "        id: release-guard\n"
                "        env:\n"
                "          GH_TOKEN: ${{ github.token }}\n",
                "        id: release-guard\n"
                "        env:\n"
                "          GH_TOKEN: ${{ secrets.RELEASE_PAT }}\n",
                "must not reference secrets.*",
            ),
            (
                "secret_in_run",
                "          set -euo pipefail\n"
                "          MAX_PLAY_VERSION_CODE=2100000000\n"
                "          VERSION_CODE=$((1000 + RUN_NUMBER))\n",
                "          set -euo pipefail\n"
                "          echo \"${{ secrets.RELEASE_KEY_ALIAS }}\"\n"
                "          MAX_PLAY_VERSION_CODE=2100000000\n"
                "          VERSION_CODE=$((1000 + RUN_NUMBER))\n",
                "must not reference secrets.*",
            ),
        )
        for case_name, target, replacement, expected_msg in cases:
            with self.subTest(case=case_name):
                fixture = self._create_repo_fixture(writable_dirs=(".github",))
                workflow_path = fixture / ".github/workflows/publish.yml"
                content = workflow_path.read_text(encoding="utf-8")
                self.assertIn(target, content)
                workflow_path.write_text(content.replace(target, replacement, 1), encoding="utf-8")

                result = self._run_guardrails(fixture)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn("publish.yml (job release", result.stderr)
                self.assertIn(expected_msg, result.stderr)

    def test_fails_when_publish_build_allows_cancel_in_progress(self) -> None:
        cases = (
            (
                "true",
                "    concurrency:\n"
                "      group: publish-build-${{ github.ref }}\n"
                "      cancel-in-progress: false\n",
                "    concurrency:\n"
                "      group: publish-build-${{ github.ref }}\n"
                "      cancel-in-progress: true\n",
            ),
            (
                "omitted",
                "    concurrency:\n"
                "      group: publish-build-${{ github.ref }}\n"
                "      cancel-in-progress: false\n",
                "    concurrency:\n"
                "      group: publish-build-${{ github.ref }}\n",
            ),
        )
        for case_name, target, replacement in cases:
            with self.subTest(case=case_name):
                fixture = self._create_repo_fixture(writable_dirs=(".github",))
                workflow_path = fixture / ".github/workflows/publish.yml"
                content = workflow_path.read_text(encoding="utf-8")
                self.assertIn(target, content)
                workflow_path.write_text(content.replace(target, replacement, 1), encoding="utf-8")

                result = self._run_guardrails(fixture)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn(
                    "publish.yml (job build): must set concurrency.cancel-in-progress: false",
                    result.stderr,
                )

    def test_fails_when_publish_verify_and_build_share_concurrency_group(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=(".github",))
        workflow_path = fixture / ".github/workflows/publish.yml"
        content = workflow_path.read_text(encoding="utf-8")
        target = "      group: publish-verify-${{ github.ref }}\n"
        replacement = "      group: publish-build-${{ github.ref }}\n"
        self.assertIn(target, content)
        workflow_path.write_text(content.replace(target, replacement, 1), encoding="utf-8")

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn(
            "publish.yml: jobs verify and build must use distinct concurrency.group values",
            result.stderr,
        )

    def test_fails_when_publish_verify_or_build_omits_concurrency_group(self) -> None:
        cases = (
            (
                "verify_omits_group",
                "    concurrency:\n"
                "      group: publish-verify-${{ github.ref }}\n"
                "      cancel-in-progress: false\n",
                "    concurrency:\n"
                "      cancel-in-progress: false\n",
                "publish.yml (job verify): must set a non-empty concurrency.group",
            ),
            (
                "verify_empty_group",
                "      group: publish-verify-${{ github.ref }}\n",
                '      group: "   "\n',
                "publish.yml (job verify): must set a non-empty concurrency.group",
            ),
            (
                "build_omits_group",
                "    concurrency:\n"
                "      group: publish-build-${{ github.ref }}\n"
                "      cancel-in-progress: false\n",
                "    concurrency:\n"
                "      cancel-in-progress: false\n",
                "publish.yml (job build): must set a non-empty concurrency.group",
            ),
            (
                "build_empty_group",
                "      group: publish-build-${{ github.ref }}\n",
                '      group: ""\n',
                "publish.yml (job build): must set a non-empty concurrency.group",
            ),
        )
        for case_name, target, replacement, expected_msg in cases:
            with self.subTest(case=case_name):
                fixture = self._create_repo_fixture(writable_dirs=(".github",))
                workflow_path = fixture / ".github/workflows/publish.yml"
                content = workflow_path.read_text(encoding="utf-8")
                self.assertIn(target, content)
                workflow_path.write_text(content.replace(target, replacement, 1), encoding="utf-8")

                result = self._run_guardrails(fixture)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn(expected_msg, result.stderr)

    def test_fails_when_publish_build_wear_violates_gating_or_artifact_alignment(self) -> None:
        cases = (
            (
                "wrong_environment",
                "  build-wear:\n"
                "    name: Build Wear OS Release APK\n"
                "    needs: [verify]\n"
                "    if: github.ref == 'refs/heads/main'\n"
                "    concurrency:\n"
                "      group: publish-build-wear-${{ github.ref }}\n"
                "      cancel-in-progress: false\n"
                "    environment: production-release\n",
                "  build-wear:\n"
                "    name: Build Wear OS Release APK\n"
                "    needs: [verify]\n"
                "    if: github.ref == 'refs/heads/main'\n"
                "    concurrency:\n"
                "      group: publish-build-wear-${{ github.ref }}\n"
                "      cancel-in-progress: false\n"
                "    environment: staging\n",
                "publish.yml (job build-wear): must target environment: production-release",
            ),
            (
                "shared_concurrency_group",
                "      group: publish-build-wear-${{ github.ref }}\n",
                "      group: publish-build-${{ github.ref }}\n",
                "publish.yml: jobs build and build-wear must use distinct concurrency.group values",
            ),
            (
                "missing_release_need",
                "    needs: [verify, build, build-wear]\n",
                "    needs: [verify, build]\n",
                "publish.yml (job release): must declare needs including build-wear",
            ),
            (
                "mismatched_wear_download_name",
                "        with:\n"
                "          name: release-wear-apk-${{ github.run_number }}\n"
                "          path: release-assets\n",
                "        with:\n"
                "          name: release-wear-wrong-${{ github.run_number }}\n"
                "          path: release-assets\n",
                "must match jobs.build release upload name or jobs.build-wear release upload name",
            ),
            (
                "missing_setup_android_sdk",
                "      - name: Set up Android SDK 37\n"
                "        id: android-sdk\n"
                "        uses: ./.github/actions/setup-android-sdk\n"
                "        with:\n"
                "          include-ndk: false\n"
                "\n"
                "      - name: Compute version for this publish\n",
                "      - name: Compute version for this publish\n",
                "publish.yml (job build-wear): must use ./.github/actions/setup-android-sdk",
            ),
        )
        for case_name, target, replacement, expected_msg in cases:
            with self.subTest(case=case_name):
                fixture = self._create_repo_fixture(writable_dirs=(".github",))
                workflow_path = fixture / ".github/workflows/publish.yml"
                content = workflow_path.read_text(encoding="utf-8")
                self.assertIn(target, content)
                workflow_path.write_text(content.replace(target, replacement, 1), encoding="utf-8")

                result = self._run_guardrails(fixture)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn(expected_msg, result.stderr)

    def test_fails_when_ci_concurrency_or_cache_pruning_or_late_wave_gating_or_publish_sha_regresses(self) -> None:
        fixture_ci = self._create_repo_fixture(writable_dirs=(".github",))
        ci_path = fixture_ci / ".github/workflows/ci.yml"
        ci_content = ci_path.read_text(encoding="utf-8")
        target_ci = "cancel-in-progress: ${{ github.event_name == 'pull_request' || github.event_name == 'merge_group' }}"
        self.assertIn(target_ci, ci_content)
        ci_path.write_text(ci_content.replace(target_ci, "cancel-in-progress: true", 1), encoding="utf-8")
        res_ci = self._run_guardrails(fixture_ci)
        self.assertNotEqual(res_ci.returncode, 0)
        self.assertIn("ci.yml: concurrency.cancel-in-progress", res_ci.stderr)

        fixture_ci_cancel_main = self._create_repo_fixture(writable_dirs=(".github",))
        ci_cancel_main_path = fixture_ci_cancel_main / ".github/workflows/ci.yml"
        ci_cancel_main_path.write_text(
            ci_content.replace(target_ci, "cancel-in-progress: ${{ github.event_name != 'workflow_dispatch' }}", 1),
            encoding="utf-8",
        )
        res_ci_cancel_main = self._run_guardrails(fixture_ci_cancel_main)
        self.assertNotEqual(res_ci_cancel_main.returncode, 0)
        self.assertIn("ci.yml: concurrency.cancel-in-progress", res_ci_cancel_main.stderr)

        fixture_ci_top_conc = self._create_repo_fixture(writable_dirs=(".github",))
        ci_top_conc_path = fixture_ci_top_conc / ".github/workflows/ci.yml"
        ci_top_conc_path.write_text(
            ci_content.replace(
                "jobs:\n",
                "concurrency:\n  group: ci-shared\n  cancel-in-progress: false\n\njobs:\n",
                1,
            ),
            encoding="utf-8",
        )
        res_ci_top_conc = self._run_guardrails(fixture_ci_top_conc)
        self.assertNotEqual(res_ci_top_conc.returncode, 0)
        self.assertIn("ci.yml: must not set top-level concurrency", res_ci_top_conc.stderr)

        for case_name, target_pub, replacement_pub, expected_pub_msg in (
            (
                "publish_top_level_missing",
                "concurrency:\n"
                "  group: publish-android-release-${{ github.ref }}\n"
                "  cancel-in-progress: false\n",
                "",
                "publish.yml: top-level concurrency.group must be",
            ),
            (
                "publish_top_level_cancels",
                "concurrency:\n"
                "  group: publish-android-release-${{ github.ref }}\n"
                "  cancel-in-progress: false\n",
                "concurrency:\n"
                "  group: publish-android-release-${{ github.ref }}\n"
                "  cancel-in-progress: true\n",
                "publish.yml: top-level concurrency.cancel-in-progress must be false",
            ),
            (
                "publish_verify_full_cancels",
                "    concurrency:\n"
                "      group: publish-verify-full-${{ github.ref }}\n"
                "      cancel-in-progress: false\n",
                "    concurrency:\n"
                "      group: publish-verify-full-${{ github.ref }}\n"
                "      cancel-in-progress: true\n",
                "publish.yml (job verify-full): must set concurrency.cancel-in-progress: false",
            ),
            (
                "publish_verify_cancels",
                "    concurrency:\n"
                "      group: publish-verify-${{ github.ref }}\n"
                "      cancel-in-progress: false\n",
                "    concurrency:\n"
                "      group: publish-verify-${{ github.ref }}\n"
                "      cancel-in-progress: true\n",
                "publish.yml (job verify): must set concurrency.cancel-in-progress: false",
            ),
        ):
            with self.subTest(case=case_name):
                fixture_pub = self._create_repo_fixture(writable_dirs=(".github",))
                pub_path = fixture_pub / ".github/workflows/publish.yml"
                pub_content = pub_path.read_text(encoding="utf-8")
                self.assertIn(target_pub, pub_content)
                pub_path.write_text(pub_content.replace(target_pub, replacement_pub, 1), encoding="utf-8")
                res_pub = self._run_guardrails(fixture_pub)
                self.assertNotEqual(res_pub.returncode, 0)
                self.assertIn(expected_pub_msg, res_pub.stderr)

        fixture_prune = self._create_repo_fixture(writable_dirs=(".github",))
        prune_path = fixture_prune / ".github/workflows/prune-actions-caches.yml"
        prune_content = prune_path.read_text(encoding="utf-8")
        self.assertIn("cancel-in-progress: false", prune_content)
        prune_path.write_text(
            prune_content.replace("cancel-in-progress: false", "cancel-in-progress: true", 1),
            encoding="utf-8",
        )
        res_prune = self._run_guardrails(fixture_prune)
        self.assertNotEqual(res_prune.returncode, 0)
        self.assertIn("prune-actions-caches.yml: must set a non-empty concurrency.group with cancel-in-progress: false", res_prune.stderr)

        fixture_guardrails_run_id = self._create_repo_fixture(writable_dirs=(".github",))
        ci_guardrails_path = fixture_guardrails_run_id / ".github/workflows/ci.yml"
        ci_guardrails_content = ci_guardrails_path.read_text(encoding="utf-8")
        target_guardrails_group = "group: ci-main-static-guardrails-${{ github.ref }}"
        self.assertIn(target_guardrails_group, ci_guardrails_content)
        ci_guardrails_path.write_text(
            ci_guardrails_content.replace(
                target_guardrails_group,
                "group: ci-main-static-guardrails-${{ github.run_id }}",
                1,
            ),
            encoding="utf-8",
        )
        res_guardrails_run_id = self._run_guardrails(fixture_guardrails_run_id)
        self.assertNotEqual(res_guardrails_run_id.returncode, 0)
        self.assertIn(
            "ci.yml (job main-static-guardrails): concurrency.group must be ref-scoped (github.ref, not github.run_id)",
            res_guardrails_run_id.stderr,
        )

        fixture_prune_unfiltered = self._create_repo_fixture(writable_dirs=(".github",))
        prune_unfiltered_path = fixture_prune_unfiltered / ".github/workflows/prune-actions-caches.yml"
        target_prune_if = "if: github.ref == 'refs/heads/main' && (github.event_name != 'workflow_run' || github.event.workflow_run.conclusion != 'cancelled')"
        self.assertIn(target_prune_if, prune_content)
        prune_unfiltered_path.write_text(
            prune_content.replace(target_prune_if, "if: github.ref == 'refs/heads/main'", 1),
            encoding="utf-8",
        )
        res_prune_unfiltered = self._run_guardrails(fixture_prune_unfiltered)
        self.assertNotEqual(res_prune_unfiltered.returncode, 0)
        self.assertIn(
            "prune-actions-caches.yml (job prune-superseded-caches): if must skip cancelled workflow_run completions on main",
            res_prune_unfiltered.stderr,
        )

        fixture_late = self._create_repo_fixture(writable_dirs=(".github",))
        reusable_path = fixture_late / ".github/workflows/reusable-verify.yml"
        reusable_content = reusable_path.read_text(encoding="utf-8")
        target_build_needs = "needs: [detect-changes, ci-helper-tests, core-and-mockgrid, android-spotless, lib-compile-debug, app-compile-debug, app-checks, lib-unit-tests, app-benchmark-dex-check, app-unit-tests, app-roborazzi, app-lint-debug, lib-lint-debug]"
        self.assertIn(target_build_needs, reusable_content)
        reusable_path.write_text(
            reusable_content.replace(
                target_build_needs,
                "needs: [detect-changes, app-compile-debug]",
                1,
            ),
            encoding="utf-8",
        )
        res_late = self._run_guardrails(fixture_late)
        self.assertNotEqual(res_late.returncode, 0)
        self.assertIn("must include fast-wave job app-unit-tests in needs for fail-fast stage gating", res_late.stderr)

        fixture_pub = self._create_repo_fixture(writable_dirs=(".github",))
        pub_path = fixture_pub / ".github/workflows/publish.yml"
        pub_content = pub_path.read_text(encoding="utf-8")
        target_ref = "          ref: ${{ needs.verify.outputs.target_sha }}\n"
        self.assertIn(target_ref, pub_content)
        pub_path.write_text(pub_content.replace(target_ref, "          ref: main\n", 1), encoding="utf-8")
        res_pub = self._run_guardrails(fixture_pub)
        self.assertNotEqual(res_pub.returncode, 0)
        self.assertIn("actions/checkout must check out ref: ${{ needs.verify.outputs.target_sha }}", res_pub.stderr)

    def test_fails_when_publish_slsa_head_parity_or_build_cache_key_regresses(self) -> None:
        cases = (
            (
                "verify_drops_head_parity",
                '          if [ "$TARGET_SHA" != "$HEAD_SHA" ]; then\n',
                '          if false; then\n',
                "publish.yml (job verify): must enforce fail-closed target_sha == github.sha parity for all verification modes",
            ),
            (
                "release_drops_slsa_parity",
                '          if [ "$TARGET_SHA" != "$HEAD_SHA" ]; then\n            echo "ERROR: Refusing SLSA attestation',
                '          if false; then\n            echo "ERROR: Refusing SLSA attestation',
                "publish.yml (job release): must enforce fail-closed target_sha == github.sha parity before actions/attest-build-provenance",
            ),
            (
                "build_reverts_cache_key_to_github_sha",
                "key: gradle-build-cache-v2-${{ runner.os }}-app-build-publish-${{ needs.verify.outputs.target_sha }}-${{ github.run_attempt }}",
                "key: gradle-build-cache-v2-${{ runner.os }}-app-build-publish-${{ github.sha }}-${{ github.run_attempt }}",
                "publish.yml (job build): build-cache-1 restore key must use ${{ needs.verify.outputs.target_sha }} instead of ${{ github.sha }}",
            ),
            (
                "build_wear_reverts_cache_key_to_github_sha",
                "key: gradle-build-cache-v2-${{ runner.os }}-wear-test-${{ needs.verify.outputs.target_sha }}-${{ github.run_attempt }}",
                "key: gradle-build-cache-v2-${{ runner.os }}-wear-test-${{ github.sha }}-${{ github.run_attempt }}",
                "publish.yml (job build-wear): build-cache-1 restore key must use ${{ needs.verify.outputs.target_sha }} instead of ${{ github.sha }}",
            ),
        )
        for case_name, target, replacement, expected_msg in cases:
            with self.subTest(case=case_name):
                fixture = self._create_repo_fixture(writable_dirs=(".github",))
                pub_path = fixture / ".github/workflows/publish.yml"
                content = pub_path.read_text(encoding="utf-8")
                self.assertIn(target, content, msg=f"Missing expected snippet for {case_name}")
                pub_path.write_text(content.replace(target, replacement, 1), encoding="utf-8")
                res = self._run_guardrails(fixture)
                self.assertNotEqual(res.returncode, 0, msg=f"Expected guardrail failure for {case_name}")
                self.assertIn(expected_msg, res.stderr)

    def test_fails_when_core_workflows_drop_scoped_label_concurrency_or_job_guards(self) -> None:
        cases = (
            (
                "ci_label_event",
                ".github/workflows/ci.yml",
                "types: [opened, synchronize, reopened, ready_for_review, closed]",
                "types: [opened, synchronize, reopened, ready_for_review, labeled, closed]",
                "ci.yml: pull_request must subscribe only to code/lifecycle events, not label events",
            ),
            (
                "ci_verify_label_skip",
                ".github/workflows/ci.yml",
                "&& !github.event.pull_request.merged)",
                "&& !github.event.pull_request.merged && !contains(github.event.pull_request.labels.*.name, 'duplicate-pr'))",
                "ci.yml (job verify): open non-draft code events must run required verification independently of labels",
            ),
            (
                "opensim_noop_concurrency",
                ".github/workflows/opensim-live.yml",
                "format('opensim-live-noop-{0}', github.run_id)",
                "format('opensim-live-shared-{0}', github.event.pull_request.number)",
                "opensim-live.yml: concurrency.group must route unrelated pull_request labeled/unlabeled events",
            ),
            (
                "opensim_caller_label_guard",
                ".github/workflows/opensim-live.yml",
                " && ((github.event.action != 'labeled' && github.event.action != 'unlabeled') || github.event.label.name == 'duplicate-pr' || github.event.label.name == 'run-opensim-benchmarks')",
                "",
                "opensim-live.yml (job opensim-live): if guard must skip unrelated pull_request labeled/unlabeled events while preserving duplicate-pr and run-opensim-benchmarks",
            ),
        )
        for case_name, rel_path, target, replacement, expected_msg in cases:
            with self.subTest(case=case_name):
                fixture = self._create_repo_fixture(writable_dirs=(".github",))
                wf_path = fixture / rel_path
                content = wf_path.read_text(encoding="utf-8")
                self.assertIn(target, content)
                wf_path.write_text(content.replace(target, replacement, 1), encoding="utf-8")

                result = self._run_guardrails(fixture)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn(expected_msg, result.stderr)

    def test_fails_when_scheduled_ci_or_publish_deferral_or_warm_caches_regresses(self) -> None:
        cases = (
            (
                "ci_drops_schedule",
                ".github/workflows/ci.yml",
                "  schedule:\n    # Coalesce post-merge main verification every 2 hours (offset from publish.yml at 0 */6 * * *).\n    - cron: '30 */2 * * *'\n",
                "",
                "ci.yml: must declare a schedule trigger with a non-empty cron expression",
            ),
            (
                "ci_requests_actions_write",
                ".github/workflows/ci.yml",
                "      contents: read\n      actions: read\n",
                "      contents: read\n      actions: write\n",
                "ci.yml (job scheduled-main-check): must not request write permissions",
            ),
            (
                "publish_drops_active_ci_deferral",
                ".github/workflows/publish.yml",
                'write_summary "Deferred (ci.yml active)"',
                'write_summary "Proceeding (duplicate)"',
                "publish.yml (job check-changes): must defer cleanly when a non-cancelled ci.yml run for HEAD_SHA is queued or in_progress",
            ),
            (
                "warm_caches_reverts_to_3_day_cron",
                ".github/workflows/warm-lint-caches.yml",
                "    - cron: '45 1-23/4 * * *'",
                "    - cron: '0 3 */3 * *'",
                "warm-lint-caches.yml: must declare a 4-hour schedule cron and workflow_dispatch",
            ),
            (
                "warm_caches_enables_writable_setup_gradle",
                ".github/workflows/warm-lint-caches.yml",
                "          cache-read-only: true\n          gradle-home-cache-excludes: caches/build-cache-1",
                "          cache-read-only: false\n          gradle-home-cache-excludes: caches/build-cache-1",
                "warm-lint-caches.yml (job warm-app-debug): setup-gradle must be read-only (cache-read-only: true)",
            ),
            (
                "warm_caches_drops_force_refresh_save_key_suffix",
                ".github/workflows/warm-lint-caches.yml",
                "key: gradle-build-cache-v2-${{ runner.os }}-lib-debug-${{ github.sha }}-${{ github.run_attempt }}${{ inputs.force_refresh == true && format('-{0}', github.run_id) || '' }}",
                "key: gradle-build-cache-v2-${{ runner.os }}-lib-debug-${{ github.sha }}-${{ github.run_attempt }}",
                "warm-lint-caches.yml (job warm-lib-debug): build cache save key must target lib-debug with force_refresh run-ID suffix",
            ),
        )
        for case_name, rel_path, target, replacement, expected_msg in cases:
            with self.subTest(case=case_name):
                fixture = self._create_repo_fixture(writable_dirs=(".github",))
                wf_path = fixture / rel_path
                content = wf_path.read_text(encoding="utf-8")
                self.assertIn(target, content, msg=f"Missing expected snippet for {case_name}")
                wf_path.write_text(content.replace(target, replacement, 1), encoding="utf-8")

                result = self._run_guardrails(fixture, "--docs-only")
                self.assertNotEqual(result.returncode, 0, msg=f"Expected guardrail failure for {case_name}")
                self.assertIn(expected_msg, result.stderr)

    def test_fails_when_actions_cache_pins_diverge(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=(".github",))
        action_path = fixture / ".github/actions/setup-android-sdk/action.yml"
        content = action_path.read_text(encoding="utf-8")
        target = "uses: actions/cache/restore@55cc8345863c7cc4c66a329aec7e433d2d1c52a9 # v6.1.0"
        replacement = "uses: actions/cache/restore@caa296126883cff596d87d8935842f9db880ef25 # v5.1.0"
        self.assertIn(target, content)
        action_path.write_text(content.replace(target, replacement, 1), encoding="utf-8")

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("all actions/cache* references must pin one uniform commit SHA", result.stderr)
        self.assertIn("caa296126883cff596d87d8935842f9db880ef25", result.stderr)

    def test_fails_when_setup_android_sdk_uses_unexpected_cache_key(self) -> None:
        for case_name, target_key, bad_key in (
            (
                "stale_full_cache_key",
                "key: android-sdk-linux-37.0-37.0.0-ndk-28.2.13676358-cmake-3.22.1-v3",
                "key: android-sdk-linux-37.0-37.0.0-ndk-28.2.13676358-cmake-3.22.1-v2",
            ),
            (
                "stale_slim_cache_key",
                "key: android-sdk-linux-37.0-37.0.0-v3",
                "key: android-sdk-linux-37.0-37.0.0-v2",
            ),
        ):
            with self.subTest(case=case_name):
                fixture = self._create_repo_fixture(writable_dirs=(".github",))
                action_path = fixture / ".github/actions/setup-android-sdk/action.yml"
                content = action_path.read_text(encoding="utf-8")
                self.assertIn(target_key, content)
                action_path.write_text(content.replace(target_key, bad_key, 1), encoding="utf-8")

                result = self._run_guardrails(fixture)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn("Android SDK 37 cache key must be one of", result.stderr)
                self.assertIn(bad_key.removeprefix("key: "), result.stderr)

    def test_fails_when_setup_android_sdk_omits_expected_cache_key(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=(".github",))
        action_path = fixture / ".github/actions/setup-android-sdk/action.yml"
        content = action_path.read_text(encoding="utf-8")
        slim_step = (
            "    - name: Restore Android SDK platform 37.0, build-tools 37.0.0, and licenses\n"
            "      id: restore-android-sdk-slim\n"
            "      if: ${{ inputs.include-ndk == 'false' }}\n"
            "      uses: actions/cache/restore@55cc8345863c7cc4c66a329aec7e433d2d1c52a9 # v6.1.0\n"
            "      with:\n"
            "        path: |\n"
            "          ${{ steps.locate-android-sdk.outputs.cache_dir }}/platforms/android-37.0\n"
            "          ${{ steps.locate-android-sdk.outputs.cache_dir }}/build-tools/37.0.0\n"
            "          ${{ steps.locate-android-sdk.outputs.cache_dir }}/licenses\n"
            "        key: android-sdk-linux-37.0-37.0.0-v3\n\n"
        )
        self.assertIn(slim_step, content)
        action_path.write_text(content.replace(slim_step, "", 1), encoding="utf-8")

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("missing expected Android SDK 37 cache key(s)", result.stderr)
        self.assertIn("android-sdk-linux-37.0-37.0.0-v3", result.stderr)

    def test_fails_when_main_protection_enables_pull_request_review_flags(self) -> None:
        for flag in (
            "dismiss_stale_reviews_on_push",
            "required_review_thread_resolution",
        ):
            with self.subTest(flag=flag):
                fixture = self._create_repo_fixture(writable_dirs=(".github",))
                ruleset_path = fixture / ".github/rulesets/main-protection.json"
                content = ruleset_path.read_text(encoding="utf-8")
                target = f'"{flag}": false'
                replacement = f'"{flag}": true'
                self.assertIn(target, content)
                ruleset_path.write_text(content.replace(target, replacement, 1), encoding="utf-8")

                result = self._run_guardrails(fixture)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn(f"main-protection.json: pull_request.{flag} must be false", result.stderr)


    def test_fails_when_codeowners_is_missing(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=(".github",))
        (fixture / ".github/CODEOWNERS").unlink()

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("required file .github/CODEOWNERS is missing", result.stderr)


    def test_fails_when_codeowners_ownerless_exclusions_drift_or_misorder(self) -> None:
        fixture_order = self._create_repo_fixture(writable_dirs=(".github",))
        co_order = fixture_order / ".github/CODEOWNERS"
        co_order_text = co_order.read_text(encoding="utf-8")
        target_owned = "**/*Rlva*.kt @Kaleaon\n"
        self.assertIn(target_owned, co_order_text)
        co_order.write_text(
            co_order_text.replace(target_owned, "", 1) + target_owned,
            encoding="utf-8",
        )
        res_order = self._run_guardrails(fixture_order)
        self.assertNotEqual(res_order.returncode, 0)
        self.assertIn(
            'owned pattern "**/*Rlva*.kt" must not appear after ownerless exclusion override(s)',
            res_order.stderr,
        )

        fixture_dup = self._create_repo_fixture(writable_dirs=(".github",))
        co_dup = fixture_dup / ".github/CODEOWNERS"
        co_dup.write_text(
            co_dup.read_text(encoding="utf-8").replace(
                target_owned, target_owned + target_owned, 1
            ),
            encoding="utf-8",
        )
        res_dup = self._run_guardrails(fixture_dup)
        self.assertNotEqual(res_dup.returncode, 0)
        self.assertIn('duplicate pattern "**/*Rlva*.kt"', res_dup.stderr)


    def test_fails_when_audit_open_prs_default_merge_method_mismatches_ruleset(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=("tools/ci",))
        audit_path = fixture / "tools/ci/audit_open_prs.py"
        content = audit_path.read_text(encoding="utf-8")
        target = 'DEFAULT_MERGE_METHOD = "MERGE"'
        replacement = 'DEFAULT_MERGE_METHOD = "SQUASH"'
        self.assertIn(target, content)
        audit_path.write_text(content.replace(target, replacement, 1), encoding="utf-8")

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn(
            "audit_open_prs.py: DEFAULT_MERGE_METHOD must match main-protection.json merge_queue.merge_method ('MERGE'), got 'SQUASH'",
            result.stderr,
        )


    def test_fails_when_main_ruleset_enables_review_thread_resolution(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=(".github",))
        ruleset_path = fixture / ".github/rulesets/main-protection.json"
        content = ruleset_path.read_text(encoding="utf-8")
        target = '"required_review_thread_resolution": false'
        self.assertIn(target, content)
        ruleset_path.write_text(
            content.replace(target, '"required_review_thread_resolution": true', 1),
            encoding="utf-8",
        )

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("pull_request.required_review_thread_resolution must be false", result.stderr)

    def test_fails_when_main_ruleset_enables_dismiss_stale_reviews(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=(".github",))
        ruleset_path = fixture / ".github/rulesets/main-protection.json"
        content = ruleset_path.read_text(encoding="utf-8")
        target = '"dismiss_stale_reviews_on_push": false'
        self.assertIn(target, content)
        ruleset_path.write_text(
            content.replace(target, '"dismiss_stale_reviews_on_push": true', 1),
            encoding="utf-8",
        )

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("pull_request.dismiss_stale_reviews_on_push must be false", result.stderr)

    def test_fails_when_shared_branches_ruleset_includes_deletion_or_pull_request(self) -> None:
        for forbidden_rule in ("deletion", "pull_request"):
            with self.subTest(forbidden_rule=forbidden_rule):
                fixture = self._create_repo_fixture(writable_dirs=(".github",))
                ruleset_path = fixture / ".github/rulesets/shared-branches-protection.json"
                content = ruleset_path.read_text(encoding="utf-8")
                target = '    {\n      "type": "non_fast_forward"\n    }'
                replacement = (
                    '    {\n      "type": "non_fast_forward"\n    },\n'
                    f'    {{\n      "type": "{forbidden_rule}"\n    }}'
                )
                self.assertIn(target, content)
                ruleset_path.write_text(content.replace(target, replacement, 1), encoding="utf-8")

                result = self._run_guardrails(fixture)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn(
                    f'shared-branches-protection.json: must exclude rule "{forbidden_rule}"',
                    result.stderr,
                )

    def test_fails_when_shared_branches_ruleset_omits_non_fast_forward(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=(".github",))
        ruleset_path = fixture / ".github/rulesets/shared-branches-protection.json"
        content = ruleset_path.read_text(encoding="utf-8")
        target = '    {\n      "type": "non_fast_forward"\n    }'
        self.assertIn(target, content)
        ruleset_path.write_text(content.replace(target, "", 1), encoding="utf-8")

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn(
            'shared-branches-protection.json: missing required rule "non_fast_forward"',
            result.stderr,
        )

    def test_fails_when_sync_branches_ruleset_omits_required_ref(self) -> None:
        for required_ref in ("refs/heads/import-build", "refs/heads/tests-only"):
            with self.subTest(required_ref=required_ref):
                fixture = self._create_repo_fixture(writable_dirs=(".github",))
                ruleset_path = fixture / ".github/rulesets/sync-branches-protection.json"
                data = json.loads(ruleset_path.read_text(encoding="utf-8"))
                data["conditions"]["ref_name"]["include"] = [
                    ref for ref in data["conditions"]["ref_name"]["include"] if ref != required_ref
                ]
                ruleset_path.write_text(json.dumps(data, indent=2) + "\n", encoding="utf-8")

                result = self._run_guardrails(fixture)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn(
                    f'sync-branches-protection.json: ref_name.include missing "{required_ref}"',
                    result.stderr,
                )

    def test_fails_when_sync_branches_ruleset_omits_required_rule(self) -> None:
        for required_rule in ("deletion", "non_fast_forward"):
            with self.subTest(required_rule=required_rule):
                fixture = self._create_repo_fixture(writable_dirs=(".github",))
                ruleset_path = fixture / ".github/rulesets/sync-branches-protection.json"
                data = json.loads(ruleset_path.read_text(encoding="utf-8"))
                data["rules"] = [
                    rule for rule in data["rules"] if rule.get("type") != required_rule
                ]
                ruleset_path.write_text(json.dumps(data, indent=2) + "\n", encoding="utf-8")

                result = self._run_guardrails(fixture)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn(
                    f'sync-branches-protection.json: missing required rule "{required_rule}"',
                    result.stderr,
                )

    def test_fails_when_sync_branches_ruleset_has_non_empty_bypass_actors(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=(".github",))
        ruleset_path = fixture / ".github/rulesets/sync-branches-protection.json"
        data = json.loads(ruleset_path.read_text(encoding="utf-8"))
        data["bypass_actors"] = [
            {"actor_id": 5, "actor_type": "RepositoryRole", "bypass_mode": "always"}
        ]
        ruleset_path.write_text(json.dumps(data, indent=2) + "\n", encoding="utf-8")

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn(
            "sync-branches-protection.json: bypass_actors must be empty",
            result.stderr,
        )

    def test_fails_when_sync_branches_ruleset_includes_pull_request(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=(".github",))
        ruleset_path = fixture / ".github/rulesets/sync-branches-protection.json"
        data = json.loads(ruleset_path.read_text(encoding="utf-8"))
        data["rules"].append({"type": "pull_request"})
        ruleset_path.write_text(json.dumps(data, indent=2) + "\n", encoding="utf-8")

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn(
            'sync-branches-protection.json: must exclude rule "pull_request"',
            result.stderr,
        )

    def test_fails_when_prune_script_omits_sync_branch_from_base_protected(self) -> None:
        for branch_name in ("import-build", "tests-only"):
            with self.subTest(branch_name=branch_name):
                fixture = self._create_repo_fixture(writable_dirs=("tools/ci",))
                prune_path = fixture / "tools/ci/prune_merged_branches.py"
                content = prune_path.read_text(encoding="utf-8")
                target = f'        "{branch_name}",\n'
                self.assertIn(target, content)
                prune_path.write_text(content.replace(target, "", 1), encoding="utf-8")

                result = self._run_guardrails(fixture)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn(
                    f'tools/ci/prune_merged_branches.py: BASE_PROTECTED_BRANCHES missing "{branch_name}"',
                    result.stderr,
                )

    def test_fails_when_second_workflow_publishes_sync_branches(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=(".github",))
        extra_wf = fixture / ".github/workflows/duplicate-sync.yml"
        extra_wf.write_text(
            "name: Duplicate Sync\n"
            "on:\n"
            "  workflow_dispatch:\n"
            "permissions:\n"
            "  contents: write\n"
            "jobs:\n"
            "  dup:\n"
            "    runs-on: ubuntu-latest\n"
            "    steps:\n"
            "      - name: Push import-build\n"
            "        run: git push origin HEAD:refs/heads/import-build\n",
            encoding="utf-8",
        )

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn(
            "sync-branches workflow guardrail: multiple workflows publish import-build/tests-only",
            result.stderr,
        )

    def test_fails_when_workflow_force_pushes_sync_branches(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=(".github",))
        sync_wf = fixture / ".github/workflows/sync-branches.yml"
        content = sync_wf.read_text(encoding="utf-8")
        sync_wf.write_text(
            content + "\n      - name: Bad force push\n        run: git push --force origin HEAD:refs/heads/tests-only\n",
            encoding="utf-8",
        )

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn(
            "sync-branches workflow guardrail: .github/workflows/sync-branches.yml must not use git push --force on import-build or tests-only",
            result.stderr,
        )

    def test_fails_when_sync_branches_workflow_enables_cancel_in_progress(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=(".github",))
        sync_wf = fixture / ".github/workflows/sync-branches.yml"
        content = sync_wf.read_text(encoding="utf-8")
        target = "  cancel-in-progress: false"
        self.assertIn(target, content)
        sync_wf.write_text(
            content.replace(target, "  cancel-in-progress: true", 1),
            encoding="utf-8",
        )

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn(
            "sync-branches workflow guardrail: .github/workflows/sync-branches.yml must set concurrency.cancel-in-progress: false",
            result.stderr,
        )

    def test_fails_when_sync_branches_workflow_omits_cancel_in_progress(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=(".github",))
        sync_wf = fixture / ".github/workflows/sync-branches.yml"
        content = sync_wf.read_text(encoding="utf-8")
        target = "  cancel-in-progress: false\n"
        self.assertIn(target, content)
        sync_wf.write_text(content.replace(target, "", 1), encoding="utf-8")

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn(
            "sync-branches workflow guardrail: .github/workflows/sync-branches.yml must set concurrency.cancel-in-progress: false",
            result.stderr,
        )

    def test_fails_when_sync_branches_workflow_has_empty_concurrency_group(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=(".github",))
        sync_wf = fixture / ".github/workflows/sync-branches.yml"
        content = sync_wf.read_text(encoding="utf-8")
        target = "  group: sync-branches-${{ github.workflow }}"
        self.assertIn(target, content)
        sync_wf.write_text(content.replace(target, '  group: ""', 1), encoding="utf-8")

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn(
            "sync-branches workflow guardrail: .github/workflows/sync-branches.yml must set a non-empty concurrency.group",
            result.stderr,
        )

    def test_fails_when_coderabbit_disables_request_changes_workflow(self) -> None:
        fixture = self._create_repo_fixture()
        config_path = fixture / ".coderabbit.yaml"
        content = config_path.read_text(encoding="utf-8")
        target = "  request_changes_workflow: true"
        self.assertIn(target, content)
        config_path.write_text(
            content.replace(target, "  request_changes_workflow: false", 1),
            encoding="utf-8",
        )

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn(".coderabbit.yaml: reviews.request_changes_workflow must be true", result.stderr)

    def test_fails_when_pre_push_omits_ancestry_check(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=(".githooks",))
        hook_path = fixture / ".githooks/pre-push"
        content = hook_path.read_text(encoding="utf-8")
        target = "git merge-base --is-ancestor"
        self.assertIn(target, content)
        hook_path.write_text(content.replace(target, "true", 1), encoding="utf-8")

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn(
            ".githooks/pre-push: must enforce non-fast-forward ancestry checks with git merge-base --is-ancestor",
            result.stderr,
        )

    def test_fails_when_main_protection_omits_merge_queue_rule(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=(".github",))
        ruleset_path = fixture / ".github/rulesets/main-protection.json"
        ruleset = json.loads(ruleset_path.read_text(encoding="utf-8"))
        ruleset["rules"] = [rule for rule in ruleset["rules"] if rule.get("type") != "merge_queue"]
        ruleset_path.write_text(json.dumps(ruleset, indent=2) + "\n", encoding="utf-8")

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn('main-protection.json: missing required rule "merge_queue"', result.stderr)

    def test_fails_when_merge_queue_parameters_mismatch(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=(".github",))
        ruleset_path = fixture / ".github/rulesets/main-protection.json"
        ruleset = json.loads(ruleset_path.read_text(encoding="utf-8"))
        for rule in ruleset["rules"]:
            if rule.get("type") == "merge_queue":
                rule["parameters"]["grouping_strategy"] = "HEADGREEN"
                rule["parameters"]["merge_method"] = "SQUASH"
                rule["parameters"]["check_response_timeout_minutes"] = 30
        ruleset_path.write_text(json.dumps(ruleset, indent=2) + "\n", encoding="utf-8")

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("merge_queue.grouping_strategy", result.stderr)
        self.assertIn("merge_queue.merge_method", result.stderr)
        self.assertIn("merge_queue.check_response_timeout_minutes", result.stderr)

    def test_fails_when_merge_queue_timeout_is_below_workflow_critical_path(self) -> None:
        for bad_timeout in (60, 149):
            with self.subTest(timeout=bad_timeout):
                fixture = self._create_repo_fixture(writable_dirs=(".github",))
                ruleset_path = fixture / ".github/rulesets/main-protection.json"
                ruleset = json.loads(ruleset_path.read_text(encoding="utf-8"))
                for rule in ruleset["rules"]:
                    if rule.get("type") == "merge_queue":
                        rule["parameters"]["check_response_timeout_minutes"] = bad_timeout
                ruleset_path.write_text(json.dumps(ruleset, indent=2) + "\n", encoding="utf-8")

                result = self._run_guardrails(fixture)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn(
                    f"main-protection.json: merge_queue.check_response_timeout_minutes ({bad_timeout}) must be >= required merge_group critical-path timeout (150m",
                    result.stderr,
                )

    def test_fails_when_merge_queue_timeout_is_outside_github_range(self) -> None:
        for invalid_timeout in (0, 361, "150"):
            with self.subTest(timeout=invalid_timeout):
                fixture = self._create_repo_fixture(writable_dirs=(".github",))
                ruleset_path = fixture / ".github/rulesets/main-protection.json"
                ruleset = json.loads(ruleset_path.read_text(encoding="utf-8"))
                for rule in ruleset["rules"]:
                    if rule.get("type") == "merge_queue":
                        rule["parameters"]["check_response_timeout_minutes"] = invalid_timeout
                ruleset_path.write_text(json.dumps(ruleset, indent=2) + "\n", encoding="utf-8")

                result = self._run_guardrails(fixture)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn(
                    "main-protection.json: merge_queue.check_response_timeout_minutes must be an integer between 1 and 360",
                    result.stderr,
                )

    def test_passes_when_merge_queue_timeout_equals_workflow_critical_path(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=(".github",))
        ruleset_path = fixture / ".github/rulesets/main-protection.json"
        ruleset = json.loads(ruleset_path.read_text(encoding="utf-8"))
        for rule in ruleset["rules"]:
            if rule.get("type") == "merge_queue":
                rule["parameters"]["check_response_timeout_minutes"] = 150
        ruleset_path.write_text(json.dumps(ruleset, indent=2) + "\n", encoding="utf-8")

        result = self._run_guardrails(fixture)
        self.assertEqual(result.returncode, 0, msg=result.stderr)

    def test_fails_when_reusable_verify_job_timeout_exceeds_merge_queue_timeout(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=(".github",))
        workflow_path = fixture / ".github/workflows/reusable-verify.yml"
        content = workflow_path.read_text(encoding="utf-8")
        target = "    name: Android App Macrobenchmarks\n    needs: [detect-changes, ci-helper-tests, core-and-mockgrid, android-spotless, lib-compile-debug, app-compile-debug, app-checks, lib-unit-tests, app-benchmark-dex-check, app-unit-tests, app-roborazzi, app-lint-debug, lib-lint-debug]\n"
        self.assertIn(target, content)
        marker = content.index(target)
        timeout_snippet = "    timeout-minutes: 65\n"
        timeout_pos = content.index(timeout_snippet, marker)
        updated = (
            content[:timeout_pos]
            + "    timeout-minutes: 115\n"
            + content[timeout_pos + len(timeout_snippet) :]
        )
        workflow_path.write_text(updated, encoding="utf-8")

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn(
            "main-protection.json: merge_queue.check_response_timeout_minutes (150) must be >= required merge_group critical-path timeout (200m",
            result.stderr,
        )

    def test_fails_when_opensim_live_merge_group_timeout_exceeds_merge_queue_timeout(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=(".github",))
        workflow_path = fixture / ".github/workflows/reusable-opensim-live.yml"
        content = workflow_path.read_text(encoding="utf-8")
        target = "timeout-minutes: ${{ (github.event_name == 'workflow_dispatch' && inputs.big_oar) && 140 || 60 }}"
        self.assertIn(target, content)
        workflow_path.write_text(
            content.replace(
                target,
                "timeout-minutes: ${{ (github.event_name == 'workflow_dispatch' && inputs.big_oar) && 140 || 160 }}",
                1,
            ),
            encoding="utf-8",
        )

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn(
            "main-protection.json: merge_queue.check_response_timeout_minutes (150) must be >= required merge_group critical-path timeout (160m",
            result.stderr,
        )

    def test_fails_when_android_manifest_has_duplicate_attributes(self) -> None:
        fixture = self._create_repo_fixture()
        manifest_path = fixture / "app/src/main/AndroidManifest.xml"
        content = manifest_path.read_text(encoding="utf-8")
        target = '        android:enableOnBackInvokedCallback="true"\n'
        replacement = (
            '        android:enableOnBackInvokedCallback="true"\n'
            '        android:enableOnBackInvokedCallback="true"\n'
        )
        self.assertIn(target, content)
        manifest_path.write_text(content.replace(target, replacement, 1), encoding="utf-8")

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("app/src/main/AndroidManifest.xml is not well-formed XML", result.stderr)
        self.assertIn("duplicate attribute", result.stderr)

    def test_fails_when_android_manifest_is_missing(self) -> None:
        fixture = self._create_repo_fixture()
        (fixture / "app/src/main/AndroidManifest.xml").unlink()

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("required file 'app/src/main/AndroidManifest.xml' is missing", result.stderr)

    def test_fails_when_new_test_reads_kt_source_via_read_text(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=("app/src/test/kotlin",))
        new_test = fixture / "app/src/test/kotlin/app/linkpoint/viewer/ui/NewBrittleSourceTest.kt"
        new_test.write_text(
            'package app.linkpoint.viewer.ui\n'
            'import java.io.File\n'
            'class NewBrittleSourceTest {\n'
            '    fun check() { File("src/main/kotlin/app/linkpoint/viewer/ui/WorldScreen.kt").readText() }\n'
            '}\n',
            encoding="utf-8",
        )

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("unlisted .kt source-scraping test", result.stderr)
        self.assertIn("NewBrittleSourceTest.kt", result.stderr)
        self.assertIn("CoreScreensComposeRobolectricTest.kt", result.stderr)

    def test_fails_when_new_core_test_reads_kt_source_via_read_text(self) -> None:
        # The source-scraping ratchet covers every module test source set,
        # not just app/src/test: an unlisted core scraper must be rejected.
        fixture = self._create_repo_fixture()
        new_test = (
            fixture
            / "core/src/test/kotlin/app/linkpoint/core/NewBrittleCoreSourceTest.kt"
        )
        new_test.parent.mkdir(parents=True, exist_ok=True)
        new_test.write_text(
            "package app.linkpoint.core\n"
            "import java.io.File\n"
            "class NewBrittleCoreSourceTest {\n"
            '    fun check() { File("src/main/kotlin/app/linkpoint/core/ViewerSession.kt").readText() }\n'
            "}\n",
            encoding="utf-8",
        )

        result = subprocess.run(
            [
                str(fixture / "tools/ci/check_source_scraping_tests.py"),
                "--repo-root",
                str(fixture),
            ],
            cwd=fixture,
            capture_output=True,
            text=True,
            check=False,
        )
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("unlisted .kt source-scraping test", result.stderr)
        self.assertIn("NewBrittleCoreSourceTest.kt", result.stderr)

    def test_fails_when_new_macrobenchmark_test_reads_kt_source_via_read_text(self) -> None:
        # The source-scraping ratchet also covers macrobenchmark/src/main/kotlin.
        fixture = self._create_repo_fixture()
        new_test = (
            fixture
            / "macrobenchmark/src/main/kotlin/app/linkpoint/macrobenchmark/NewBrittleMacrobenchmarkSourceTest.kt"
        )
        new_test.parent.mkdir(parents=True, exist_ok=True)
        new_test.write_text(
            "package app.linkpoint.macrobenchmark\n"
            "import java.io.File\n"
            "class NewBrittleMacrobenchmarkSourceTest {\n"
            '    fun check() { File("app/src/main/kotlin/app/linkpoint/viewer/ui/WorldScreen.kt").readText() }\n'
            "}\n",
            encoding="utf-8",
        )

        result = subprocess.run(
            [
                str(fixture / "tools/ci/check_source_scraping_tests.py"),
                "--repo-root",
                str(fixture),
            ],
            cwd=fixture,
            capture_output=True,
            text=True,
            check=False,
        )
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("unlisted .kt source-scraping test", result.stderr)
        self.assertIn("NewBrittleMacrobenchmarkSourceTest.kt", result.stderr)

    def test_fails_when_new_test_reads_kt_source_via_read_lines(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=("app/src/test/kotlin",))
        new_test = fixture / "app/src/test/kotlin/app/linkpoint/viewer/ui/NewReadLinesSourceTest.kt"
        new_test.write_text(
            'package app.linkpoint.viewer.ui\n'
            'import java.io.File\n'
            'class NewReadLinesSourceTest {\n'
            '    fun check() { File("src/main/kotlin/app/linkpoint/viewer/ui/Root.kt").readLines() }\n'
            '}\n',
            encoding="utf-8",
        )

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("unlisted .kt source-scraping test", result.stderr)
        self.assertIn("NewReadLinesSourceTest.kt", result.stderr)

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

    def test_passes_when_allowlisted_test_exceeds_former_scraping_ceiling(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=("app/src/test/kotlin", "tools/ci"))
        rel_path = "app/src/test/kotlin/app/linkpoint/viewer/ui/SyntheticAllowlistedScraperTest.kt"
        self._register_synthetic_app_test_timing(
            fixture, "app/linkpoint/viewer/ui/SyntheticAllowlistedScraperTest"
        )
        self._register_synthetic_stranded_app_test(fixture, rel_path)
        allowlist = fixture / "tools/ci/source_scraping_test_allowlist.txt"
        allowlist.write_text(
            allowlist.read_text(encoding="utf-8") + f"{rel_path} 2\n",
            encoding="utf-8",
        )
        target_test = fixture / rel_path
        target_test.parent.mkdir(parents=True, exist_ok=True)
        target_test.write_text(
            'package app.linkpoint.viewer.ui\n'
            'import java.io.File\n'
            'class SyntheticAllowlistedScraperTest {\n'
            '    fun check() {\n'
            '        val src = File("src/main/kotlin/app/linkpoint/viewer/ui/WorldScreen.kt").readText()\n'
            '        src.contains("WorldScreen")\n'
            '    }\n'
            '    // Extra scraping check\n'
            '    fun extra() { "".contains("x") }\n'
            '}\n',
            encoding="utf-8",
        )

        result = self._run_guardrails(fixture)
        self.assertEqual(result.returncode, 0, msg=result.stderr)

    def test_passes_when_allowlisted_test_no_longer_reads_kt_source(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=("app/src/test/kotlin", "tools/ci"))
        rel_path = "app/src/test/kotlin/app/linkpoint/viewer/ui/SyntheticAllowlistedScraperTest.kt"
        self._register_synthetic_app_test_timing(
            fixture, "app/linkpoint/viewer/ui/SyntheticAllowlistedScraperTest"
        )
        self._register_synthetic_stranded_app_test(fixture, rel_path)
        allowlist = fixture / "tools/ci/source_scraping_test_allowlist.txt"
        allowlist.write_text(
            allowlist.read_text(encoding="utf-8") + f"{rel_path} 2\n",
            encoding="utf-8",
        )
        target_test = fixture / rel_path
        target_test.parent.mkdir(parents=True, exist_ok=True)
        target_test.write_text(
            "package app.linkpoint.viewer\nclass MigratedTest { fun ok() {} }\n",
            encoding="utf-8",
        )

        result = self._run_guardrails(fixture)
        self.assertEqual(result.returncode, 0, msg=result.stderr)

    def test_passes_when_new_test_reads_non_kotlin_assets_only(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=("app/src/test/kotlin", "tools/ci"))
        self._register_synthetic_app_test_timing(
            fixture, "app/linkpoint/viewer/ui/XmlAndShaderAssetTest"
        )
        self._register_synthetic_stranded_app_test(
            fixture,
            "app/src/test/kotlin/app/linkpoint/viewer/ui/XmlAndShaderAssetTest.kt",
        )
        new_test = fixture / "app/src/test/kotlin/app/linkpoint/viewer/ui/XmlAndShaderAssetTest.kt"
        new_test.write_text(
            'package app.linkpoint.viewer.ui\n'
            'import java.io.File\n'
            'import java.nio.file.Files\n'
            'class XmlAndShaderAssetTest {\n'
            '    fun check() {\n'
            '        File("src/main/res/values/strings.xml").readText()\n'
            '        File("build.gradle.kts").readLines()\n'
            '        Files.readString(File(".github/workflows/publish.yml").toPath())\n'
            '        File("materials/lit.mat").readText()\n'
            '    }\n'
            '}\n',
            encoding="utf-8",
        )

        result = self._run_guardrails(fixture)
        self.assertEqual(
            result.returncode,
            0,
            msg=f"Expected exit code 0.\nstdout:\n{result.stdout}\nstderr:\n{result.stderr}",
        )

    def test_fails_when_new_test_reads_kt_source_via_java_nio_or_streaming_reads(self) -> None:
        cases = [
            ("FilesReadAllLinesTest.kt", 'Files.readAllLines(File("src/main/kotlin/app/linkpoint/viewer/ui/Root.kt").toPath())'),
            ("FilesReadStringTest.kt", 'Files.readString(File("src/main/kotlin/app/linkpoint/viewer/ui/Root.kt").toPath())'),
            ("FilesLinesTest.kt", 'Files.lines(File("src/main/kotlin/app/linkpoint/viewer/ui/Root.kt").toPath())'),
            ("FilesReadAllBytesTest.kt", 'Files.readAllBytes(File("src/main/kotlin/app/linkpoint/viewer/ui/Root.kt").toPath())'),
            ("UseLinesBraceTest.kt", 'File("src/main/kotlin/app/linkpoint/viewer/ui/Root.kt").useLines { it.toList() }'),
            ("UseLinesParenTest.kt", 'File("src/main/kotlin/app/linkpoint/viewer/ui/Root.kt").useLines(Charsets.UTF_8) { it.toList() }'),
            ("ForEachLineBraceTest.kt", 'File("src/main/kotlin/app/linkpoint/viewer/ui/Root.kt").forEachLine { }'),
            ("ForEachLineParenTest.kt", 'File("src/main/kotlin/app/linkpoint/viewer/ui/Root.kt").forEachLine(Charsets.UTF_8) { }'),
        ]
        for filename, read_expr in cases:
            with self.subTest(filename=filename):
                fixture = self._create_repo_fixture(writable_dirs=("app/src/test/kotlin",))
                new_test = fixture / "app/src/test/kotlin/app/linkpoint/viewer/ui" / filename
                new_test.write_text(
                    "package app.linkpoint.viewer.ui\n"
                    "import java.io.File\n"
                    "import java.nio.file.Files\n"
                    f"class SyntheticTest {{ fun check() {{ {read_expr} }} }}\n",
                    encoding="utf-8",
                )

                result = self._run_guardrails(fixture)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn("unlisted .kt source-scraping test", result.stderr)
                self.assertIn(filename, result.stderr)

    def test_fails_when_kotlin_source_invariant_is_violated(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=("app/src/main/kotlin",))
        bad_ui = fixture / "app/src/main/kotlin/app/linkpoint/viewer/ui/SyntheticBadModal.kt"
        bad_ui.write_text(
            "package app.linkpoint.viewer.ui\n"
            "import androidx.compose.ui.window.Dialog\n"
            "fun SyntheticBadModal() { Dialog(onDismissRequest = {}) {} }\n",
            encoding="utf-8",
        )

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("check_kotlin_source_invariants error:", result.stderr)
        self.assertIn("SyntheticBadModal.kt", result.stderr)

    def test_fails_when_unused_kotlin_import_is_present(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=("app/src/main/kotlin",))
        bad_file = fixture / "app/src/main/kotlin/app/linkpoint/viewer/ui/SyntheticUnusedImport.kt"
        bad_file.write_text(
            "package app.linkpoint.viewer.ui\n"
            "import android.Manifest\n"
            "fun SyntheticUnusedImport() {}\n",
            encoding="utf-8",
        )

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("check_unused_kotlin_imports error:", result.stderr)
        self.assertIn("SyntheticUnusedImport.kt:2:", result.stderr)

    def test_fails_when_compose_stability_conf_drifts(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=("app/src/main/kotlin",))
        # 1. Add an unlisted immutable :core model referenced by an :app @Composable
        new_model = fixture / "core/src/main/kotlin/app/linkpoint/core/scene/SyntheticStableModel.kt"
        new_model.parent.mkdir(parents=True, exist_ok=True)
        new_model.write_text(
            "package app.linkpoint.core.scene\n"
            "data class SyntheticStableModel(val label: String)\n",
            encoding="utf-8",
        )
        new_ui = fixture / "app/src/main/kotlin/app/linkpoint/viewer/ui/SyntheticStableUi.kt"
        new_ui.write_text(
            "package app.linkpoint.viewer.ui\n"
            "import androidx.compose.runtime.Composable\n"
            "import app.linkpoint.core.scene.SyntheticStableModel\n"
            "@Composable\n"
            "fun SyntheticStableUi(model: SyntheticStableModel) { val _ = model }\n",
            encoding="utf-8",
        )
        # 2. Add a stale entry and a mutable allowlisted model
        mutable_model = fixture / "core/src/main/kotlin/app/linkpoint/core/scene/SyntheticMutableModel.kt"
        mutable_model.write_text(
            "package app.linkpoint.core.scene\n"
            "data class SyntheticMutableModel(var counter: Int)\n",
            encoding="utf-8",
        )
        conf_path = fixture / "config/compose-stability/core.conf"
        conf_path.write_text(
            conf_path.read_text(encoding="utf-8")
            + "app.linkpoint.core.scene.SyntheticDeletedModel\n"
            + "app.linkpoint.core.scene.SyntheticMutableModel\n",
            encoding="utf-8",
        )

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("check_compose_stability_conf error:", result.stderr)
        self.assertIn("SyntheticStableModel", result.stderr)
        self.assertIn("SyntheticDeletedModel", result.stderr)
        self.assertIn("SyntheticMutableModel", result.stderr)

    def test_fails_when_ruleset_drift_workflow_is_missing(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=(".github",))
        (fixture / ".github/workflows/ruleset-drift-check.yml").unlink()

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("ruleset-drift-check.yml: file not found", result.stderr)

    def test_fails_when_ruleset_drift_workflow_omits_schedule_or_verify(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=(".github",))
        wf_path = fixture / ".github/workflows/ruleset-drift-check.yml"
        content = wf_path.read_text(encoding="utf-8")
        content = content.replace("  schedule:\n    - cron: '0 */6 * * *'\n", "", 1)
        content = content.replace("--verify", "--dry-run")
        wf_path.write_text(content, encoding="utf-8")

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("ruleset-drift-check.yml: must declare schedule trigger", result.stderr)
        self.assertIn(
            "ruleset-drift-check.yml: must invoke tools/ci/apply_main_ruleset.sh with --verify",
            result.stderr,
        )

    def test_passes_with_synced_docs_and_guardrail_parity(self) -> None:
        fixture = self._create_repo_fixture()
        agents_text = (fixture / "AGENTS.md").read_text(encoding="utf-8")
        auto_publish_text = (fixture / "docs/AUTO-PUBLISH.md").read_text(encoding="utf-8")
        self.assertIn("resolveVerificationDependencies", agents_text)
        self.assertIn(":app:compileDebugAndroidTestKotlin", agents_text)
        self.assertIn(":app:pixel6Api34AtdDebugAndroidTest", agents_text)
        self.assertIn("resolveVerificationDependencies", auto_publish_text)
        self.assertIn(":app:compileDebugAndroidTestKotlin", auto_publish_text)
        self.assertIn("verify / Verify Gate", auto_publish_text)
        self.assertIn("verify / Android App Instrumentation & JNI Tests", auto_publish_text)

        result = self._run_guardrails(fixture)
        self.assertEqual(
            result.returncode,
            0,
            msg=f"Expected exit code 0.\nstdout:\n{result.stdout}\nstderr:\n{result.stderr}",
        )

    def test_fails_when_agents_md_refresh_command_omits_android_test_task(self) -> None:
        fixture = self._create_repo_fixture()
        agents_path = fixture / "AGENTS.md"
        content = agents_path.read_text(encoding="utf-8")
        target = ":app:compileDebugUnitTestKotlin :app:compileDebugAndroidTestKotlin :app:compileReleaseKotlin"
        replacement = ":app:compileDebugUnitTestKotlin :app:compileReleaseKotlin"
        self.assertIn(target, content)
        agents_path.write_text(content.replace(target, replacement, 1), encoding="utf-8")

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn(
            "AGENTS.md: local --write-verification-metadata command must include :app:compileDebugAndroidTestKotlin",
            result.stderr,
        )

    def test_fails_when_auto_publish_refresh_command_omits_android_test_task(self) -> None:
        fixture = self._create_repo_fixture()
        doc_path = fixture / "docs/AUTO-PUBLISH.md"
        content = doc_path.read_text(encoding="utf-8")
        target = ":app:compileDebugUnitTestKotlin :app:compileDebugAndroidTestKotlin :app:compileReleaseKotlin"
        replacement = ":app:compileDebugUnitTestKotlin :app:compileReleaseKotlin"
        self.assertIn(target, content)
        doc_path.write_text(content.replace(target, replacement, 1), encoding="utf-8")

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn(
            "docs/AUTO-PUBLISH.md: local --write-verification-metadata command must include :app:compileDebugAndroidTestKotlin",
            result.stderr,
        )

    def test_fails_when_docs_refresh_command_omits_core_benchmark_or_live_compile_tasks(self) -> None:
        for rel_path in ("AGENTS.md", "docs/AUTO-PUBLISH.md"):
            for task in (":core:compileBenchmarkTestKotlin", ":core:compileLiveTestKotlin"):
                with self.subTest(file=rel_path, task=task):
                    fixture = self._create_repo_fixture()
                    doc_path = fixture / rel_path
                    content = doc_path.read_text(encoding="utf-8")
                    target = f" {task} "
                    idx = content.index("--write-verification-metadata")
                    line_start = content.rfind("\n", 0, idx) + 1
                    line_end = content.find("\n", idx)
                    if line_end == -1:
                        line_end = len(content)
                    refresh_line = content[line_start:line_end]
                    self.assertIn(target, refresh_line)
                    updated_line = refresh_line.replace(target, " ", 1)
                    doc_path.write_text(
                        content[:line_start] + updated_line + content[line_end:],
                        encoding="utf-8",
                    )

                    result = self._run_guardrails(fixture)
                    self.assertNotEqual(result.returncode, 0)
                    self.assertIn(
                        f"{rel_path}: local --write-verification-metadata command must include {task}",
                        result.stderr,
                    )

    def test_fails_when_agents_md_omits_managed_device_command(self) -> None:
        fixture = self._create_repo_fixture()
        agents_path = fixture / "AGENTS.md"
        content = agents_path.read_text(encoding="utf-8")
        target = ":app:pixel6Api34AtdDebugAndroidTest"
        self.assertIn(target, content)
        agents_path.write_text(content.replace(target, ":app:testDebugUnitTest"), encoding="utf-8")

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn(
            "AGENTS.md: must document local :app:pixel6Api34AtdDebugAndroidTest instrumentation command",
            result.stderr,
        )

    def test_fails_when_agents_md_full_ci_suite_omits_wear_or_macrobenchmark_task(self) -> None:
        tasks = (
            ":wear:testDebugUnitTest",
            ":wear:checkDebugAarMetadata",
            ":wear:checkReleaseAarMetadata",
            ":wear:lintDebug",
            ":wear:lintRelease",
            ":wear:assembleRelease",
            ":macrobenchmark:assembleBenchmark",
        )
        for task in tasks:
            with self.subTest(task=task):
                fixture = self._create_repo_fixture()
                agents_path = fixture / "AGENTS.md"
                content = agents_path.read_text(encoding="utf-8")
                suite_idx = content.index("- Full CI check suite")
                cmd_start = content.index("`./gradlew ", suite_idx)
                cmd_end = content.index("\n", cmd_start)
                suite_line = content[cmd_start:cmd_end]
                target = f" {task} "
                self.assertIn(target, suite_line)
                updated_line = suite_line.replace(target, " ", 1)
                updated_content = content[:cmd_start] + updated_line + content[cmd_end:]
                # Other incidental mentions of the task in AGENTS.md remain intact.
                self.assertIn(task, updated_content)
                agents_path.write_text(updated_content, encoding="utf-8")

                result = self._run_guardrails(fixture)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn(
                    f"AGENTS.md: Full CI check suite command must include {task}",
                    result.stderr,
                )

    def test_fails_when_agents_md_full_ci_suite_omits_world_task(self) -> None:
        tasks = (
            ":world:testDebugUnitTest",
            ":world:lintDebug",
            ":world:lintRelease",
        )
        for task in tasks:
            with self.subTest(task=task):
                fixture = self._create_repo_fixture()
                agents_path = fixture / "AGENTS.md"
                content = agents_path.read_text(encoding="utf-8")
                suite_idx = content.index("- Full CI check suite")
                cmd_start = content.index("`./gradlew ", suite_idx)
                cmd_end = content.index("\n", cmd_start)
                suite_line = content[cmd_start:cmd_end]
                target = f" {task} "
                self.assertIn(target, suite_line)
                updated_line = suite_line.replace(target, " ", 1)
                updated_content = content[:cmd_start] + updated_line + content[cmd_end:]
                # Other incidental mentions of the task in AGENTS.md remain intact.
                self.assertIn(task, updated_content)
                agents_path.write_text(updated_content, encoding="utf-8")

                result = self._run_guardrails(fixture)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn(
                    f"AGENTS.md: Full CI check suite command must include {task}",
                    result.stderr,
                )

    def test_fails_when_agents_md_full_ci_suite_omits_viewer_data_or_media_audio_task(self) -> None:
        tasks = (
            ":viewer-data:testDebugUnitTest",
            ":media-audio:testDebugUnitTest",
            ":viewer-data:lintDebug",
            ":media-audio:lintDebug",
            ":viewer-data:lintRelease",
            ":media-audio:lintRelease",
        )
        for task in tasks:
            with self.subTest(task=task):
                fixture = self._create_repo_fixture()
                agents_path = fixture / "AGENTS.md"
                content = agents_path.read_text(encoding="utf-8")
                suite_idx = content.index("- Full CI check suite")
                cmd_start = content.index("`./gradlew ", suite_idx)
                cmd_end = content.index("\n", cmd_start)
                suite_line = content[cmd_start:cmd_end]
                target = f" {task} "
                self.assertIn(target, suite_line)
                updated_line = suite_line.replace(target, " ", 1)
                updated_content = content[:cmd_start] + updated_line + content[cmd_end:]
                # Other incidental mentions of the task in AGENTS.md remain intact.
                self.assertIn(task, updated_content)
                agents_path.write_text(updated_content, encoding="utf-8")

                result = self._run_guardrails(fixture)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn(
                    f"AGENTS.md: Full CI check suite command must include {task}",
                    result.stderr,
                )

    def test_fails_when_agents_md_full_ci_suite_omits_viewer_contracts_task(self) -> None:
        tasks = (
            ":viewer-contracts:testDebugUnitTest",
            ":viewer-contracts:lintDebug",
            ":viewer-contracts:lintRelease",
        )
        for task in tasks:
            with self.subTest(task=task):
                fixture = self._create_repo_fixture()
                agents_path = fixture / "AGENTS.md"
                content = agents_path.read_text(encoding="utf-8")
                suite_idx = content.index("- Full CI check suite")
                cmd_start = content.index("`./gradlew ", suite_idx)
                cmd_end = content.index("\n", cmd_start)
                suite_line = content[cmd_start:cmd_end]
                target = f" {task} "
                self.assertIn(target, suite_line)
                updated_line = suite_line.replace(target, " ", 1)
                updated_content = content[:cmd_start] + updated_line + content[cmd_end:]
                # Other incidental mentions of the task in AGENTS.md remain intact.
                self.assertIn(task, updated_content)
                agents_path.write_text(updated_content, encoding="utf-8")

                result = self._run_guardrails(fixture)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn(
                    f"AGENTS.md: Full CI check suite command must include {task}",
                    result.stderr,
                )

    def test_fails_when_agents_md_omits_full_ci_suite_command_block(self) -> None:
        fixture = self._create_repo_fixture()
        agents_path = fixture / "AGENTS.md"
        content = agents_path.read_text(encoding="utf-8")
        suite_idx = content.index("- Full CI check suite")
        next_bullet_idx = content.index("\n- Pure-JVM check suite", suite_idx)
        updated_content = content[:suite_idx] + content[next_bullet_idx + 1 :]
        agents_path.write_text(updated_content, encoding="utf-8")

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn(
            "AGENTS.md: missing Full CI check suite ./gradlew command",
            result.stderr,
        )

    def test_accepts_multiline_backslash_continuation_in_agents_md_full_ci_suite(self) -> None:
        fixture = self._create_repo_fixture()
        agents_path = fixture / "AGENTS.md"
        content = agents_path.read_text(encoding="utf-8")
        target = " :wear:testDebugUnitTest "
        self.assertIn(target, content)
        updated_content = content.replace(target, " \\\n    :wear:testDebugUnitTest ", 1)
        agents_path.write_text(updated_content, encoding="utf-8")

        result = self._run_guardrails(fixture)
        self.assertEqual(
            result.returncode,
            0,
            msg=f"Expected exit code 0 with backslash continuation.\nstdout:\n{result.stdout}\nstderr:\n{result.stderr}",
        )

    def test_fails_when_main_protection_declares_required_status_checks(self) -> None:
        # CI status checks are informational only: re-adding a
        # required_status_checks rule to the declarative ruleset must fail.
        fixture = self._create_repo_fixture(writable_dirs=(".github",))
        ruleset_path = fixture / ".github/rulesets/main-protection.json"
        ruleset = json.loads(ruleset_path.read_text(encoding="utf-8"))
        self.assertNotIn(
            "required_status_checks", [rule.get("type") for rule in ruleset["rules"]]
        )
        ruleset["rules"].append(
            {
                "type": "required_status_checks",
                "parameters": {
                    "strict_required_status_checks_policy": True,
                    "required_status_checks": [
                        {"context": "verify / Verify Gate", "integration_id": 15368}
                    ],
                },
            }
        )
        ruleset_path.write_text(json.dumps(ruleset, indent=2) + "\n", encoding="utf-8")

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn(
            'main-protection.json: must exclude rule "required_status_checks"',
            result.stderr,
        )

    def test_fails_when_agents_md_check_release_builds_mismatches_gradle(self) -> None:
        fixture = self._create_repo_fixture()
        agents_path = fixture / "AGENTS.md"
        content = agents_path.read_text(encoding="utf-8")
        target = "checkReleaseBuilds = true"
        self.assertIn(target, content)
        agents_path.write_text(
            content.replace(target, "checkReleaseBuilds = false", 1),
            encoding="utf-8",
        )

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn(
            "AGENTS.md: must document checkReleaseBuilds = true matching app/build.gradle.kts",
            result.stderr,
        )

    def test_fails_when_auto_publish_app_build_command_includes_stale_assemble_debug(self) -> None:
        fixture = self._create_repo_fixture()
        doc_path = fixture / "docs/AUTO-PUBLISH.md"
        content = doc_path.read_text(encoding="utf-8")
        target = "./gradlew :app:checkReleaseAarMetadata :app:assembleRelease"
        replacement = "./gradlew :app:checkReleaseAarMetadata :app:assembleDebug :app:assembleRelease"
        self.assertIn(target, content)
        doc_path.write_text(content.replace(target, replacement, 1), encoding="utf-8")

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn(
            'docs/AUTO-PUBLISH.md: Gradle tasks for "verify / Android App Debug & Release APKs"',
            result.stderr,
        )
        self.assertIn("must match reusable-verify.yml job app-build", result.stderr)

    def test_fails_when_non_lint_build_jobs_upload_lint_results(self) -> None:
        fixture = self._create_repo_fixture()
        for rel_path in ("app/build.gradle.kts", "AGENTS.md"):
            path = fixture / rel_path
            content = path.read_text(encoding="utf-8")
            self.assertIn("checkReleaseBuilds = true", content)
            path.write_text(
                content.replace("checkReleaseBuilds = true", "checkReleaseBuilds = false", 1),
                encoding="utf-8",
            )

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        for expected_prefix in (
            "reusable-verify.yml (job app-build",
            "publish.yml (job build",
        ):
            with self.subTest(expected_prefix=expected_prefix):
                self.assertIn(expected_prefix, result.stderr)
        self.assertIn(
            "non-lint build job must not upload app/build/reports/lint-results-*.* when app/build.gradle.kts sets checkReleaseBuilds = false",
            result.stderr,
        )

    def test_fails_when_docs_claim_push_triggered_publishing(self) -> None:
        cases = (
            (
                "AGENTS.md",
                "code pushes to `main` are verified and published once by `.github/workflows/publish.yml`.",
            ),
            (
                "docs/AUTO-PUBLISH.md",
                "**Trigger** — every push to `main` that changes code or build files.",
            ),
            (
                "README.md",
                "This repo publishes itself: every code push to `main` is tested, built, and released automatically.",
            ),
        )
        for rel_path, stale_claim in cases:
            with self.subTest(doc=rel_path):
                fixture = self._create_repo_fixture()
                doc_path = fixture / rel_path
                content = doc_path.read_text(encoding="utf-8")
                doc_path.write_text(content + f"\n{stale_claim}\n", encoding="utf-8")

                result = self._run_guardrails(fixture)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn(
                    f"{rel_path}: claims push-triggered publishing to main, but .github/workflows/publish.yml has no push trigger",
                    result.stderr,
                )

    def test_fails_when_res_xml_is_malformed(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=("app/src/main/res",))
        res_xml = sorted((fixture / "app/src/main/res").rglob("*.xml"))[0]
        rel = res_xml.relative_to(fixture).as_posix()
        res_xml.write_text("<resources><string name=\"broken\">unclosed</resources>\n", encoding="utf-8")

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn(f"{rel} is not well-formed XML", result.stderr)
        self.assertIn("line 1, column", result.stderr)

    def test_fails_when_verification_metadata_xml_is_malformed(self) -> None:
        fixture = self._create_repo_fixture()
        metadata_path = fixture / "gradle/verification-metadata.xml"
        metadata_path.write_text("<verification-metadata><unclosed></verification-metadata>\n", encoding="utf-8")

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("gradle/verification-metadata.xml is not well-formed XML", result.stderr)
        self.assertIn("line 1, column", result.stderr)

    def test_fails_when_verification_metadata_violates_strict_configuration(self) -> None:
        cases = (
            (
                "missing_key_servers",
                '<key-servers enabled="false"/>',
                "",
                '<key-servers enabled="false"/> must be preserved',
            ),
            (
                "enabled_key_servers",
                '<key-servers enabled="false"/>',
                '<key-servers enabled="true"/>',
                '<key-servers enabled="false"/> must be preserved',
            ),
            (
                "disabled_verify_metadata",
                "<verify-metadata>true</verify-metadata>",
                "<verify-metadata>false</verify-metadata>",
                "<verify-metadata> must be true",
            ),
            (
                "disabled_verify_signatures",
                "<verify-signatures>true</verify-signatures>",
                "<verify-signatures>false</verify-signatures>",
                "<verify-signatures> must be true",
            ),
        )
        for case_name, target, replacement, expected_error in cases:
            with self.subTest(case=case_name):
                fixture = self._create_repo_fixture()
                metadata_path = fixture / "gradle/verification-metadata.xml"
                content = metadata_path.read_text(encoding="utf-8")
                self.assertIn(target, content)
                metadata_path.write_text(content.replace(target, replacement, 1), encoding="utf-8")

                result = self._run_guardrails(fixture)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn(
                    "gradle/verification-metadata.xml strict configuration violation:",
                    result.stderr,
                )
                self.assertIn(expected_error, result.stderr)

    def test_fails_when_required_xml_paths_are_missing(self) -> None:
        with self.subTest(missing="gradle/verification-metadata.xml"):
            fixture = self._create_repo_fixture()
            (fixture / "gradle/verification-metadata.xml").unlink()

            result = self._run_guardrails(fixture)
            self.assertNotEqual(result.returncode, 0)
            self.assertIn("required file 'gradle/verification-metadata.xml' is missing", result.stderr)

        with self.subTest(missing="app/src/main/res"):
            fixture = self._create_repo_fixture(writable_dirs=("app/src/main/res",))
            shutil.rmtree(fixture / "app/src/main/res")

            result = self._run_guardrails(fixture)
            self.assertNotEqual(result.returncode, 0)
            self.assertIn("required directory 'app/src/main/res' is missing", result.stderr)

    def test_validates_wear_xml_when_wear_module_exists_and_skips_when_absent(self) -> None:
        with self.subTest(case="malformed_wear_manifest"):
            fixture = self._create_repo_fixture()
            wear_manifest = fixture / "wear/src/main/AndroidManifest.xml"
            wear_manifest.write_text("<manifest><unclosed></manifest>\n", encoding="utf-8")

            result = self._run_guardrails(fixture)
            self.assertNotEqual(result.returncode, 0)
            self.assertIn("wear/src/main/AndroidManifest.xml is not well-formed XML", result.stderr)
            self.assertIn("line 1, column", result.stderr)

        with self.subTest(case="malformed_wear_res_xml"):
            fixture = self._create_repo_fixture(writable_dirs=("wear/src/main/res",))
            wear_res_xml = fixture / "wear/src/main/res/values/strings.xml"
            wear_res_xml.write_text('<resources><string name="broken">unclosed</resources>\n', encoding="utf-8")

            result = self._run_guardrails(fixture)
            self.assertNotEqual(result.returncode, 0)
            self.assertIn("wear/src/main/res/values/strings.xml is not well-formed XML", result.stderr)
            self.assertIn("line 1, column", result.stderr)

        with self.subTest(case="missing_wear_manifest"):
            fixture = self._create_repo_fixture()
            (fixture / "wear/src/main/AndroidManifest.xml").unlink()

            result = self._run_guardrails(fixture)
            self.assertNotEqual(result.returncode, 0)
            self.assertIn("required file 'wear/src/main/AndroidManifest.xml' is missing", result.stderr)

        with self.subTest(case="missing_wear_res"):
            fixture = self._create_repo_fixture(writable_dirs=("wear/src/main/res",))
            shutil.rmtree(fixture / "wear/src/main/res")

            result = self._run_guardrails(fixture)
            self.assertNotEqual(result.returncode, 0)
            self.assertIn("required directory 'wear/src/main/res' is missing", result.stderr)

        with self.subTest(case="skips_wear_xml_when_wear_build_file_absent"):
            fixture = self._create_repo_fixture(writable_dirs=("wear/src/main/res",))
            (fixture / "wear/build.gradle.kts").unlink()
            (fixture / "wear/src/main/AndroidManifest.xml").unlink()
            shutil.rmtree(fixture / "wear/src/main/res")

            result = self._run_guardrails(fixture)
            self.assertEqual(
                result.returncode,
                0,
                msg=f"Expected exit code 0 when wear/build.gradle.kts is absent.\nstdout:\n{result.stdout}\nstderr:\n{result.stderr}",
            )

    def test_validates_macrobenchmark_manifest_when_module_exists_and_skips_when_absent(self) -> None:
        with self.subTest(case="malformed_macrobenchmark_manifest"):
            fixture = self._create_repo_fixture()
            mb_manifest = fixture / "macrobenchmark/src/main/AndroidManifest.xml"
            mb_manifest.write_text("<manifest><unclosed></manifest>\n", encoding="utf-8")

            result = self._run_guardrails(fixture)
            self.assertNotEqual(result.returncode, 0)
            self.assertIn(
                "macrobenchmark/src/main/AndroidManifest.xml is not well-formed XML",
                result.stderr,
            )
            self.assertIn("line 1, column", result.stderr)

        with self.subTest(case="missing_macrobenchmark_manifest"):
            fixture = self._create_repo_fixture()
            (fixture / "macrobenchmark/src/main/AndroidManifest.xml").unlink()

            result = self._run_guardrails(fixture)
            self.assertNotEqual(result.returncode, 0)
            self.assertIn(
                "required file 'macrobenchmark/src/main/AndroidManifest.xml' is missing",
                result.stderr,
            )

        with self.subTest(case="skips_macrobenchmark_manifest_when_build_file_absent"):
            fixture = self._create_repo_fixture()
            (fixture / "macrobenchmark/build.gradle.kts").unlink()
            (fixture / "macrobenchmark/src/main/AndroidManifest.xml").unlink()

            result = self._run_guardrails(fixture)
            self.assertEqual(
                result.returncode,
                0,
                msg=(
                    "Expected exit code 0 when macrobenchmark/build.gradle.kts is absent.\n"
                    f"stdout:\n{result.stdout}\nstderr:\n{result.stderr}"
                ),
            )

    def test_reports_all_malformed_xml_files_in_sorted_order(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=("app/src/main/res",))
        manifest_path = fixture / "app/src/main/AndroidManifest.xml"
        res_xml = sorted((fixture / "app/src/main/res").rglob("*.xml"))[0]
        res_rel = res_xml.relative_to(fixture).as_posix()
        metadata_path = fixture / "gradle/verification-metadata.xml"

        manifest_path.write_text("<manifest><unclosed></manifest>\n", encoding="utf-8")
        res_xml.write_text("<resources><unclosed></resources>\n", encoding="utf-8")
        metadata_path.write_text("<verification-metadata><unclosed></verification-metadata>\n", encoding="utf-8")

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        manifest_idx = result.stderr.find("app/src/main/AndroidManifest.xml is not well-formed XML")
        res_idx = result.stderr.find(f"{res_rel} is not well-formed XML")
        metadata_idx = result.stderr.find("gradle/verification-metadata.xml is not well-formed XML")
        self.assertNotEqual(manifest_idx, -1, msg=result.stderr)
        self.assertNotEqual(res_idx, -1, msg=result.stderr)
        self.assertNotEqual(metadata_idx, -1, msg=result.stderr)
        self.assertLess(manifest_idx, res_idx)
        self.assertLess(res_idx, metadata_idx)

    def test_validates_all_module_manifests_and_variant_res_xml(self) -> None:
        discovered_xml_paths = (
            "media-audio/src/main/AndroidManifest.xml",
            "app/src/debug/res/xml/network_security_config.xml",
            "app/src/benchmark/res/xml/network_security_config.xml",
            "macrobenchmark/src/main/res/xml/network_security_config.xml",
        )
        for rel_path in discovered_xml_paths:
            with self.subTest(xml_path=rel_path):
                fixture = self._create_repo_fixture()
                target = fixture / rel_path
                target.write_text("<root><unclosed></root>\n", encoding="utf-8")

                result = self._run_guardrails(fixture)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn(f"{rel_path} is not well-formed XML", result.stderr)
                self.assertIn("line 1, column", result.stderr)

    def test_xml_discovery_ignores_test_resources_and_handles_git_tracked_optional_xml(self) -> None:
        with self.subTest(case="ignores_test_resources_xml"):
            fixture = self._create_repo_fixture()
            test_fixture_xml = fixture / "app/src/test/resources/malformed_fixture.xml"
            test_fixture_xml.parent.mkdir(parents=True, exist_ok=True)
            test_fixture_xml.write_text("<fixture><unclosed></fixture>\n", encoding="utf-8")

            nested_test_manifest = fixture / "app/src/test/resources/src/main/AndroidManifest.xml"
            nested_test_manifest.parent.mkdir(parents=True, exist_ok=True)
            nested_test_manifest.write_text("<manifest><unclosed></manifest>\n", encoding="utf-8")

            result = self._run_guardrails(fixture)
            self.assertEqual(
                result.returncode,
                0,
                msg=(
                    "Expected malformed XML under src/test/resources/ to be ignored.\n"
                    f"stdout:\n{result.stdout}\nstderr:\n{result.stderr}"
                ),
            )

        with self.subTest(case="git_tracked_optional_xml_deleted_or_corrupted"):
            fixture_git = self._create_repo_fixture(writable_dirs=FIXTURE_DIRS)
            subprocess.run(["git", "init", "-q"], cwd=fixture_git, check=True, capture_output=True, text=True)
            subprocess.run(["git", "add", "-A"], cwd=fixture_git, check=True, capture_output=True, text=True)

            optional_xml = fixture_git / "app/src/debug/res/xml/network_security_config.xml"
            optional_xml.unlink()
            deleted_result = self._run_guardrails(fixture_git)
            self.assertEqual(
                deleted_result.returncode,
                0,
                msg=(
                    "Expected deleted optional tracked XML file not to emit missing-file error.\n"
                    f"stdout:\n{deleted_result.stdout}\nstderr:\n{deleted_result.stderr}"
                ),
            )

            optional_xml.write_text("<network-security-config><unclosed></network-security-config>\n", encoding="utf-8")
            corrupted_result = self._run_guardrails(fixture_git)
            self.assertNotEqual(corrupted_result.returncode, 0)
            self.assertIn(
                "app/src/debug/res/xml/network_security_config.xml is not well-formed XML",
                corrupted_result.stderr,
            )
            self.assertIn("line 1, column", corrupted_result.stderr)

    def test_fails_with_clear_error_when_python3_is_missing(self) -> None:
        fixture = self._create_repo_fixture()
        fake_bin = Path(self.enterContext(tempfile.TemporaryDirectory()))
        for tool in ("awk", "bash", "dirname", "env", "git", "sed", "sha256sum", "shasum", "tail", "tr"):
            resolved = shutil.which(tool)
            if resolved:
                (fake_bin / tool).symlink_to(resolved)

        env = dict(os.environ)
        env["PATH"] = str(fake_bin)
        result = subprocess.run(
            ["/bin/bash", str(fixture / "tools/ci/check_repo_guardrails.sh")],
            cwd=fixture,
            env=env,
            capture_output=True,
            text=True,
            check=False,
        )
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("python3 is required to validate XML files", result.stderr)

    def test_fails_when_pre_commit_or_agents_md_omits_required_local_checks(self) -> None:
        required_checks = (
            "python3 tools/ci/run_helper_tests.py",
        )
        for rel_path in (".githooks/pre-commit", "AGENTS.md"):
            for check in required_checks:
                with self.subTest(file=rel_path, check=check):
                    writable_dirs = (".githooks",) if rel_path.startswith(".githooks/") else ()
                    fixture = self._create_repo_fixture(writable_dirs=writable_dirs)
                    target_path = fixture / rel_path
                    content = target_path.read_text(encoding="utf-8")
                    self.assertIn(check, content)
                    target_path.write_text(content.replace(check, "REMOVED_CHECK"), encoding="utf-8")

                    result = self._run_guardrails(fixture)
                    self.assertNotEqual(result.returncode, 0)
                    self.assertIn(
                        f'{rel_path}: missing required local check "{check}"',
                        result.stderr,
                    )

    def test_fails_when_pre_commit_or_agents_md_or_ci_omits_native_texcomp_task(self) -> None:
        cases = (
            (
                ".githooks/pre-commit",
                (".githooks",),
                '.githooks/pre-commit: missing required CI task ":app:testNativeTexcomp"',
            ),
            (
                "AGENTS.md",
                (),
                'AGENTS.md: missing required CI task ":app:testNativeTexcomp"',
            ),
            (
                ".github/workflows/reusable-verify.yml",
                (".github",),
                'reusable-verify.yml: expected active CI task ":app:testNativeTexcomp" not found in workflow steps',
            ),
        )
        for rel_path, writable_dirs, expected_error in cases:
            with self.subTest(file=rel_path):
                fixture = self._create_repo_fixture(writable_dirs=writable_dirs)
                target_path = fixture / rel_path
                content = target_path.read_text(encoding="utf-8")
                self.assertIn(":app:testNativeTexcomp", content)
                target_path.write_text(
                    content.replace(":app:testNativeTexcomp", "REMOVED_TASK"),
                    encoding="utf-8",
                )

                result = self._run_guardrails(fixture)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn(expected_error, result.stderr)

    def test_fails_when_pre_commit_or_agents_md_or_ci_omits_native_occlusion_task(self) -> None:
        cases = (
            (
                ".githooks/pre-commit",
                (".githooks",),
                '.githooks/pre-commit: missing required CI task ":app:testNativeOcclusion"',
            ),
            (
                "AGENTS.md",
                (),
                'AGENTS.md: missing required CI task ":app:testNativeOcclusion"',
            ),
            (
                ".github/workflows/reusable-verify.yml",
                (".github",),
                'reusable-verify.yml: expected active CI task ":app:testNativeOcclusion" not found in workflow steps',
            ),
        )
        for rel_path, writable_dirs, expected_error in cases:
            with self.subTest(file=rel_path):
                fixture = self._create_repo_fixture(writable_dirs=writable_dirs)
                target_path = fixture / rel_path
                content = target_path.read_text(encoding="utf-8")
                self.assertIn(":app:testNativeOcclusion", content)
                target_path.write_text(
                    content.replace(":app:testNativeOcclusion", "REMOVED_TASK"),
                    encoding="utf-8",
                )

                result = self._run_guardrails(fixture)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn(expected_error, result.stderr)

    def test_fails_when_pre_commit_or_agents_md_or_ci_omits_native_j2k_task(self) -> None:
        cases = (
            (
                ".githooks/pre-commit",
                (".githooks",),
                '.githooks/pre-commit: missing required CI task ":app:testNativeJ2k"',
            ),
            (
                "AGENTS.md",
                (),
                'AGENTS.md: missing required CI task ":app:testNativeJ2k"',
            ),
            (
                ".github/workflows/reusable-verify.yml",
                (".github",),
                'reusable-verify.yml: expected active CI task ":app:testNativeJ2k" not found in workflow steps',
            ),
        )
        for rel_path, writable_dirs, expected_error in cases:
            with self.subTest(file=rel_path):
                fixture = self._create_repo_fixture(writable_dirs=writable_dirs)
                target_path = fixture / rel_path
                content = target_path.read_text(encoding="utf-8")
                self.assertIn(":app:testNativeJ2k", content)
                target_path.write_text(
                    content.replace(":app:testNativeJ2k", "REMOVED_TASK"),
                    encoding="utf-8",
                )

                result = self._run_guardrails(fixture)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn(expected_error, result.stderr)

    def test_fails_when_pre_commit_or_agents_md_or_ci_omits_native_vorbis_task(self) -> None:
        cases = (
            (
                ".githooks/pre-commit",
                (".githooks",),
                '.githooks/pre-commit: missing required CI task ":app:testNativeVorbis"',
            ),
            (
                "AGENTS.md",
                (),
                'AGENTS.md: missing required CI task ":app:testNativeVorbis"',
            ),
            (
                ".github/workflows/reusable-verify.yml",
                (".github",),
                'reusable-verify.yml: expected active CI task ":app:testNativeVorbis" not found in workflow steps',
            ),
        )
        for rel_path, writable_dirs, expected_error in cases:
            with self.subTest(file=rel_path):
                fixture = self._create_repo_fixture(writable_dirs=writable_dirs)
                target_path = fixture / rel_path
                content = target_path.read_text(encoding="utf-8")
                self.assertIn(":app:testNativeVorbis", content)
                target_path.write_text(
                    content.replace(":app:testNativeVorbis", "REMOVED_TASK"),
                    encoding="utf-8",
                )

                result = self._run_guardrails(fixture)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn(expected_error, result.stderr)

    def test_fails_when_pre_commit_or_agents_md_or_ci_omits_android_test_compile_task(self) -> None:
        cases = (
            (
                ".githooks/pre-commit",
                (".githooks",),
                '.githooks/pre-commit: missing required CI task ":app:compileDebugAndroidTestKotlin"',
            ),
            (
                "AGENTS.md",
                (),
                'AGENTS.md: missing required CI task ":app:compileDebugAndroidTestKotlin"',
            ),
            (
                ".github/workflows/reusable-verify.yml",
                (".github",),
                'reusable-verify.yml: expected active CI task ":app:compileDebugAndroidTestKotlin" not found in workflow steps',
            ),
        )
        for rel_path, writable_dirs, expected_error in cases:
            with self.subTest(file=rel_path):
                fixture = self._create_repo_fixture(writable_dirs=writable_dirs)
                target_path = fixture / rel_path
                content = target_path.read_text(encoding="utf-8")
                self.assertIn(":app:compileDebugAndroidTestKotlin", content)
                target_path.write_text(
                    content.replace(":app:compileDebugAndroidTestKotlin", "REMOVED_TASK"),
                    encoding="utf-8",
                )

                result = self._run_guardrails(fixture)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn(expected_error, result.stderr)

    def test_fails_when_pre_commit_or_agents_md_or_ci_omits_core_benchmark_or_live_compile_task(self) -> None:
        for task in (":core:compileBenchmarkTestKotlin", ":core:compileLiveTestKotlin"):
            cases = (
                (
                    ".githooks/pre-commit",
                    (".githooks",),
                    f'.githooks/pre-commit: missing required CI task "{task}"',
                ),
                (
                    "AGENTS.md",
                    (),
                    f'AGENTS.md: missing required CI task "{task}"',
                ),
                (
                    ".github/workflows/reusable-verify.yml",
                    (".github",),
                    f'reusable-verify.yml: expected active CI task "{task}" not found in workflow steps',
                ),
            )
            for rel_path, writable_dirs, expected_error in cases:
                with self.subTest(file=rel_path, task=task):
                    fixture = self._create_repo_fixture(writable_dirs=writable_dirs)
                    target_path = fixture / rel_path
                    content = target_path.read_text(encoding="utf-8")
                    self.assertIn(task, content)
                    target_path.write_text(
                        content.replace(task, "REMOVED_TASK"),
                        encoding="utf-8",
                    )

                    result = self._run_guardrails(fixture)
                    self.assertNotEqual(result.returncode, 0)
                    self.assertIn(expected_error, result.stderr)

    def test_fails_when_pre_commit_or_agents_md_or_ci_omits_build_logic_test_task(self) -> None:
        task = ":build-logic:test"
        cases = (
            (
                ".githooks/pre-commit",
                (".githooks",),
                f'.githooks/pre-commit: missing required CI task "{task}"',
            ),
            (
                "AGENTS.md",
                (),
                f'AGENTS.md: missing required CI task "{task}"',
            ),
            (
                ".github/workflows/reusable-verify.yml",
                (".github",),
                f'reusable-verify.yml: expected active CI task "{task}" not found in workflow steps',
            ),
        )
        for rel_path, writable_dirs, expected_error in cases:
            with self.subTest(file=rel_path, task=task):
                fixture = self._create_repo_fixture(writable_dirs=writable_dirs)
                target_path = fixture / rel_path
                content = target_path.read_text(encoding="utf-8")
                self.assertIn(task, content)
                target_path.write_text(
                    content.replace(task, "REMOVED_TASK"),
                    encoding="utf-8",
                )

                result = self._run_guardrails(fixture)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn(expected_error, result.stderr)

    def test_fails_when_pre_commit_or_agents_md_or_ci_omits_wear_contract_test_task(self) -> None:
        task = ":wear-contract:test"
        cases = (
            (
                ".githooks/pre-commit",
                (".githooks",),
                f'.githooks/pre-commit: missing required CI task "{task}"',
            ),
            (
                "AGENTS.md",
                (),
                f'AGENTS.md: missing required CI task "{task}"',
            ),
            (
                ".github/workflows/reusable-verify.yml",
                (".github",),
                f'reusable-verify.yml: expected active CI task "{task}" not found in workflow steps',
            ),
        )
        for rel_path, writable_dirs, expected_error in cases:
            with self.subTest(file=rel_path, task=task):
                fixture = self._create_repo_fixture(writable_dirs=writable_dirs)
                target_path = fixture / rel_path
                content = target_path.read_text(encoding="utf-8")
                self.assertIn(task, content)
                target_path.write_text(
                    content.replace(task, "REMOVED_TASK"),
                    encoding="utf-8",
                )

                result = self._run_guardrails(fixture)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn(expected_error, result.stderr)

    def test_fails_when_pre_commit_or_agents_md_or_ci_omits_core_settings_test_task(self) -> None:
        task = ":core:settingsTest"
        cases = (
            (
                ".githooks/pre-commit",
                (".githooks",),
                f'.githooks/pre-commit: missing required CI task "{task}"',
            ),
            (
                "AGENTS.md",
                (),
                f'AGENTS.md: missing required CI task "{task}"',
            ),
            (
                ".github/workflows/reusable-verify.yml",
                (".github",),
                f'reusable-verify.yml: expected active CI task "{task}" not found in workflow steps',
            ),
        )
        for rel_path, writable_dirs, expected_error in cases:
            with self.subTest(file=rel_path, task=task):
                fixture = self._create_repo_fixture(writable_dirs=writable_dirs)
                target_path = fixture / rel_path
                content = target_path.read_text(encoding="utf-8")
                self.assertIn(task, content)
                target_path.write_text(
                    content.replace(task, "REMOVED_TASK"),
                    encoding="utf-8",
                )

                result = self._run_guardrails(fixture)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn(expected_error, result.stderr)

    def test_fails_when_pre_commit_or_agents_md_or_ci_omits_roborazzi_verify_task(self) -> None:
        task = ":app:verifyRoborazziDebug"
        cases = (
            (
                ".githooks/pre-commit",
                (".githooks",),
                f'.githooks/pre-commit: missing required CI task "{task}"',
            ),
            (
                "AGENTS.md",
                (),
                f'AGENTS.md: missing required CI task "{task}"',
            ),
            (
                ".github/workflows/reusable-verify.yml",
                (".github",),
                f'reusable-verify.yml: expected active CI task "{task}" not found in workflow steps',
            ),
        )
        for rel_path, writable_dirs, expected_error in cases:
            with self.subTest(file=rel_path, task=task):
                fixture = self._create_repo_fixture(writable_dirs=writable_dirs)
                target_path = fixture / rel_path
                content = target_path.read_text(encoding="utf-8")
                self.assertIn(task, content)
                target_path.write_text(
                    content.replace(task, "REMOVED_TASK"),
                    encoding="utf-8",
                )

                result = self._run_guardrails(fixture)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn(expected_error, result.stderr)

    def test_fails_when_pre_commit_or_agents_md_or_ci_omits_world_tasks(self) -> None:
        world_tasks = (
            ":world:testDebugUnitTest",
            ":world:lintDebug",
            ":world:lintRelease",
        )
        for task in world_tasks:
            cases = (
                (
                    ".githooks/pre-commit",
                    (".githooks",),
                    f'.githooks/pre-commit: missing required CI task "{task}"',
                ),
                (
                    "AGENTS.md",
                    (),
                    f'AGENTS.md: missing required CI task "{task}"',
                ),
                (
                    ".github/workflows/reusable-verify.yml",
                    (".github",),
                    f'reusable-verify.yml: expected active CI task "{task}" not found in workflow steps',
                ),
            )
            for rel_path, writable_dirs, expected_error in cases:
                with self.subTest(file=rel_path, task=task):
                    fixture = self._create_repo_fixture(writable_dirs=writable_dirs)
                    target_path = fixture / rel_path
                    content = target_path.read_text(encoding="utf-8")
                    self.assertIn(task, content)
                    target_path.write_text(
                        content.replace(task, "REMOVED_TASK"),
                        encoding="utf-8",
                    )

                    result = self._run_guardrails(fixture)
                    self.assertNotEqual(result.returncode, 0)
                    self.assertIn(expected_error, result.stderr)

    def test_fails_when_pre_commit_or_agents_md_or_ci_omits_viewer_data_or_media_audio_tasks(
        self,
    ) -> None:
        module_tasks = (
            ":viewer-data:testDebugUnitTest",
            ":media-audio:testDebugUnitTest",
            ":viewer-data:lintDebug",
            ":media-audio:lintDebug",
            ":viewer-data:lintRelease",
            ":media-audio:lintRelease",
        )
        for task in module_tasks:
            cases = (
                (
                    ".githooks/pre-commit",
                    (".githooks",),
                    f'.githooks/pre-commit: missing required CI task "{task}"',
                ),
                (
                    "AGENTS.md",
                    (),
                    f'AGENTS.md: missing required CI task "{task}"',
                ),
                (
                    ".github/workflows/reusable-verify.yml",
                    (".github",),
                    f'reusable-verify.yml: expected active CI task "{task}" not found in workflow steps',
                ),
            )
            for rel_path, writable_dirs, expected_error in cases:
                with self.subTest(file=rel_path, task=task):
                    fixture = self._create_repo_fixture(writable_dirs=writable_dirs)
                    target_path = fixture / rel_path
                    content = target_path.read_text(encoding="utf-8")
                    self.assertIn(task, content)
                    target_path.write_text(
                        content.replace(task, "REMOVED_TASK"),
                        encoding="utf-8",
                    )

                    result = self._run_guardrails(fixture)
                    self.assertNotEqual(result.returncode, 0)
                    self.assertIn(expected_error, result.stderr)

    def test_fails_when_pre_commit_or_agents_md_or_ci_omits_viewer_contracts_tasks(
        self,
    ) -> None:
        module_tasks = (
            ":viewer-contracts:testDebugUnitTest",
            ":viewer-contracts:lintDebug",
            ":viewer-contracts:lintRelease",
        )
        for task in module_tasks:
            cases = (
                (
                    ".githooks/pre-commit",
                    (".githooks",),
                    f'.githooks/pre-commit: missing required CI task "{task}"',
                ),
                (
                    "AGENTS.md",
                    (),
                    f'AGENTS.md: missing required CI task "{task}"',
                ),
                (
                    ".github/workflows/reusable-verify.yml",
                    (".github",),
                    f'reusable-verify.yml: expected active CI task "{task}" not found in workflow steps',
                ),
            )
            for rel_path, writable_dirs, expected_error in cases:
                with self.subTest(file=rel_path, task=task):
                    fixture = self._create_repo_fixture(writable_dirs=writable_dirs)
                    target_path = fixture / rel_path
                    content = target_path.read_text(encoding="utf-8")
                    self.assertIn(task, content)
                    target_path.write_text(
                        content.replace(task, "REMOVED_TASK"),
                        encoding="utf-8",
                    )

                    result = self._run_guardrails(fixture)
                    self.assertNotEqual(result.returncode, 0)
                    self.assertIn(expected_error, result.stderr)

    def test_fails_when_agents_md_omits_benchmark_task_or_results_dir(self) -> None:
        cases = (
            (
                " :world:benchmarkTest ",
                " ",
                "AGENTS.md: JVM benchmark command must include :world:benchmarkTest",
            ),
            (
                " --results-dir world/build/reports/benchmarks ",
                " ",
                "AGENTS.md: JVM benchmark command must include --results-dir world/build/reports/benchmarks",
            ),
        )
        for target, replacement, expected_error in cases:
            with self.subTest(target=target.strip()):
                fixture = self._create_repo_fixture()
                agents_path = fixture / "AGENTS.md"
                content = agents_path.read_text(encoding="utf-8")
                self.assertIn(target, content)
                agents_path.write_text(
                    content.replace(target, replacement, 1),
                    encoding="utf-8",
                )

                result = self._run_guardrails(fixture)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn(expected_error, result.stderr)

    def test_accepts_multiline_backslash_continuation_in_agents_md_benchmark_command(self) -> None:
        fixture = self._create_repo_fixture()
        agents_path = fixture / "AGENTS.md"
        content = agents_path.read_text(encoding="utf-8")
        target = " :world:benchmarkTest "
        self.assertIn(target, content)
        updated_content = content.replace(target, " \\\n    :world:benchmarkTest ", 1)
        agents_path.write_text(updated_content, encoding="utf-8")

        result = self._run_guardrails(fixture)
        self.assertEqual(
            result.returncode,
            0,
            f"Expected backslash-continued benchmark command to pass:\n{result.stderr}",
        )

    def test_fails_when_agents_md_has_stale_or_missing_gradle_wrapper_version(self) -> None:
        wrapper_props = (REPO_ROOT / "gradle/wrapper/gradle-wrapper.properties").read_text(
            encoding="utf-8"
        )
        match = re.search(r"gradle-(\d+\.\d+(?:\.\d+)?)-(?:bin|all)\.zip", wrapper_props)
        self.assertIsNotNone(match)
        assert match is not None
        pinned_version = match.group(1)
        expected_label = f"Gradle {pinned_version}"
        stale_label = "Gradle 9.9.3" if pinned_version != "9.9.3" else "Gradle 9.9.2"

        with self.subTest(case="stale_version_replaces_pinned"):
            fixture = self._create_repo_fixture()
            agents_path = fixture / "AGENTS.md"
            content = agents_path.read_text(encoding="utf-8")
            self.assertIn(expected_label, content)
            agents_path.write_text(
                content.replace(expected_label, stale_label),
                encoding="utf-8",
            )

            result = self._run_guardrails(fixture)
            self.assertNotEqual(result.returncode, 0)
            self.assertIn(
                f'AGENTS.md: must document pinned Gradle wrapper version "{expected_label}"',
                result.stderr,
            )
            self.assertIn(
                f'AGENTS.md: references stale Gradle version(s) ["{stale_label}"] (expected "{expected_label}")',
                result.stderr,
            )

        with self.subTest(case="missing_gradle_version"):
            fixture = self._create_repo_fixture()
            agents_path = fixture / "AGENTS.md"
            content = agents_path.read_text(encoding="utf-8")
            agents_path.write_text(
                content.replace(expected_label, "Gradle"),
                encoding="utf-8",
            )

            result = self._run_guardrails(fixture)
            self.assertNotEqual(result.returncode, 0)
            self.assertIn(
                f'AGENTS.md: must document pinned Gradle wrapper version "{expected_label}"',
                result.stderr,
            )

    def test_fails_when_agents_md_omits_roborazzi_record_task(self) -> None:
        fixture = self._create_repo_fixture()
        agents_path = fixture / "AGENTS.md"
        content = agents_path.read_text(encoding="utf-8")
        self.assertIn(":app:recordRoborazziDebug", content)
        agents_path.write_text(
            content.replace(":app:recordRoborazziDebug", "REMOVED_TASK"),
            encoding="utf-8",
        )

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn(
            "AGENTS.md: must document :app:recordRoborazziDebug for regenerating approved Roborazzi snapshot baselines",
            result.stderr,
        )

    def test_fails_when_agents_md_or_pre_commit_omits_roborazzi_only_with_record_task(self) -> None:
        cases = (
            (
                "AGENTS.md",
                (),
                "./gradlew :app:recordRoborazziDebug -Plinkpoint.roborazziOnly=true",
                "./gradlew :app:recordRoborazziDebug",
                "AGENTS.md: :app:recordRoborazziDebug command must include -Plinkpoint.roborazziOnly=true",
            ),
            (
                ".githooks/pre-commit",
                (".githooks",),
                "./gradlew :app:recordRoborazziDebug -Plinkpoint.roborazziOnly=true",
                "./gradlew :app:recordRoborazziDebug",
                ".githooks/pre-commit: :app:recordRoborazziDebug hint must include -Plinkpoint.roborazziOnly=true",
            ),
        )
        for rel_path, writable_dirs, old_snippet, new_snippet, expected_error in cases:
            with self.subTest(file=rel_path):
                fixture = self._create_repo_fixture(writable_dirs=writable_dirs)
                target_path = fixture / rel_path
                content = target_path.read_text(encoding="utf-8")
                self.assertIn(old_snippet, content)
                target_path.write_text(
                    content.replace(old_snippet, new_snippet),
                    encoding="utf-8",
                )

                result = self._run_guardrails(fixture)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn(expected_error, result.stderr)

    def test_fails_when_bare_roborazzi_record_command_sits_beside_flagged_one(self) -> None:
        cases = (
            (
                "AGENTS.md",
                (),
                "\n`./gradlew :app:recordRoborazziDebug`\n",
                "AGENTS.md: :app:recordRoborazziDebug command must include -Plinkpoint.roborazziOnly=true",
            ),
            (
                ".githooks/pre-commit",
                (".githooks",),
                '\necho "./gradlew :app:recordRoborazziDebug"\n',
                ".githooks/pre-commit: :app:recordRoborazziDebug hint must include -Plinkpoint.roborazziOnly=true",
            ),
        )
        for rel_path, writable_dirs, appended, expected_error in cases:
            with self.subTest(file=rel_path):
                fixture = self._create_repo_fixture(writable_dirs=writable_dirs)
                target_path = fixture / rel_path
                content = target_path.read_text(encoding="utf-8")
                # The flagged command stays; only a bare duplicate is added.
                self.assertIn(
                    "./gradlew :app:recordRoborazziDebug -Plinkpoint.roborazziOnly=true",
                    content,
                )
                target_path.write_text(content + appended, encoding="utf-8")

                result = self._run_guardrails(fixture)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn(expected_error, result.stderr)

    def test_fails_when_auto_publish_md_references_stale_setup_gradle_v5(self) -> None:
        fixture = self._create_repo_fixture()
        doc_path = fixture / "docs/AUTO-PUBLISH.md"
        content = doc_path.read_text(encoding="utf-8")
        self.assertIn("gradle/actions/setup-gradle@v6.5.0", content)
        doc_path.write_text(
            content.replace("gradle/actions/setup-gradle@v6.5.0", "gradle/actions/setup-gradle@v5", 1),
            encoding="utf-8",
        )

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn(
            'docs/AUTO-PUBLISH.md: must not reference stale "setup-gradle@v5"',
            result.stderr,
        )

    def test_fails_when_pre_commit_or_agents_md_omits_wear_local_tasks(self) -> None:
        wear_tasks = (
            ":wear:testDebugUnitTest",
            ":wear:checkDebugAarMetadata",
            ":wear:checkReleaseAarMetadata",
            ":wear:lintDebug",
            ":wear:lintRelease",
        )
        for task in wear_tasks:
            for rel_path, writable_dirs in (
                (".githooks/pre-commit", (".githooks",)),
                ("AGENTS.md", ()),
            ):
                with self.subTest(file=rel_path, task=task):
                    fixture = self._create_repo_fixture(writable_dirs=writable_dirs)
                    target_path = fixture / rel_path
                    content = target_path.read_text(encoding="utf-8")
                    self.assertIn(task, content)
                    target_path.write_text(
                        content.replace(task, "REMOVED_WEAR_TASK"),
                        encoding="utf-8",
                    )

                    result = self._run_guardrails(fixture)
                    self.assertNotEqual(result.returncode, 0)
                    self.assertIn(
                        f'{rel_path}: missing required Wear local task "{task}"',
                        result.stderr,
                    )

    def test_fails_when_pre_commit_uses_gnu_grep_p(self) -> None:
        for forbidden_line in (
            "if grep -qUaP '\\xef\\xbf\\xbd\\xef\\xbf\\xbd' foo; then exit 1; fi",
            "if grep -Pqa 'foo' bar; then exit 1; fi",
            "if grep --perl-regexp 'foo' bar; then exit 1; fi",
        ):
            with self.subTest(line=forbidden_line):
                fixture = self._create_repo_fixture(writable_dirs=(".githooks",))
                hook_path = fixture / ".githooks/pre-commit"
                content = hook_path.read_text(encoding="utf-8")
                hook_path.write_text(content + f"\n{forbidden_line}\n", encoding="utf-8")

                result = self._run_guardrails(fixture)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn(
                    ".githooks/pre-commit: must not use non-portable GNU grep -P / --perl-regexp flags",
                    result.stderr,
                )

    def test_no_r8_guardrail_ignores_comments_in_gradle_scripts(self) -> None:
        fixture = self._create_repo_fixture()
        gradle_path = fixture / "app/build.gradle.kts"
        content = gradle_path.read_text(encoding="utf-8")
        comment_probe = (
            "\n// Policy reminder: never set isMinifyEnabled = true or isShrinkResources = true\n"
            "/* Do not add proguardFiles(\"proguard-rules.pro\") or testProguardFile(\"test.pro\") "
            "or minifiedDebug */\n"
        )
        gradle_path.write_text(content + comment_probe, encoding="utf-8")

        result = self._run_guardrails(fixture)
        self.assertEqual(
            result.returncode,
            0,
            msg=f"Expected comments mentioning R8/ProGuard to be ignored.\nstdout:\n{result.stdout}\nstderr:\n{result.stderr}",
        )
        self.assertIn("no-R8 policy verified", result.stdout)

    def test_no_r8_guardrail_rejects_r8_and_proguard_in_gradle_scripts(self) -> None:
        cases = (
            ("isMinifyEnabled = true", "isMinifyEnabled = true"),
            ("isShrinkResources = true", "isShrinkResources = true"),
            ('proguardFiles("proguard-rules.pro")', "proguardFiles"),
            ('testProguardFile("proguard-test-rules.pro")', "testProguardFile"),
            ('create("minifiedDebug") {}', "minifiedDebug"),
        )
        for snippet, expected_fragment in cases:
            with self.subTest(snippet=snippet):
                fixture = self._create_repo_fixture()
                gradle_path = fixture / "app/build.gradle.kts"
                content = gradle_path.read_text(encoding="utf-8")
                target = "            isMinifyEnabled = false\n"
                self.assertIn(target, content)
                gradle_path.write_text(
                    content.replace(target, f"{target}            {snippet}\n", 1),
                    encoding="utf-8",
                )

                result = self._run_guardrails(fixture)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn("app/build.gradle.kts:", result.stderr)
                self.assertIn(expected_fragment, result.stderr)
                self.assertIn("R8 minification and ProGuard rules are prohibited", result.stderr)

    def test_no_r8_guardrail_rejects_pro_files(self) -> None:
        fixture = self._create_repo_fixture()
        pro_path = fixture / "app/proguard-rules.pro"
        pro_path.write_text("-keep class app.linkpoint.** { *; }\n", encoding="utf-8")

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("app/proguard-rules.pro:", result.stderr)
        self.assertIn("R8 minification and ProGuard rules are prohibited", result.stderr)

    def test_no_r8_guardrail_rejects_multiline_settings_and_consumer_proguard_rules(self) -> None:
        cases = (
            ("isMinifyEnabled =\n                true", "isMinifyEnabled = true"),
            ("isMinifyEnabled\n                = true", "isMinifyEnabled = true"),
            ("isShrinkResources =\n                /* comment */\n                true", "isShrinkResources = true"),
            ("setMinifyEnabled(\n                true\n            )", "isMinifyEnabled = true"),
            ('consumerProguardFiles("consumer-rules.txt")', "proguardFiles"),
            ('consumerProguardFile("consumer-single.txt")', "proguardFiles"),
        )
        for snippet, expected_fragment in cases:
            with self.subTest(snippet=snippet):
                fixture = self._create_repo_fixture()
                gradle_path = fixture / "app/build.gradle.kts"
                content = gradle_path.read_text(encoding="utf-8")
                target = "            isMinifyEnabled = false\n"
                self.assertIn(target, content)
                expected_line_no = content[: content.index(target)].count("\n") + 2
                gradle_path.write_text(
                    content.replace(target, f"{target}            {snippet}\n", 1),
                    encoding="utf-8",
                )

                result = self._run_guardrails(fixture)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn(f"app/build.gradle.kts:{expected_line_no}:", result.stderr)
                self.assertIn(expected_fragment, result.stderr)
                self.assertIn("R8 minification and ProGuard rules are prohibited", result.stderr)

    def test_no_r8_guardrail_handles_nested_kotlin_block_comments_and_strings(self) -> None:
        fixture = self._create_repo_fixture()
        gradle_path = fixture / "app/build.gradle.kts"
        content = gradle_path.read_text(encoding="utf-8")
        probe = (
            "\n/* Outer comment\n"
            "   /* Nested Kotlin block comment */\n"
            "   Still commented: isMinifyEnabled = true\n"
            '   consumerProguardFiles("rules.txt")\n'
            "*/\n"
            'val escapedProbe = "escaped \\" /* not a comment"\n'
            'val rawProbe = """/* not a comment // also not */"""\n'
            "/* Unclosed block comment at EOF with isShrinkResources = true\n"
        )
        gradle_path.write_text(content + probe, encoding="utf-8")

        result = self._run_guardrails(fixture)
        self.assertEqual(
            result.returncode,
            0,
            msg=f"Expected nested block comments and string literals to pass.\nstdout:\n{result.stdout}\nstderr:\n{result.stderr}",
        )
        self.assertIn("no-R8 policy verified", result.stdout)

        # Verify /* inside string literals does not swallow a real violation after the string.
        violation_probe = (
            '\nval escapedProbe = "escaped \\" /* not a comment"\n'
            'val rawProbe = """/* not a comment """\n'
            "isMinifyEnabled = true\n"
        )
        gradle_path.write_text(content + violation_probe, encoding="utf-8")
        result_violation = self._run_guardrails(fixture)
        self.assertNotEqual(result_violation.returncode, 0)
        self.assertIn("isMinifyEnabled = true", result_violation.stderr)

    def test_no_r8_guardrail_rejects_gitignored_pro_files_in_git_checkout(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=FIXTURE_DIRS)
        subprocess.run(["git", "init"], cwd=fixture, check=True, capture_output=True, text=True)
        subprocess.run(["git", "add", "-A"], cwd=fixture, check=True, capture_output=True, text=True)

        (fixture / ".gitignore").write_text("*.pro\n", encoding="utf-8")
        pro_path = fixture / "app/local-ignored.pro"
        pro_path.write_text("-keep class app.linkpoint.** { *; }\n", encoding="utf-8")

        ignore_check = subprocess.run(
            ["git", "check-ignore", "app/local-ignored.pro"],
            cwd=fixture,
            capture_output=True,
            text=True,
            check=False,
        )
        self.assertEqual(ignore_check.returncode, 0, msg="Expected app/local-ignored.pro to be gitignored")

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("app/local-ignored.pro:", result.stderr)
        self.assertIn("R8 minification and ProGuard rules are prohibited", result.stderr)

    def test_no_r8_guardrail_rejects_r8_audit_and_minified_debug_in_workflows(self) -> None:
        cases = (
            (
                ".github/workflows/publish.yml",
                "      - name: Bad R8 audit\n        run: ./tools/ci/audit_r8_outputs.py\n",
                "audit_r8_outputs.py",
            ),
            (
                ".github/workflows/reusable-verify.yml",
                "      - name: Bad minifiedDebug\n        run: ./gradlew -Plinkpoint.testBuildType=minifiedDebug\n",
                "minifiedDebug",
            ),
        )
        for rel_wf, snippet, expected_fragment in cases:
            with self.subTest(workflow=rel_wf, fragment=expected_fragment):
                fixture = self._create_repo_fixture(writable_dirs=(".github",))
                wf_path = fixture / rel_wf
                content = wf_path.read_text(encoding="utf-8")
                wf_path.write_text(content + "\n" + snippet, encoding="utf-8")

                result = self._run_guardrails(fixture)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn(f"{rel_wf}:", result.stderr)
                self.assertIn(expected_fragment, result.stderr)
                self.assertIn("R8 minification and ProGuard rules are prohibited", result.stderr)

    def test_no_r8_guardrail_rejects_postprocessing_flags_and_allows_false_or_comments(self) -> None:
        positive_cases = (
            "isRemoveUnusedCode = true",
            "isObfuscate = true",
            "isRemoveUnusedResources = true",
            "isOptimizeCode = true",
            "removeUnusedCode true",
            "obfuscate true",
            "removeUnusedResources true",
            "optimizeCode true",
            "isObfuscate =\n                true",
            "isRemoveUnusedCode\n                = true",
            "isOptimizeCode =\n                /* comment */\n                true",
            "setObfuscate(\n                true\n            )",
        )
        for snippet in positive_cases:
            with self.subTest(positive=snippet):
                fixture = self._create_repo_fixture()
                gradle_path = fixture / "app/build.gradle.kts"
                content = gradle_path.read_text(encoding="utf-8")
                target = "            isMinifyEnabled = false\n"
                self.assertIn(target, content)
                gradle_path.write_text(
                    content.replace(target, f"{target}            {snippet}\n", 1),
                    encoding="utf-8",
                )

                result = self._run_guardrails(fixture)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn("app/build.gradle.kts:", result.stderr)
                self.assertIn("postprocessing", result.stderr)
                self.assertIn("R8 minification and ProGuard rules are prohibited", result.stderr)

        fixture = self._create_repo_fixture()
        gradle_path = fixture / "app/build.gradle.kts"
        content = gradle_path.read_text(encoding="utf-8")
        safe_probe = (
            "\n// Never set isObfuscate = true or isRemoveUnusedCode = true\n"
            "/* removeUnusedResources = true; optimizeCode = true */\n"
            "val postprocessingFalse = \"\"\"\n"
            "    isRemoveUnusedCode = false\n"
            "    isObfuscate = false\n"
            "    isRemoveUnusedResources = false\n"
            "    isOptimizeCode = false\n"
            "    removeUnusedCode false\n"
            "    obfuscate false\n"
            "    removeUnusedResources false\n"
            "    optimizeCode false\n"
            "\"\"\"\n"
        )
        gradle_path.write_text(content + safe_probe, encoding="utf-8")
        result = self._run_guardrails(fixture)
        self.assertEqual(
            result.returncode,
            0,
            msg=f"Expected false/commented postprocessing flags to pass.\nstdout:\n{result.stdout}\nstderr:\n{result.stderr}",
        )
        self.assertIn("no-R8 policy verified", result.stdout)

    def test_no_r8_guardrail_rejects_standalone_get_default_proguard_file(self) -> None:
        positive_cases = (
            'val rules = getDefaultProguardFile("proguard-android-optimize.txt")',
            'val rules = getDefaultProguardFile(\n                "proguard-android.txt"\n            )',
        )
        for snippet in positive_cases:
            with self.subTest(positive=snippet):
                fixture = self._create_repo_fixture()
                gradle_path = fixture / "app/build.gradle.kts"
                content = gradle_path.read_text(encoding="utf-8")
                target = "            isMinifyEnabled = false\n"
                self.assertIn(target, content)
                gradle_path.write_text(
                    content.replace(target, f"{target}            {snippet}\n", 1),
                    encoding="utf-8",
                )

                result = self._run_guardrails(fixture)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn("app/build.gradle.kts:", result.stderr)
                self.assertIn("getDefaultProguardFile", result.stderr)
                self.assertIn("R8 minification and ProGuard rules are prohibited", result.stderr)

        fixture = self._create_repo_fixture()
        gradle_path = fixture / "app/build.gradle.kts"
        content = gradle_path.read_text(encoding="utf-8")
        comment_probe = (
            '\n// Do not call getDefaultProguardFile("proguard-android-optimize.txt")\n'
            '/* getDefaultProguardFile("proguard-android.txt") */\n'
        )
        gradle_path.write_text(content + comment_probe, encoding="utf-8")
        result = self._run_guardrails(fixture)
        self.assertEqual(
            result.returncode,
            0,
            msg=f"Expected commented getDefaultProguardFile to pass.\nstdout:\n{result.stdout}\nstderr:\n{result.stderr}",
        )
        self.assertIn("no-R8 policy verified", result.stdout)

    def test_no_r8_guardrail_rejects_mapping_and_retrace_in_workflows(self) -> None:
        positive_cases = (
            (
                ".github/workflows/publish.yml",
                "      - name: Upload mapping\n        run: cp app/build/outputs/mapping/release/mapping.txt dist/\n",
                "mapping.txt",
            ),
            (
                ".github/workflows/publish.yml",
                "      - name: Upload mapping archive\n        run: zip -j mapping.zip dist/out\n",
                "mapping.zip",
            ),
            (
                ".github/workflows/reusable-verify.yml",
                "      - name: Deobfuscate\n        run: retrace stacktrace.txt\n",
                "retrace",
            ),
            (
                ".github/workflows/reusable-verify.yml",
                "      - name: Deobfuscate uppercase\n        run: ReTrace.sh stacktrace.txt\n",
                "retrace",
            ),
        )
        for rel_wf, snippet, expected_fragment in positive_cases:
            with self.subTest(workflow=rel_wf, fragment=expected_fragment):
                fixture = self._create_repo_fixture(writable_dirs=(".github",))
                wf_path = fixture / rel_wf
                content = wf_path.read_text(encoding="utf-8")
                wf_path.write_text(content + "\n" + snippet, encoding="utf-8")

                result = self._run_guardrails(fixture)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn(f"{rel_wf}:", result.stderr)
                self.assertIn(expected_fragment, result.stderr)
                self.assertIn("R8 minification and ProGuard rules are prohibited", result.stderr)

        fixture = self._create_repo_fixture(writable_dirs=(".github",))
        wf_path = fixture / ".github/workflows/publish.yml"
        content = wf_path.read_text(encoding="utf-8")
        safe_snippet = (
            "\n      # Do not upload mapping.txt, mapping.zip, or invoke retrace\n"
            "      - name: Check retraceable diagnostics\n"
            "        run: echo \"retracing disabled for unminified builds\"\n"
        )
        wf_path.write_text(content + safe_snippet, encoding="utf-8")
        result = self._run_guardrails(fixture)
        self.assertEqual(
            result.returncode,
            0,
            msg=f"Expected workflow comments and non-word-bounded retrace words to pass.\nstdout:\n{result.stdout}\nstderr:\n{result.stderr}",
        )
        self.assertIn("no-R8 policy verified", result.stdout)

    def test_no_r8_guardrail_rejects_enable_r8_in_gradle_properties_and_ignores_comments(self) -> None:
        positive_cases = (
            ("gradle.properties", "android.enableR8=true\n", "android.enableR8"),
            ("gradle.properties", "android.enableR8.fullMode=true\n", "android.enableR8.fullMode"),
            (
                "gradle.properties",
                "  android.enableR8.optimizedResourceShrinking = true\n",
                "android.enableR8.optimizedResourceShrinking",
            ),
            ("app/gradle.properties", "android.enableR8.fullMode: false\n", "android.enableR8.fullMode"),
        )
        for rel_prop, line, expected_prop in positive_cases:
            with self.subTest(prop_file=rel_prop, prop=expected_prop):
                fixture = self._create_repo_fixture()
                prop_path = fixture / rel_prop
                existing = prop_path.read_text(encoding="utf-8") if prop_path.exists() else ""
                prop_path.write_text(existing + "\n" + line, encoding="utf-8")

                result = self._run_guardrails(fixture)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn(f"{rel_prop}:", result.stderr)
                self.assertIn(expected_prop, result.stderr)
                self.assertIn("R8 minification and ProGuard rules are prohibited", result.stderr)

        fixture = self._create_repo_fixture()
        prop_path = fixture / "gradle.properties"
        existing = prop_path.read_text(encoding="utf-8")
        comment_probe = (
            "\n# android.enableR8.fullMode=true\n"
            "  # android.enableR8=true\n"
            "! android.enableR8.optimizedResourceShrinking=true\n"
            "  !android.enableR8.fullMode=false\n"
        )
        prop_path.write_text(existing + comment_probe, encoding="utf-8")
        result = self._run_guardrails(fixture)
        self.assertEqual(
            result.returncode,
            0,
            msg=f"Expected # and ! comments in gradle.properties to be ignored.\nstdout:\n{result.stdout}\nstderr:\n{result.stderr}",
        )
        self.assertIn("no-R8 policy verified", result.stdout)

    def test_no_r8_guardrail_rejects_r8_and_proguard_in_build_logic_and_ignores_comments(self) -> None:
        plugin_rel = "build-logic/src/main/kotlin/app/linkpoint/buildlogic/AndroidLibraryConventionPlugin.kt"
        positive_cases = (
            ("isMinifyEnabled = true", "isMinifyEnabled = true"),
            ('consumerProguardFiles("consumer-rules.txt")', "proguardFiles"),
        )
        for snippet, expected_fragment in positive_cases:
            with self.subTest(snippet=snippet):
                fixture = self._create_repo_fixture()
                plugin_path = fixture / plugin_rel
                content = plugin_path.read_text(encoding="utf-8")
                target = "            android.defaultConfig {\n"
                self.assertIn(target, content)
                plugin_path.write_text(
                    content.replace(target, f"{target}                {snippet}\n", 1),
                    encoding="utf-8",
                )

                result = self._run_guardrails(fixture)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn(f"{plugin_rel}:", result.stderr)
                self.assertIn(expected_fragment, result.stderr)
                self.assertIn("R8 minification and ProGuard rules are prohibited", result.stderr)

        fixture = self._create_repo_fixture()
        plugin_path = fixture / plugin_rel
        content = plugin_path.read_text(encoding="utf-8")
        comment_probe = (
            "\n// Policy reminder: never set isMinifyEnabled = true\n"
            "/* Outer comment\n"
            "   /* Nested Kotlin block comment */\n"
            '   consumerProguardFiles("consumer-rules.txt")\n'
            "*/\n"
        )
        plugin_path.write_text(content + comment_probe, encoding="utf-8")
        result = self._run_guardrails(fixture)
        self.assertEqual(
            result.returncode,
            0,
            msg=f"Expected comments in build-logic sources to be ignored.\nstdout:\n{result.stdout}\nstderr:\n{result.stderr}",
        )
        self.assertIn("no-R8 policy verified", result.stdout)

    def test_no_r8_guardrail_rejects_r8_references_in_composite_actions_and_ignores_comments(self) -> None:
        action_rel = ".github/actions/setup-gradle-config-cache/action.yml"
        positive_cases = (
            (
                "    - name: Upload mapping\n      shell: bash\n      run: cp app/build/outputs/mapping/release/mapping.txt dist/\n",
                "mapping.txt",
            ),
            (
                "    - name: Deobfuscate\n      shell: bash\n      run: retrace stacktrace.txt\n",
                "retrace",
            ),
        )
        for snippet, expected_fragment in positive_cases:
            with self.subTest(fragment=expected_fragment):
                fixture = self._create_repo_fixture(writable_dirs=(".github",))
                action_path = fixture / action_rel
                content = action_path.read_text(encoding="utf-8")
                action_path.write_text(content + "\n" + snippet, encoding="utf-8")

                result = self._run_guardrails(fixture)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn(f"{action_rel}:", result.stderr)
                self.assertIn(expected_fragment, result.stderr)
                self.assertIn("R8 minification and ProGuard rules are prohibited", result.stderr)

        fixture = self._create_repo_fixture(writable_dirs=(".github",))
        action_path = fixture / action_rel
        content = action_path.read_text(encoding="utf-8")
        comment_probe = (
            "\n    # Policy reminder: never invoke retrace or publish mapping.txt\n"
        )
        action_path.write_text(content + comment_probe, encoding="utf-8")
        result = self._run_guardrails(fixture)
        self.assertEqual(
            result.returncode,
            0,
            msg=f"Expected comments in composite actions to be ignored.\nstdout:\n{result.stdout}\nstderr:\n{result.stderr}",
        )
        self.assertIn("no-R8 policy verified", result.stdout)

    def test_fails_when_install_libgdiplus_script_is_not_executable(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=("tools/opensim",))
        script_path = fixture / "tools/opensim/install_libgdiplus.sh"
        script_path.chmod(script_path.stat().st_mode & ~(stat.S_IXUSR | stat.S_IXGRP | stat.S_IXOTH))

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("'tools/opensim/install_libgdiplus.sh' is not executable on disk", result.stderr)

    def test_fails_when_workflow_invokes_bare_apt_get(self) -> None:
        cases = (
            (
                ".github/workflows/reusable-opensim-live.yml",
                "        run: ./tools/opensim/install_libgdiplus.sh\n",
                "        run: |\n          sudo apt-get update\n          sudo apt-get install -y libgdiplus\n",
                "reusable-opensim-live.yml",
            ),
            (
                ".github/workflows/reusable-verify.yml",
                "      - name: Verify repository guardrails\n",
                "      - name: Bad apt step\n        run: apt-get install -y curl\n      - name: Verify repository guardrails\n",
                "reusable-verify.yml",
            ),
        )
        for rel_wf, target, replacement, wf_label in cases:
            with self.subTest(workflow=rel_wf):
                fixture = self._create_repo_fixture(writable_dirs=(".github",))
                wf_path = fixture / rel_wf
                content = wf_path.read_text(encoding="utf-8")
                self.assertIn(target, content)
                wf_path.write_text(content.replace(target, replacement, 1), encoding="utf-8")

                result = self._run_guardrails(fixture)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn(wf_label, result.stderr)
                self.assertIn("bare apt-get invocation is forbidden in workflows", result.stderr)

    def test_passes_when_workflow_comment_mentions_apt_get(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=(".github",))
        wf_path = fixture / ".github/workflows/reusable-opensim-live.yml"
        content = wf_path.read_text(encoding="utf-8")
        target = "        run: ./tools/opensim/install_libgdiplus.sh\n"
        replacement = (
            "        run: |\n"
            "          # Use helper instead of bare apt-get install\n"
            "          ./tools/opensim/install_libgdiplus.sh\n"
        )
        self.assertIn(target, content)
        wf_path.write_text(content.replace(target, replacement, 1), encoding="utf-8")

        result = self._run_guardrails(fixture)
        self.assertEqual(
            result.returncode,
            0,
            msg=f"Expected exit code 0 when apt-get appears only in a shell comment.\nstdout:\n{result.stdout}\nstderr:\n{result.stderr}",
        )


    def test_fails_when_ruleset_sync_workflow_is_missing(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=(".github",))
        (fixture / ".github/workflows/ruleset-sync.yml").unlink()

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("ruleset-sync.yml: file not found", result.stderr)

    def test_fails_when_ruleset_sync_adds_automatic_trigger(self) -> None:
        for extra_trigger in ("push:\n    branches:\n      - main\n", "pull_request:\n"):
            with self.subTest(extra_trigger=extra_trigger.splitlines()[0]):
                fixture = self._create_repo_fixture(writable_dirs=(".github",))
                wf_path = fixture / ".github/workflows/ruleset-sync.yml"
                content = wf_path.read_text(encoding="utf-8")
                target = "on:\n  workflow_dispatch:\n"
                replacement = f"on:\n  {extra_trigger}  workflow_dispatch:\n"
                self.assertIn(target, content)
                wf_path.write_text(content.replace(target, replacement, 1), encoding="utf-8")

                result = self._run_guardrails(fixture)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn("ruleset-sync.yml: must declare only workflow_dispatch trigger", result.stderr)

    def test_fails_when_ruleset_sync_defaults_dry_run_to_false(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=(".github",))
        wf_path = fixture / ".github/workflows/ruleset-sync.yml"
        content = wf_path.read_text(encoding="utf-8")
        target = "        default: true\n"
        replacement = "        default: false\n"
        self.assertIn(target, content)
        wf_path.write_text(content.replace(target, replacement, 1), encoding="utf-8")

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("ruleset-sync.yml: workflow_dispatch.inputs.dry_run.default must be true", result.stderr)

    def test_fails_when_ruleset_sync_drops_main_ref_guard(self) -> None:
        cases = (
            ("dry-run", "    if: github.ref == 'refs/heads/main'\n", ""),
            (
                "apply-rulesets",
                "    if: github.ref == 'refs/heads/main' && inputs.dry_run == false\n",
                "    if: inputs.dry_run == false\n",
            ),
        )
        for job_id, target, replacement in cases:
            with self.subTest(job_id=job_id):
                fixture = self._create_repo_fixture(writable_dirs=(".github",))
                wf_path = fixture / ".github/workflows/ruleset-sync.yml"
                content = wf_path.read_text(encoding="utf-8")
                self.assertIn(target, content)
                wf_path.write_text(content.replace(target, replacement, 1), encoding="utf-8")

                result = self._run_guardrails(fixture)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn(
                    f"ruleset-sync.yml (job {job_id}): must restrict execution to refs/heads/main",
                    result.stderr,
                )

    def test_fails_when_ruleset_sync_drops_ruleset_admin_environment(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=(".github",))
        wf_path = fixture / ".github/workflows/ruleset-sync.yml"
        content = wf_path.read_text(encoding="utf-8")
        target = "    environment: ruleset-admin\n"
        self.assertIn(target, content)
        wf_path.write_text(content.replace(target, "", 1), encoding="utf-8")

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn(
            "ruleset-sync.yml (job apply-rulesets): must target environment: ruleset-admin",
            result.stderr,
        )

    def test_fails_when_ruleset_sync_uses_unpinned_action(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=(".github",))
        wf_path = fixture / ".github/workflows/ruleset-sync.yml"
        content = wf_path.read_text(encoding="utf-8")
        updated, count = re.subn(
            r"uses:\s*actions/checkout@[0-9a-fA-F]{40}[^\n]*",
            "uses: actions/checkout@v5",
            content,
            count=1,
        )
        self.assertEqual(
            count,
            1,
            "Expected at least one SHA-pinned actions/checkout step in ruleset-sync.yml",
        )
        wf_path.write_text(updated, encoding="utf-8")

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("unpinned action reference", result.stderr)

    def test_fails_when_ruleset_sync_broadens_top_level_permissions(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=(".github",))
        wf_path = fixture / ".github/workflows/ruleset-sync.yml"
        content = wf_path.read_text(encoding="utf-8")
        target = "permissions:\n  contents: read\n"
        replacement = "permissions:\n  contents: write\n"
        self.assertIn(target, content)
        wf_path.write_text(content.replace(target, replacement, 1), encoding="utf-8")

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("ruleset-sync.yml: top-level permissions must be {contents: read}", result.stderr)

    def test_fails_when_ruleset_sync_drops_phase_input_or_phase1_option(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=(".github",))
        wf_path = fixture / ".github/workflows/ruleset-sync.yml"
        content = wf_path.read_text(encoding="utf-8")
        target = "          - phase1\n"
        self.assertIn(target, content)
        wf_path.write_text(content.replace(target, "", 1), encoding="utf-8")

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("ruleset-sync.yml: workflow_dispatch.inputs.phase.options must be", result.stderr)

    def test_fails_when_revyl_pr_review_contains_secret_placeholder(self) -> None:
        fixture = self._create_repo_fixture()
        revyl_cfg = fixture / ".revyl/config.yaml"
        content = revyl_cfg.read_text(encoding="utf-8")
        mutated = content + "            Use {{global.TEST_PASSWORD}} to sign in.\n"
        revyl_cfg.write_text(mutated, encoding="utf-8")

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("check_revyl_config error:", result.stderr)
        self.assertIn("{{global.TEST_PASSWORD}}", result.stderr)

    def test_fails_when_wear_gradle_reintroduces_hardcoded_2g_heap(self) -> None:
        fixture = self._create_repo_fixture()
        wear_gradle = fixture / "wear/build.gradle.kts"
        content = wear_gradle.read_text(encoding="utf-8")
        target = "test.maxHeapSize = wearTestMaxHeapSize"
        self.assertIn(target, content)
        wear_gradle.write_text(
            content.replace(target, 'test.maxHeapSize = "2g"', 1),
            encoding="utf-8",
        )

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn('must not hardcode maxHeapSize = "2g"', result.stderr)

    def test_fails_when_wear_gradle_reads_available_processors_outside_do_first(self) -> None:
        fixture = self._create_repo_fixture()
        wear_gradle = fixture / "wear/build.gradle.kts"
        content = wear_gradle.read_text(encoding="utf-8")
        target = "test.enabled = hasWearUnitTestSources"
        self.assertIn(target, content)
        wear_gradle.write_text(
            content.replace(
                target,
                target + "\n            test.maxParallelForks = (Runtime.getRuntime().availableProcessors() / 2).coerceAtLeast(1)",
                1,
            ),
            encoding="utf-8",
        )

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("availableProcessors() must be evaluated inside doFirst", result.stderr)

    def test_fails_when_wear_gradle_omits_g1gc_or_max_test_forks(self) -> None:
        cases = (
            ("configureTestWorkerIsolation(", "noopIsolation(", "configureTestWorkerIsolation"),
            ('"linkpoint.maxTestForks"', '"linkpoint.otherProp"', "-Plinkpoint.maxTestForks support"),
        )
        for target, replacement, expected_err in cases:
            with self.subTest(expected_err=expected_err):
                fixture = self._create_repo_fixture()
                wear_gradle = fixture / "wear/build.gradle.kts"
                content = wear_gradle.read_text(encoding="utf-8")
                self.assertIn(target, content)
                wear_gradle.write_text(
                    content.replace(target, replacement),
                    encoding="utf-8",
                )

                result = self._run_guardrails(fixture)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn(expected_err, result.stderr)

    def test_extracted_module_unit_test_memory_and_fork_guardrails(self) -> None:
        modules = (
            (
                ":world",
                "world/build.gradle.kts",
                "linkpoint.worldTestMaxParallelForks",
                "linkpoint.worldTestMaxHeapSize",
            ),
            (
                ":viewer-contracts",
                "viewer-contracts/build.gradle.kts",
                "linkpoint.viewerContractsTestMaxParallelForks",
                "linkpoint.viewerContractsTestMaxHeapSize",
            ),
            (
                ":viewer-data",
                "viewer-data/build.gradle.kts",
                "linkpoint.viewerDataTestMaxParallelForks",
                "linkpoint.viewerDataTestMaxHeapSize",
            ),
            (
                ":media-audio",
                "media-audio/build.gradle.kts",
                "linkpoint.mediaAudioTestMaxParallelForks",
                "linkpoint.mediaAudioTestMaxHeapSize",
            ),
            (
                ":viewer-host",
                "viewer-host/build.gradle.kts",
                "linkpoint.viewerHostTestMaxParallelForks",
                "linkpoint.viewerHostTestMaxHeapSize",
            ),
            (
                ":viewer-theme",
                "viewer-theme/build.gradle.kts",
                "linkpoint.viewerThemeTestMaxParallelForks",
                "linkpoint.viewerThemeTestMaxHeapSize",
            ),
            (
                ":viewer-ui-state",
                "viewer-ui-state/build.gradle.kts",
                "linkpoint.viewerUiStateTestMaxParallelForks",
                "linkpoint.viewerUiStateTestMaxHeapSize",
            ),
        )
        for module_name, rel_path, fork_prop, heap_prop in modules:
            with self.subTest(module=module_name, case="rejects_hardcoded_2g_heap"):
                fixture = self._create_repo_fixture()
                gradle_path = fixture / rel_path
                content = gradle_path.read_text(encoding="utf-8")
                gradle_path.write_text(
                    content + '\ntasks.withType<Test>().configureEach { maxHeapSize = "2g" }\n',
                    encoding="utf-8",
                )
                result = self._run_guardrails(fixture)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn(f"{rel_path}:", result.stderr)
                self.assertIn('must not hardcode maxHeapSize = "2g"', result.stderr)

            with self.subTest(module=module_name, case="rejects_available_processors_outside_do_first"):
                fixture = self._create_repo_fixture()
                gradle_path = fixture / rel_path
                content = gradle_path.read_text(encoding="utf-8")
                gradle_path.write_text(
                    content
                    + "\ntasks.withType<Test>().configureEach { maxParallelForks = (Runtime.getRuntime().availableProcessors() / 2).coerceAtLeast(1) }\n",
                    encoding="utf-8",
                )
                result = self._run_guardrails(fixture)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn(f"{rel_path}:", result.stderr)
                self.assertIn("availableProcessors() must be evaluated inside doFirst", result.stderr)

            with self.subTest(module=module_name, case="rejects_removing_convention_plugin_without_inline_flags"):
                fixture = self._create_repo_fixture()
                gradle_path = fixture / rel_path
                content = gradle_path.read_text(encoding="utf-8")
                self.assertIn('id("linkpoint.android-library")', content)
                updated = content.replace('id("linkpoint.android-library")', "", 1)
                updated = updated.replace('id("linkpoint.android-library-robolectric")', "", 1)
                gradle_path.write_text(
                    updated,
                    encoding="utf-8",
                )
                result = self._run_guardrails(fixture)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn(f"{rel_path}:", result.stderr)
                self.assertIn("configureTestWorkerIsolation", result.stderr)

            with self.subTest(module=module_name, case="skips_when_gradle_is_absent"):
                fixture = self._create_repo_fixture()
                (fixture / rel_path).unlink()
                result = self._run_guardrails(fixture)
                self.assertEqual(
                    result.returncode,
                    0,
                    msg=f"Expected exit code 0.\nstdout:\n{result.stdout}\nstderr:\n{result.stderr}",
                )
                self.assertIn(
                    f"{rel_path} not present; skipping {module_name} unit test guardrail.",
                    result.stdout,
                )

        plugin_rel = "build-logic/src/main/kotlin/app/linkpoint/buildlogic/AndroidLibraryConventionPlugin.kt"
        with self.subTest(plugin=plugin_rel, case="rejects_hardcoded_2g_heap"):
            fixture = self._create_repo_fixture()
            plugin_path = fixture / plugin_rel
            content = plugin_path.read_text(encoding="utf-8")
            self.assertIn("test.maxHeapSize = testMaxHeapSize", content)
            plugin_path.write_text(
                content.replace("test.maxHeapSize = testMaxHeapSize", 'test.maxHeapSize = "2g"', 1),
                encoding="utf-8",
            )
            result = self._run_guardrails(fixture)
            self.assertNotEqual(result.returncode, 0)
            self.assertIn(f"{plugin_rel}:", result.stderr)
            self.assertIn('must not hardcode maxHeapSize = "2g"', result.stderr)

        with self.subTest(plugin=plugin_rel, case="rejects_available_processors_outside_do_first"):
            fixture = self._create_repo_fixture()
            plugin_path = fixture / plugin_rel
            content = plugin_path.read_text(encoding="utf-8")
            self.assertIn("test.enabled = hasModuleTestSources", content)
            plugin_path.write_text(
                content.replace(
                    "test.enabled = hasModuleTestSources",
                    "test.enabled = hasModuleTestSources\n                    test.maxParallelForks = (Runtime.getRuntime().availableProcessors() / 2).coerceAtLeast(1)",
                    1,
                ),
                encoding="utf-8",
            )
            result = self._run_guardrails(fixture)
            self.assertNotEqual(result.returncode, 0)
            self.assertIn(f"{plugin_rel}:", result.stderr)
            self.assertIn("availableProcessors() must be evaluated inside doFirst", result.stderr)

        for target, replacement, expected_err in (
            ("configureTestWorkerIsolation(", "noopIsolation(", "configureTestWorkerIsolation"),
            (
                "DEFAULT_JVM_UNIT_TEST_MAX_METASPACE_SIZE",
                "DEFAULT_OTHER_METASPACE_SIZE",
                "512m",
            ),
            ('"linkpoint.maxTestForks"', '"linkpoint.otherProp"', "-Plinkpoint.maxTestForks support"),
            (
                '"linkpoint.${camelModuleName}TestMaxParallelForks"',
                '"linkpoint.otherProp"',
                "per-module TestMaxParallelForks support",
            ),
            (
                '"linkpoint.${camelModuleName}TestMaxHeapSize"',
                '"linkpoint.otherProp"',
                "per-module TestMaxHeapSize support",
            ),
        ):
            with self.subTest(plugin=plugin_rel, case=expected_err):
                fixture = self._create_repo_fixture()
                plugin_path = fixture / plugin_rel
                content = plugin_path.read_text(encoding="utf-8")
                self.assertIn(target, content)
                plugin_path.write_text(content.replace(target, replacement), encoding="utf-8")
                result = self._run_guardrails(fixture)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn(f"{plugin_rel}:", result.stderr)
                self.assertIn(expected_err, result.stderr)

        robo_plugin_rel = "build-logic/src/main/kotlin/app/linkpoint/buildlogic/AndroidLibraryRobolectricConventionPlugin.kt"
        for target, replacement, expected_err in (
            ("configureTestWorkerIsolation(", "noopIsolation(", "configureTestWorkerIsolation"),
            (
                "DEFAULT_ANDROID_UNIT_TEST_MAX_METASPACE_SIZE",
                "DEFAULT_JVM_UNIT_TEST_MAX_METASPACE_SIZE",
                "1024m",
            ),
            (
                '"linkpoint.${camelModuleName}TestMaxHeapSize"',
                '"linkpoint.otherProp"',
                "per-module TestMaxHeapSize support",
            ),
        ):
            with self.subTest(plugin=robo_plugin_rel, case=expected_err):
                fixture = self._create_repo_fixture()
                plugin_path = fixture / robo_plugin_rel
                content = plugin_path.read_text(encoding="utf-8")
                self.assertIn(target, content)
                plugin_path.write_text(content.replace(target, replacement), encoding="utf-8")
                result = self._run_guardrails(fixture)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn(f"{robo_plugin_rel}:", result.stderr)
                self.assertIn(expected_err, result.stderr)

    def test_fails_when_android_module_with_unit_tests_omits_robolectric_test_limiter(self) -> None:
        with self.subTest(case="direct_module_omits_plugin"):
            fixture = self._create_repo_fixture()
            app_gradle = fixture / "app/build.gradle.kts"
            content = app_gradle.read_text(encoding="utf-8")
            target = '    id("linkpoint.robolectric-test-limiter")\n'
            self.assertIn(target, content)
            app_gradle.write_text(content.replace(target, "", 1), encoding="utf-8")

            result = self._run_guardrails(fixture)
            self.assertNotEqual(result.returncode, 0)
            self.assertIn("app/build.gradle.kts:", result.stderr)
            self.assertIn('id("linkpoint.robolectric-test-limiter")', result.stderr)

        with self.subTest(case="commented_out_plugin_does_not_satisfy_guardrail"):
            fixture = self._create_repo_fixture()
            app_gradle = fixture / "app/build.gradle.kts"
            content = app_gradle.read_text(encoding="utf-8")
            target = '    id("linkpoint.robolectric-test-limiter")'
            self.assertIn(target, content)
            app_gradle.write_text(
                content.replace(target, '    // id("linkpoint.robolectric-test-limiter")', 1),
                encoding="utf-8",
            )

            result = self._run_guardrails(fixture)
            self.assertNotEqual(result.returncode, 0)
            self.assertIn("app/build.gradle.kts:", result.stderr)
            self.assertIn('id("linkpoint.robolectric-test-limiter")', result.stderr)

        with self.subTest(case="android_library_module_with_src_test_omits_limiter"):
            fixture = self._create_repo_fixture()
            world_guardrail_stub = (
                fixture
                / "world/src/test/kotlin/app/linkpoint/viewer/world/NoWallClockPollingGuardrailTest.kt"
            )
            world_guardrail_stub.parent.mkdir(parents=True, exist_ok=True)
            world_guardrail_stub.write_text(
                _stub_polling_guardrail_test("world", "app.linkpoint.viewer.world"),
                encoding="utf-8",
            )
            world_gradle = fixture / "world/build.gradle.kts"
            content = world_gradle.read_text(encoding="utf-8")
            target = '    id("linkpoint.android-library")\n'
            robo_target = '    id("linkpoint.android-library-robolectric")\n'
            self.assertIn(target, content)
            self.assertIn(robo_target, content)
            inline_worker_tokens = (
                "\n"
                '// Inline worker config without linkpoint.robolectric-test-limiter\n'
                'val _forkEvery = resolveConfiguredTestForkEvery(providers, "linkpoint.worldTestForkEvery", 64L)\n'
                'val _maxForks = "linkpoint.maxTestForks" + "linkpoint.worldTestMaxParallelForks" + "linkpoint.worldTestMaxHeapSize"\n'
                "configureTestWorkerIsolation(test, _forkEvery, DEFAULT_ANDROID_UNIT_TEST_MAX_METASPACE_SIZE)\n"
                "configureUnitTestMethodTimeoutWatchdog(test)\n"
            )
            world_gradle.write_text(
                content.replace(target, "", 1).replace(robo_target, "", 1) + inline_worker_tokens,
                encoding="utf-8",
            )

            result = self._run_guardrails(fixture)
            self.assertNotEqual(result.returncode, 0)
            self.assertIn("world/build.gradle.kts:", result.stderr)
            self.assertIn('id("linkpoint.robolectric-test-limiter")', result.stderr)

        with self.subTest(case="convention_plugin_omits_robolectric_test_limiter"):
            fixture = self._create_repo_fixture()
            plugin_path = fixture / "build-logic/src/main/kotlin/app/linkpoint/buildlogic/AndroidLibraryRobolectricConventionPlugin.kt"
            content = plugin_path.read_text(encoding="utf-8")
            target = '        target.pluginManager.apply("linkpoint.robolectric-test-limiter")\n'
            self.assertIn(target, content)
            plugin_path.write_text(content.replace(target, "", 1), encoding="utf-8")

            result = self._run_guardrails(fixture)
            self.assertNotEqual(result.returncode, 0)
            self.assertIn("AndroidLibraryRobolectricConventionPlugin.kt:", result.stderr)
            self.assertIn("linkpoint.robolectric-test-limiter", result.stderr)

    def test_fails_when_world_main_kotlin_uses_forbidden_android10_version_code(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=("world/src/main/kotlin",))
        legacy_file = fixture / "world/src/main/kotlin/app/linkpoint/viewer/world/LegacyApi.kt"
        legacy_file.parent.mkdir(parents=True, exist_ok=True)
        legacy_file.write_text(
            "package app.linkpoint.viewer.world\n"
            "val bad = Build.VERSION_CODES.Q\n",
            encoding="utf-8",
        )

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn(
            "world/src/main/kotlin/app/linkpoint/viewer/world/LegacyApi.kt:2:",
            result.stderr,
        )
        self.assertIn("Build.VERSION_CODES.Q", result.stderr)

    def test_validates_android_string_apostrophe_escapes(self) -> None:
        with self.subTest(case="rejects_double_backslash_in_app_strings"):
            fixture = self._create_repo_fixture(writable_dirs=("app/src/main/res",))
            fr_strings = fixture / "app/src/main/res/values-fr/strings_shell.xml"
            fr_strings.parent.mkdir(parents=True, exist_ok=True)
            fr_strings.write_text(
                '<?xml version="1.0" encoding="utf-8"?>\n'
                "<resources>\n"
                '    <string name="shell_bug_report_endpoint_cleared">Point de terminaison d\\\\\'envoi effacé.</string>\n'
                "</resources>\n",
                encoding="utf-8",
            )

            result = self._run_guardrails(fixture)
            self.assertNotEqual(result.returncode, 0)
            self.assertIn("check_android_string_escaping error:", result.stderr)
            self.assertIn("app/src/main/res/values-fr/strings_shell.xml:3", result.stderr)
            self.assertIn("even_backslash_apostrophe", result.stderr)

        with self.subTest(case="rejects_unescaped_apostrophe_in_wear_strings"):
            fixture = self._create_repo_fixture(writable_dirs=("wear/src/main/res",))
            wear_strings = fixture / "wear/src/main/res/values/strings.xml"
            wear_strings.write_text(
                '<?xml version="1.0" encoding="utf-8"?>\n'
                "<resources>\n"
                '    <string name="app_name">Linkpoint</string>\n'
                "    <string name=\"broken\">It's broken</string>\n"
                "</resources>\n",
                encoding="utf-8",
            )

            result = self._run_guardrails(fixture)
            self.assertNotEqual(result.returncode, 0)
            self.assertIn("check_android_string_escaping error:", result.stderr)
            self.assertIn("wear/src/main/res/values/strings.xml:4", result.stderr)
            self.assertIn("unescaped_apostrophe", result.stderr)

        with self.subTest(case="allows_single_escaped_quoted_and_typographic_apostrophes"):
            fixture = self._create_repo_fixture(writable_dirs=("app/src/main/res",))
            fr_strings = fixture / "app/src/main/res/values-fr/strings_shell.xml"
            fr_strings.parent.mkdir(parents=True, exist_ok=True)
            fr_strings.write_text(
                '<?xml version="1.0" encoding="utf-8"?>\n'
                "<resources>\n"
                '    <string name="a_single_escaped">Point de terminaison d\\\'envoi effacé.</string>\n'
                '    <string name="b_double_quoted">"It\'s valid inside quotes."</string>\n'
                '    <string name="c_typographic">Fermer l’invite</string>\n'
                "</resources>\n",
                encoding="utf-8",
            )

            result = self._run_guardrails(fixture)
            self.assertEqual(
                result.returncode,
                0,
                msg=f"Expected exit code 0.\nstdout:\n{result.stdout}\nstderr:\n{result.stderr}",
            )

    def test_validates_android_string_escaping_and_duplicate_keys(self) -> None:
        with self.subTest(case="rejects_triple_backslash_apostrophe_in_app_strings"):
            fixture = self._create_repo_fixture(writable_dirs=("app/src/main/res",))
            fr_strings = fixture / "app/src/main/res/values-fr/strings_settings.xml"
            fr_strings.parent.mkdir(parents=True, exist_ok=True)
            fr_strings.write_text(
                '<?xml version="1.0" encoding="utf-8"?>\n'
                "<resources>\n"
                '    <string name="enum_mcp_audit_decision_killed">Tuer l\\\\\\\'interrupteur</string>\n'
                "</resources>\n",
                encoding="utf-8",
            )

            result = self._run_guardrails(fixture)
            self.assertNotEqual(result.returncode, 0)
            self.assertIn("check_android_string_escaping error:", result.stderr)
            self.assertIn("app/src/main/res/values-fr/strings_settings.xml:3", result.stderr)
            self.assertIn("redundant_backslash_apostrophe", result.stderr)

        with self.subTest(case="rejects_unescaped_double_quote_in_unquoted_app_string"):
            fixture = self._create_repo_fixture(writable_dirs=("app/src/main/res",))
            en_strings = fixture / "app/src/main/res/values/strings_commerce.xml"
            en_strings.write_text(
                '<?xml version="1.0" encoding="utf-8"?>\n'
                "<resources>\n"
                '    <string name="commerce_upload_error_open_image_file">Could not open &quot;%1$s&quot;.</string>\n'
                "</resources>\n",
                encoding="utf-8",
            )

            result = self._run_guardrails(fixture)
            self.assertNotEqual(result.returncode, 0)
            self.assertIn("check_android_string_escaping error:", result.stderr)
            self.assertIn("app/src/main/res/values/strings_commerce.xml:3", result.stderr)
            self.assertIn("unescaped_double_quote", result.stderr)

        with self.subTest(case="rejects_dangling_trailing_backslash_in_wear_strings"):
            fixture = self._create_repo_fixture(writable_dirs=("wear/src/main/res",))
            wear_strings = fixture / "wear/src/main/res/values/strings.xml"
            wear_strings.write_text(
                '<?xml version="1.0" encoding="utf-8"?>\n'
                "<resources>\n"
                '    <string name="app_name">Linkpoint</string>\n'
                '    <string name="dangling">Broken trailing \\</string>\n'
                "</resources>\n",
                encoding="utf-8",
            )

            result = self._run_guardrails(fixture)
            self.assertNotEqual(result.returncode, 0)
            self.assertIn("check_android_string_escaping error:", result.stderr)
            self.assertIn("wear/src/main/res/values/strings.xml:4", result.stderr)
            self.assertIn("dangling_trailing_backslash", result.stderr)

        with self.subTest(case="rejects_duplicate_key_across_split_files_in_same_locale"):
            fixture = self._create_repo_fixture(writable_dirs=("app/src/main/res",))
            dup_a = fixture / "app/src/main/res/values-fr/strings_dup_a.xml"
            dup_b = fixture / "app/src/main/res/values-fr/strings_dup_b.xml"
            dup_a.parent.mkdir(parents=True, exist_ok=True)
            dup_a.write_text(
                '<?xml version="1.0" encoding="utf-8"?>\n'
                "<resources>\n"
                '    <string name="duplicate_probe_key">Première valeur</string>\n'
                "</resources>\n",
                encoding="utf-8",
            )
            dup_b.write_text(
                '<?xml version="1.0" encoding="utf-8"?>\n'
                "<resources>\n"
                '    <string name="duplicate_probe_key">Deuxième valeur</string>\n'
                "</resources>\n",
                encoding="utf-8",
            )

            result = self._run_guardrails(fixture)
            self.assertNotEqual(result.returncode, 0)
            self.assertIn("check_android_string_escaping error:", result.stderr)
            self.assertIn("duplicate_resource_key", result.stderr)
            self.assertIn("duplicate_probe_key", result.stderr)

    def test_fails_when_catalog_version_drifts_from_verification_metadata(self) -> None:
        fixture = self._create_repo_fixture()
        catalog_path = fixture / "gradle/libs.versions.toml"
        content = catalog_path.read_text(encoding="utf-8")
        target = 'webrtc = "1.3.10"'
        self.assertIn(target, content)
        catalog_path.write_text(
            content.replace(target, 'webrtc = "1.3.99"', 1),
            encoding="utf-8",
        )

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("verification-metadata drift", result.stderr)
        self.assertIn("io.getstream:stream-webrtc-android:1.3.99", result.stderr)
        self.assertIn(
            "gh workflow run refresh-verification-metadata.yml -f pr_number=<PR>",
            result.stderr,
        )
        self.assertNotIn("/refresh-verification", result.stderr)

    def test_fails_when_new_versioned_catalog_library_lacks_verification_coverage(self) -> None:
        fixture = self._create_repo_fixture()
        catalog_path = fixture / "gradle/libs.versions.toml"
        content = catalog_path.read_text(encoding="utf-8")
        target = "\n[plugins]\n"
        addition = (
            '\nunverified-probe = { module = "com.example.unverified:probe", version = "1.2.3" }\n'
            "\n[plugins]\n"
        )
        self.assertIn(target, content)
        catalog_path.write_text(content.replace(target, addition, 1), encoding="utf-8")

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("verification-metadata drift", result.stderr)
        self.assertIn("com.example.unverified:probe:1.2.3", result.stderr)

    def test_fails_when_component_entry_is_removed_without_unpinned_trusted_key(self) -> None:
        fixture = self._create_repo_fixture()
        metadata_path = fixture / "gradle/verification-metadata.xml"
        content = metadata_path.read_text(encoding="utf-8")
        updated, count = re.subn(
            r'\s*<component group="io\.getstream" name="stream-webrtc-android" version="1\.3\.10">.*?</component>',
            "",
            content,
            count=1,
            flags=re.DOTALL,
        )
        self.assertEqual(count, 1)
        metadata_path.write_text(updated, encoding="utf-8")

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("verification-metadata drift", result.stderr)
        self.assertIn("io.getstream:stream-webrtc-android:1.3.10", result.stderr)

    def test_passes_when_catalog_bump_is_covered_by_unpinned_trusted_key_and_skips_bom_entries(self) -> None:
        fixture = self._create_repo_fixture()
        catalog_path = fixture / "gradle/libs.versions.toml"
        content = catalog_path.read_text(encoding="utf-8")
        # org.robolectric is covered by an unpinned <trusted-key group="org.robolectric"/>.
        target = 'robolectric = "4.18.1"'
        self.assertIn(target, content)
        updated = content.replace(target, 'robolectric = "4.99.0"', 1)
        # Add a BOM-managed entry without an explicit version; it must be skipped.
        plugins_marker = "\n[plugins]\n"
        self.assertIn(plugins_marker, updated)
        updated = updated.replace(
            plugins_marker,
            '\nbom-managed-probe = { module = "com.example.bom:managed-only" }\n\n[plugins]\n',
            1,
        )
        catalog_path.write_text(updated, encoding="utf-8")

        result = self._run_guardrails(fixture)
        self.assertEqual(
            result.returncode,
            0,
            msg=f"Expected exit code 0.\nstdout:\n{result.stdout}\nstderr:\n{result.stderr}",
        )
        self.assertIn("6 BOM-managed skipped", result.stdout)

    def test_fails_when_plugin_version_drifts_from_verification_metadata(self) -> None:
        fixture = self._create_repo_fixture()
        catalog_path = fixture / "gradle/libs.versions.toml"
        content = catalog_path.read_text(encoding="utf-8")
        target = 'spotless = "8.12.0"'
        self.assertIn(target, content)
        catalog_path.write_text(
            content.replace(target, 'spotless = "8.99.0"', 1),
            encoding="utf-8",
        )

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("verification-metadata drift", result.stderr)
        self.assertIn(
            "com.diffplug.spotless:com.diffplug.spotless.gradle.plugin:8.99.0",
            result.stderr,
        )
        self.assertIn("missing exact <component> entry", result.stderr)

    def test_fails_when_new_plugin_lacks_verification_coverage(self) -> None:
        fixture = self._create_repo_fixture()
        catalog_path = fixture / "gradle/libs.versions.toml"
        content = catalog_path.read_text(encoding="utf-8")
        addition = (
            '\nunverified-table-plugin = { id = "com.example.unverified.table", version = "1.2.3" }\n'
            'unverified-short-plugin = "com.example.unverified.short:4.5.6"\n'
        )
        catalog_path.write_text(content + addition, encoding="utf-8")

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("verification-metadata drift", result.stderr)
        self.assertIn(
            "com.example.unverified.table:com.example.unverified.table.gradle.plugin:1.2.3",
            result.stderr,
        )
        self.assertIn(
            "com.example.unverified.short:com.example.unverified.short.gradle.plugin:4.5.6",
            result.stderr,
        )

    def test_fails_when_ktlint_drifts_or_loses_component_with_ignored_trusted_key(self) -> None:
        with self.subTest(case="version_drift"):
            fixture = self._create_repo_fixture()
            catalog_path = fixture / "gradle/libs.versions.toml"
            content = catalog_path.read_text(encoding="utf-8")
            target = 'ktlint = "1.8.0"'
            self.assertIn(target, content)
            catalog_path.write_text(
                content.replace(target, 'ktlint = "1.99.0"', 1),
                encoding="utf-8",
            )

            result = self._run_guardrails(fixture)
            self.assertNotEqual(result.returncode, 0)
            self.assertIn("verification-metadata drift", result.stderr)
            self.assertIn("com.pinterest.ktlint:ktlint-cli:1.99.0", result.stderr)

        with self.subTest(case="removed_component_not_masked_by_ignored_key_case_insensitive"):
            fixture = self._create_repo_fixture()
            metadata_path = fixture / "gradle/verification-metadata.xml"
            content = metadata_path.read_text(encoding="utf-8")
            updated, count = re.subn(
                r'\s*<component group="com\.pinterest\.ktlint" name="ktlint-cli" version="1\.8\.0">.*?</component>',
                "",
                content,
                count=1,
                flags=re.DOTALL,
            )
            self.assertEqual(count, 1)
            self.assertIn('id="995EFBF4A3D20BEB"', updated)
            updated = updated.replace('id="995EFBF4A3D20BEB"', 'id="995efbf4a3d20beb"', 1)
            metadata_path.write_text(updated, encoding="utf-8")

            result = self._run_guardrails(fixture)
            self.assertNotEqual(result.returncode, 0)
            self.assertIn("verification-metadata drift", result.stderr)
            self.assertIn("com.pinterest.ktlint:ktlint-cli:1.8.0", result.stderr)
            self.assertIn("not covered by an active unpinned <trusted-key>", result.stderr)

    @staticmethod
    def _strip_android_test_plugin_component(content: str) -> str:
        return re.sub(
            r'\s*<component\s+group="com\.android\.test"\s+name="com\.android\.test\.gradle\.plugin"[^>]*>.*?</component>',
            "",
            content,
            flags=re.DOTALL,
        )

    def test_allows_android_test_plugin_via_active_trusted_key_and_skips_missing_ktlint(self) -> None:
        with self.subTest(case="passes_with_bumped_android_test_and_without_ktlint"):
            fixture = self._create_repo_fixture()
            metadata_path = fixture / "gradle/verification-metadata.xml"
            metadata_path.write_text(
                self._strip_android_test_plugin_component(
                    metadata_path.read_text(encoding="utf-8")
                ),
                encoding="utf-8",
            )
            catalog_path = fixture / "gradle/libs.versions.toml"
            content = catalog_path.read_text(encoding="utf-8")
            target_plugin = 'android-test = { id = "com.android.test", version.ref = "agp" }'
            self.assertIn(target_plugin, content)
            updated = content.replace(
                target_plugin,
                'android-test = { id = "com.android.test", version = "9.99.0" }',
                1,
            )
            target_ktlint = 'ktlint = "1.8.0"\n'
            self.assertIn(target_ktlint, updated)
            updated = updated.replace(target_ktlint, "", 1)
            catalog_path.write_text(updated, encoding="utf-8")

            result = self._run_guardrails(fixture)
            self.assertEqual(
                result.returncode,
                0,
                msg=f"Expected exit code 0.\nstdout:\n{result.stdout}\nstderr:\n{result.stderr}",
            )
            self.assertIn("8 [plugins], and 0 ktlint entries", result.stdout)

        with self.subTest(case="fails_when_android_test_trusted_key_is_ignored_by_full_fingerprint"):
            fixture = self._create_repo_fixture()
            metadata_path = fixture / "gradle/verification-metadata.xml"
            content = self._strip_android_test_plugin_component(
                metadata_path.read_text(encoding="utf-8")
            )
            ignored_close = "      </ignored-keys>\n"
            self.assertIn(ignored_close, content)
            updated = content.replace(
                ignored_close,
                '         <ignored-key id="0e225917414670f4442c250dfd533c07c264648f" reason="test"/>\n'
                + ignored_close,
                1,
            )
            metadata_path.write_text(updated, encoding="utf-8")

            result = self._run_guardrails(fixture)
            self.assertNotEqual(result.returncode, 0)
            self.assertIn("verification-metadata drift", result.stderr)
            self.assertIn(
                "com.android.test:com.android.test.gradle.plugin:",
                result.stderr,
            )

    def test_fails_when_refresh_steps_omit_settings_test_or_macrobenchmark_tasks(self) -> None:
        with self.subTest(step="write", task=":core:compileSettingsTestKotlin"):
            fixture = self._create_repo_fixture(writable_dirs=(".github",))
            workflow_path = fixture / ".github/workflows/refresh-verification-metadata.yml"
            content = workflow_path.read_text(encoding="utf-8")
            target = "            :core:compileSettingsTestKotlin \\\n"
            self.assertEqual(content.count(target), 1)
            workflow_path.write_text(content.replace(target, "", 1), encoding="utf-8")

            result = self._run_guardrails(fixture)
            self.assertNotEqual(result.returncode, 0)
            self.assertIn(
                "write-verification-metadata step must include :core:compileSettingsTestKotlin",
                result.stderr,
            )

        with self.subTest(step="write-forbids-settingsTest"):
            fixture = self._create_repo_fixture(writable_dirs=(".github",))
            workflow_path = fixture / ".github/workflows/refresh-verification-metadata.yml"
            content = workflow_path.read_text(encoding="utf-8")
            target = "            :core:compileSettingsTestKotlin \\\n"
            self.assertEqual(content.count(target), 1)
            workflow_path.write_text(
                content.replace(target, "            :core:settingsTest \\\n", 1),
                encoding="utf-8",
            )

            result = self._run_guardrails(fixture)
            self.assertNotEqual(result.returncode, 0)
            self.assertIn(
                "write-verification-metadata step must use :core:compileSettingsTestKotlin instead of :core:settingsTest",
                result.stderr,
            )

        with self.subTest(step="strict", task=":core:settingsTest"):
            fixture = self._create_repo_fixture(writable_dirs=(".github",))
            workflow_path = fixture / ".github/workflows/refresh-verification-metadata.yml"
            content = workflow_path.read_text(encoding="utf-8")
            target = "            :core:settingsTest \\\n"
            self.assertEqual(content.count(target), 1)
            workflow_path.write_text(content.replace(target, "", 1), encoding="utf-8")

            result = self._run_guardrails(fixture)
            self.assertNotEqual(result.returncode, 0)
            self.assertIn(
                "strict re-verification step must include :core:settingsTest",
                result.stderr,
            )

        for task in (
            ":viewer-contracts:compileDebugUnitTestKotlin",
            ":viewer-contracts:compileReleaseKotlin",
            ":macrobenchmark:compileBenchmarkKotlin",
        ):
            with self.subTest(step="write", task=task):
                fixture = self._create_repo_fixture(writable_dirs=(".github",))
                workflow_path = fixture / ".github/workflows/refresh-verification-metadata.yml"
                content = workflow_path.read_text(encoding="utf-8")
                target = f"            {task} \\\n"
                self.assertEqual(content.count(target), 2)
                workflow_path.write_text(content.replace(target, "", 1), encoding="utf-8")

                result = self._run_guardrails(fixture)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn(
                    f"write-verification-metadata step must include {task}",
                    result.stderr,
                )

            with self.subTest(step="strict", task=task):
                fixture = self._create_repo_fixture(writable_dirs=(".github",))
                workflow_path = fixture / ".github/workflows/refresh-verification-metadata.yml"
                content = workflow_path.read_text(encoding="utf-8")
                target = f"            {task} \\\n"
                self.assertEqual(content.count(target), 2)
                first_idx = content.index(target)
                second_idx = content.index(target, first_idx + len(target))
                updated = content[:second_idx] + content[second_idx + len(target) :]
                workflow_path.write_text(updated, encoding="utf-8")

                result = self._run_guardrails(fixture)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn(
                    f"strict re-verification step must include {task}",
                    result.stderr,
                )

    def test_fails_when_refresh_workflow_omits_settings_gradle_module(self) -> None:
        fixture = self._create_repo_fixture()
        settings_path = fixture / "settings.gradle.kts"
        settings_path.write_text(
            settings_path.read_text(encoding="utf-8") + '\ninclude(":untracked-module")\n',
            encoding="utf-8",
        )

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn(
            "write-verification-metadata step must include a task for settings.gradle.kts module :untracked-module",
            result.stderr,
        )
        self.assertIn(
            "strict re-verification step must include a task for settings.gradle.kts module :untracked-module",
            result.stderr,
        )

    def test_fails_when_docs_refresh_command_omits_settings_test_or_macrobenchmark_tasks(self) -> None:
        for rel_path in ("AGENTS.md", "docs/AUTO-PUBLISH.md"):
            for task in (
                ":core:compileSettingsTestKotlin",
                ":viewer-contracts:compileDebugUnitTestKotlin",
                ":viewer-contracts:compileReleaseKotlin",
                ":macrobenchmark:compileBenchmarkKotlin",
            ):
                with self.subTest(file=rel_path, task=task):
                    fixture = self._create_repo_fixture()
                    doc_path = fixture / rel_path
                    content = doc_path.read_text(encoding="utf-8")
                    target = f" {task} "
                    idx = content.index("--write-verification-metadata")
                    line_start = content.rfind("\n", 0, idx) + 1
                    line_end = content.find("\n", idx)
                    if line_end == -1:
                        line_end = len(content)
                    refresh_line = content[line_start:line_end]
                    self.assertIn(target, refresh_line)
                    updated_line = refresh_line.replace(target, " ", 1)
                    doc_path.write_text(
                        content[:line_start] + updated_line + content[line_end:],
                        encoding="utf-8",
                    )

                    result = self._run_guardrails(fixture)
                    self.assertNotEqual(result.returncode, 0)
                    self.assertIn(
                        f"{rel_path}: local --write-verification-metadata command must include {task}",
                        result.stderr,
                    )

            with self.subTest(file=rel_path, case="forbids-settingsTest"):
                fixture = self._create_repo_fixture()
                doc_path = fixture / rel_path
                content = doc_path.read_text(encoding="utf-8")
                target = " :core:compileSettingsTestKotlin "
                idx = content.index("--write-verification-metadata")
                line_start = content.rfind("\n", 0, idx) + 1
                line_end = content.find("\n", idx)
                if line_end == -1:
                    line_end = len(content)
                refresh_line = content[line_start:line_end]
                self.assertIn(target, refresh_line)
                updated_line = refresh_line.replace(target, " :core:settingsTest ", 1)
                doc_path.write_text(
                    content[:line_start] + updated_line + content[line_end:],
                    encoding="utf-8",
                )

                result = self._run_guardrails(fixture)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn(
                    f"{rel_path}: local --write-verification-metadata command must use :core:compileSettingsTestKotlin instead of :core:settingsTest",
                    result.stderr,
                )

    def test_fails_when_refresh_steps_omit_lightweight_android_or_wear_tasks(self) -> None:
        tasks = (
            "resolveVerificationDependencies",
            ":app:checkDebugAarMetadata",
            ":app:checkReleaseAarMetadata",
            ":app:compileDebugUnitTestKotlin",
            ":app:compileReleaseKotlin",
            ":wear:checkDebugAarMetadata",
            ":wear:checkReleaseAarMetadata",
            ":wear:compileDebugUnitTestKotlin",
            ":wear:compileReleaseKotlin",
        )
        for task in tasks:
            with self.subTest(step="write", task=task):
                fixture = self._create_repo_fixture(writable_dirs=(".github",))
                workflow_path = fixture / ".github/workflows/refresh-verification-metadata.yml"
                content = workflow_path.read_text(encoding="utf-8")
                target = f"            {task} \\\n"
                self.assertEqual(content.count(target), 2)
                workflow_path.write_text(content.replace(target, "", 1), encoding="utf-8")

                result = self._run_guardrails(fixture)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn(
                    f"write-verification-metadata step must include {task}",
                    result.stderr,
                )

            with self.subTest(step="strict", task=task):
                fixture = self._create_repo_fixture(writable_dirs=(".github",))
                workflow_path = fixture / ".github/workflows/refresh-verification-metadata.yml"
                content = workflow_path.read_text(encoding="utf-8")
                target = f"            {task} \\\n"
                self.assertEqual(content.count(target), 2)
                first_idx = content.index(target)
                second_idx = content.index(target, first_idx + len(target))
                updated = content[:second_idx] + content[second_idx + len(target) :]
                workflow_path.write_text(updated, encoding="utf-8")

                result = self._run_guardrails(fixture)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn(
                    f"strict re-verification step must include {task}",
                    result.stderr,
                )

    def test_fails_when_docs_refresh_command_omits_lightweight_android_or_wear_tasks(self) -> None:
        tasks = (
            "resolveVerificationDependencies",
            ":app:checkDebugAarMetadata",
            ":app:checkReleaseAarMetadata",
            ":app:compileDebugUnitTestKotlin",
            ":app:compileReleaseKotlin",
            ":wear:checkDebugAarMetadata",
            ":wear:checkReleaseAarMetadata",
            ":wear:compileDebugUnitTestKotlin",
            ":wear:compileReleaseKotlin",
        )
        for rel_path in ("AGENTS.md", "docs/AUTO-PUBLISH.md"):
            for task in tasks:
                with self.subTest(file=rel_path, task=task):
                    fixture = self._create_repo_fixture()
                    doc_path = fixture / rel_path
                    content = doc_path.read_text(encoding="utf-8")
                    target = f" {task} "
                    idx = content.index("--write-verification-metadata")
                    line_start = content.rfind("\n", 0, idx) + 1
                    line_end = content.find("\n", idx)
                    if line_end == -1:
                        line_end = len(content)
                    refresh_line = content[line_start:line_end]
                    self.assertIn(target, refresh_line)
                    updated_line = refresh_line.replace(target, " ", 1)
                    doc_path.write_text(
                        content[:line_start] + updated_line + content[line_end:],
                        encoding="utf-8",
                    )

                    result = self._run_guardrails(fixture)
                    self.assertNotEqual(result.returncode, 0)
                    self.assertIn(
                        f"{rel_path}: local --write-verification-metadata command must include {task}",
                        result.stderr,
                    )

    def test_fails_when_refresh_steps_omit_world_tasks(self) -> None:
        tasks = (
            ":world:compileDebugUnitTestKotlin",
            ":world:compileDebugTestFixturesKotlin",
            ":world:compileReleaseKotlin",
        )
        for task in tasks:
            with self.subTest(step="write", task=task):
                fixture = self._create_repo_fixture(writable_dirs=(".github",))
                workflow_path = fixture / ".github/workflows/refresh-verification-metadata.yml"
                content = workflow_path.read_text(encoding="utf-8")
                target = f"            {task} \\\n"
                self.assertEqual(content.count(target), 2)
                workflow_path.write_text(content.replace(target, "", 1), encoding="utf-8")

                result = self._run_guardrails(fixture)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn(
                    f"write-verification-metadata step must include {task}",
                    result.stderr,
                )

            with self.subTest(step="strict", task=task):
                fixture = self._create_repo_fixture(writable_dirs=(".github",))
                workflow_path = fixture / ".github/workflows/refresh-verification-metadata.yml"
                content = workflow_path.read_text(encoding="utf-8")
                target = f"            {task} \\\n"
                self.assertEqual(content.count(target), 2)
                first_idx = content.index(target)
                second_idx = content.index(target, first_idx + len(target))
                updated = content[:second_idx] + content[second_idx + len(target) :]
                workflow_path.write_text(updated, encoding="utf-8")

                result = self._run_guardrails(fixture)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn(
                    f"strict re-verification step must include {task}",
                    result.stderr,
                )

    def test_fails_when_docs_refresh_command_omits_world_tasks(self) -> None:
        tasks = (
            ":world:compileDebugUnitTestKotlin",
            ":world:compileDebugTestFixturesKotlin",
            ":world:compileReleaseKotlin",
        )
        for rel_path in ("AGENTS.md", "docs/AUTO-PUBLISH.md"):
            for task in tasks:
                with self.subTest(file=rel_path, task=task):
                    fixture = self._create_repo_fixture()
                    doc_path = fixture / rel_path
                    content = doc_path.read_text(encoding="utf-8")
                    target = f" {task} "
                    idx = content.index("--write-verification-metadata")
                    line_start = content.rfind("\n", 0, idx) + 1
                    line_end = content.find("\n", idx)
                    if line_end == -1:
                        line_end = len(content)
                    refresh_line = content[line_start:line_end]
                    self.assertIn(target, refresh_line)
                    updated_line = refresh_line.replace(target, " ", 1)
                    doc_path.write_text(
                        content[:line_start] + updated_line + content[line_end:],
                        encoding="utf-8",
                    )

                    result = self._run_guardrails(fixture)
                    self.assertNotEqual(result.returncode, 0)
                    self.assertIn(
                        f"{rel_path}: local --write-verification-metadata command must include {task}",
                        result.stderr,
                    )

    def test_fails_when_refresh_steps_omit_viewer_ui_state_test_fixtures_task(self) -> None:
        task = ":viewer-ui-state:compileDebugTestFixturesKotlin"
        with self.subTest(step="write", task=task):
            fixture = self._create_repo_fixture(writable_dirs=(".github",))
            workflow_path = fixture / ".github/workflows/refresh-verification-metadata.yml"
            content = workflow_path.read_text(encoding="utf-8")
            target = f"            {task} \\\n"
            self.assertEqual(content.count(target), 2)
            workflow_path.write_text(content.replace(target, "", 1), encoding="utf-8")

            result = self._run_guardrails(fixture)
            self.assertNotEqual(result.returncode, 0)
            self.assertIn(
                f"write-verification-metadata step must include {task}",
                result.stderr,
            )

        with self.subTest(step="strict", task=task):
            fixture = self._create_repo_fixture(writable_dirs=(".github",))
            workflow_path = fixture / ".github/workflows/refresh-verification-metadata.yml"
            content = workflow_path.read_text(encoding="utf-8")
            target = f"            {task} \\\n"
            self.assertEqual(content.count(target), 2)
            first_idx = content.index(target)
            second_idx = content.index(target, first_idx + len(target))
            updated = content[:second_idx] + content[second_idx + len(target) :]
            workflow_path.write_text(updated, encoding="utf-8")

            result = self._run_guardrails(fixture)
            self.assertNotEqual(result.returncode, 0)
            self.assertIn(
                f"strict re-verification step must include {task}",
                result.stderr,
            )

    def test_fails_when_docs_refresh_command_omits_viewer_ui_state_test_fixtures_task(self) -> None:
        task = ":viewer-ui-state:compileDebugTestFixturesKotlin"
        for rel_path in ("AGENTS.md", "docs/AUTO-PUBLISH.md"):
            with self.subTest(file=rel_path, task=task):
                fixture = self._create_repo_fixture()
                doc_path = fixture / rel_path
                content = doc_path.read_text(encoding="utf-8")
                target = f" {task} "
                idx = content.index("--write-verification-metadata")
                line_start = content.rfind("\n", 0, idx) + 1
                line_end = content.find("\n", idx)
                if line_end == -1:
                    line_end = len(content)
                refresh_line = content[line_start:line_end]
                self.assertIn(target, refresh_line)
                updated_line = refresh_line.replace(target, " ", 1)
                doc_path.write_text(
                    content[:line_start] + updated_line + content[line_end:],
                    encoding="utf-8",
                )

                result = self._run_guardrails(fixture)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn(
                    f"{rel_path}: local --write-verification-metadata command must include {task}",
                    result.stderr,
                )

    def test_ruleset_only_passes_on_repo_and_rejects_unknown_flags(self) -> None:
        ok = self._run_guardrails(REPO_ROOT, "--ruleset-only")
        self.assertEqual(
            ok.returncode,
            0,
            msg=f"Expected exit 0.\nstdout:\n{ok.stdout}\nstderr:\n{ok.stderr}",
        )
        self.assertIn(
            "ruleset definitions, prune allowlist parity, and ruleset workflow contracts verified.",
            ok.stdout,
        )
        self.assertNotIn("check_composable_size", ok.stdout)
        self.assertNotIn("check_import_build_budget", ok.stdout)

        for bad_args, expected_token in (
            (("--unknown-flag",), "unknown option '--unknown-flag'"),
            (("--ruleset-only", "unexpected-arg"), "unknown option 'unexpected-arg'"),
        ):
            with self.subTest(bad_args=bad_args):
                res = self._run_guardrails(REPO_ROOT, *bad_args)
                self.assertEqual(res.returncode, 2, msg=f"stdout:\n{res.stdout}\nstderr:\n{res.stderr}")
                self.assertIn(expected_token, res.stderr)

    def test_ruleset_only_passes_when_unrelated_guardrails_fail(self) -> None:
        fixture = self._create_repo_fixture(
            writable_dirs=("app/src/main/kotlin", ".github", "tools/ci")
        )

        # 1. Trigger Ruby Dependabot failure.
        dependabot_yml = fixture / ".github/dependabot.yml"
        dependabot_yml.write_text("version: 99\nupdates: []\n", encoding="utf-8")

        # 2. Trigger post-Ruby wear/build.gradle.kts failure.
        wear_gradle = fixture / "wear/build.gradle.kts"
        wear_gradle.write_text('maxHeapSize = "2g"\n', encoding="utf-8")

        full_result = self._run_guardrails(fixture)
        self.assertNotEqual(full_result.returncode, 0)

        ruleset_result = self._run_guardrails(fixture, "--ruleset-only")
        self.assertEqual(
            ruleset_result.returncode,
            0,
            msg=f"Expected --ruleset-only to pass.\nstdout:\n{ruleset_result.stdout}\nstderr:\n{ruleset_result.stderr}",
        )
        self.assertIn(
            "ruleset definitions, prune allowlist parity, and ruleset workflow contracts verified.",
            ruleset_result.stdout,
        )

    def test_ruleset_only_still_rejects_invalid_rulesets_parity_and_workflows(self) -> None:
        def break_main_enforcement(root: Path) -> None:
            path = root / ".github/rulesets/main-protection.json"
            data = json.loads(path.read_text(encoding="utf-8"))
            data["enforcement"] = "evaluate"
            path.write_text(json.dumps(data, indent=2) + "\n", encoding="utf-8")

        def break_status_check_job_name(root: Path) -> None:
            path = root / ".github/workflows/reusable-verify.yml"
            text = path.read_text(encoding="utf-8")
            self.assertIn("    name: Verify Gate\n", text)
            path.write_text(text.replace("    name: Verify Gate\n", "    name: Renamed Gate\n", 1), encoding="utf-8")

        def break_shared_ruleset(root: Path) -> None:
            path = root / ".github/rulesets/shared-branches-protection.json"
            data = json.loads(path.read_text(encoding="utf-8"))
            data["rules"].append({"type": "deletion"})
            path.write_text(json.dumps(data, indent=2) + "\n", encoding="utf-8")

        def break_sync_ruleset(root: Path) -> None:
            path = root / ".github/rulesets/sync-branches-protection.json"
            data = json.loads(path.read_text(encoding="utf-8"))
            data["rules"] = []
            path.write_text(json.dumps(data, indent=2) + "\n", encoding="utf-8")

        def break_prune_parity(root: Path) -> None:
            path = root / "tools/ci/prune_merged_branches.py"
            text = path.read_text(encoding="utf-8")
            self.assertIn('"import-build"', text)
            path.write_text(text.replace('"import-build"', '"other-branch"', 1), encoding="utf-8")

        def break_drift_workflow(root: Path) -> None:
            path = root / ".github/workflows/ruleset-drift-check.yml"
            text = path.read_text(encoding="utf-8")
            target = "  schedule:\n    - cron: '0 */6 * * *'\n"
            self.assertIn(target, text)
            path.write_text(text.replace(target, "", 1), encoding="utf-8")

        def break_sync_workflow(root: Path) -> None:
            path = root / ".github/workflows/ruleset-sync.yml"
            text = path.read_text(encoding="utf-8")
            self.assertIn("default: true", text)
            path.write_text(text.replace("default: true", "default: false", 1), encoding="utf-8")

        cases = (
            ("main-protection.json enforcement", (".github",), break_main_enforcement, "main-protection.json: enforcement must be active"),
            ("merge queue gate job match", (".github",), break_status_check_job_name, 'merge queue gate job "verify / Verify Gate" does not match'),
            ("shared-branches-protection.json forbidden rule", (".github",), break_shared_ruleset, 'shared-branches-protection.json: must exclude rule "deletion"'),
            ("sync-branches-protection.json missing deletion", (".github",), break_sync_ruleset, 'sync-branches-protection.json: missing required rule "deletion"'),
            ("prune_merged_branches.py parity", ("tools/ci",), break_prune_parity, 'BASE_PROTECTED_BRANCHES missing "import-build"'),
            ("ruleset-drift-check.yml schedule trigger", (".github",), break_drift_workflow, "ruleset-drift-check.yml: must declare schedule trigger"),
            ("ruleset-sync.yml dry_run default", (".github",), break_sync_workflow, "ruleset-sync.yml: workflow_dispatch.inputs.dry_run.default must be true"),
        )
        for label, writable_dirs, mutator, expected_err in cases:
            with self.subTest(case=label):
                fixture = self._create_repo_fixture(writable_dirs=writable_dirs)
                mutator(fixture)
                res = self._run_guardrails(fixture, "--ruleset-only")
                self.assertEqual(res.returncode, 1, msg=f"stdout:\n{res.stdout}\nstderr:\n{res.stderr}")
                self.assertIn(expected_err, res.stderr)

    def test_fails_when_app_tests_omits_continue_flag(self) -> None:
        cases = (
            (
                "app-checks",
                "            :app:checkDebugAarMetadata \\\n"
                "            -Plinkpoint.enableSpotless=false \\\n"
                "            -Plinkpoint.skipNativeBuild=true \\\n"
                "            -Plinkpoint.skipFilamentMaterials=true \\\n"
                "            -Plinkpoint.maxConcurrentTestModules=2 \\\n"
                "            -Dorg.gradle.unsafe.isolated-projects=true \\\n"
                "            --dependency-verification=strict \\\n"
                "            --continue \\\n",
                "            :app:checkDebugAarMetadata \\\n"
                "            -Plinkpoint.enableSpotless=false \\\n"
                "            -Plinkpoint.skipNativeBuild=true \\\n"
                "            -Plinkpoint.skipFilamentMaterials=true \\\n"
                "            -Plinkpoint.maxConcurrentTestModules=2 \\\n"
                "            -Dorg.gradle.unsafe.isolated-projects=true \\\n"
                "            --dependency-verification=strict \\\n",
                "job app-checks, step app-checks): must pass --continue",
            ),
            (
                "app-unit-tests",
                "            -Plinkpoint.testShardCount=4 \\\n"
                "            -Plinkpoint.unitTestTimeoutMinutes=30 \\\n"
                "            -Plinkpoint.enableSpotless=false \\\n"
                "            -Plinkpoint.excludeRoborazzi=true \\\n"
                "            -Plinkpoint.skipNativeBuild=true \\\n"
                "            --dependency-verification=strict \\\n"
                "            --continue \\\n",
                "            -Plinkpoint.testShardCount=4 \\\n"
                "            -Plinkpoint.unitTestTimeoutMinutes=30 \\\n"
                "            -Plinkpoint.enableSpotless=false \\\n"
                "            -Plinkpoint.excludeRoborazzi=true \\\n"
                "            -Plinkpoint.skipNativeBuild=true \\\n"
                "            --dependency-verification=strict \\\n",
                "job app-unit-tests, step app-unit-tests): must pass --continue",
            ),
            (
                "app-roborazzi",
                "            -Plinkpoint.roborazziOnly=true \\\n"
                "            -Plinkpoint.unitTestTimeoutMinutes=35 \\\n"
                "            -Plinkpoint.enableSpotless=false \\\n"
                "            -Plinkpoint.skipNativeBuild=true \\\n"
                "            -Plinkpoint.skipFilamentMaterials=true \\\n"
                "            --dependency-verification=strict \\\n"
                "            --continue \\\n",
                "            -Plinkpoint.roborazziOnly=true \\\n"
                "            -Plinkpoint.unitTestTimeoutMinutes=35 \\\n"
                "            -Plinkpoint.enableSpotless=false \\\n"
                "            -Plinkpoint.skipNativeBuild=true \\\n"
                "            -Plinkpoint.skipFilamentMaterials=true \\\n"
                "            --dependency-verification=strict \\\n",
                "job app-roborazzi, step app-roborazzi): must pass --continue",
            ),
        )
        for job_id, target, replacement, expected_err in cases:
            with self.subTest(job=job_id):
                fixture = self._create_repo_fixture(writable_dirs=(".github",))
                workflow = fixture / ".github/workflows/reusable-verify.yml"
                content = workflow.read_text(encoding="utf-8")
                self.assertIn(target, content)
                workflow.write_text(
                    content.replace(target, replacement, 1),
                    encoding="utf-8",
                )

                result = self._run_guardrails(fixture)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn(expected_err, result.stderr)

    def test_fails_when_app_unit_tests_sharding_or_roborazzi_contract_is_broken(self) -> None:
        cases = (
            (
                "fail-fast enabled",
                "    timeout-minutes: 45\n    strategy:\n      fail-fast: false\n      matrix:\n        shard_index: [0, 1, 2, 3]\n",
                "    timeout-minutes: 45\n    strategy:\n      fail-fast: true\n      matrix:\n        shard_index: [0, 1, 2, 3]\n",
                "job app-unit-tests): strategy.fail-fast must be false",
            ),
            (
                "wrong shard matrix",
                "    timeout-minutes: 45\n    strategy:\n      fail-fast: false\n      matrix:\n        shard_index: [0, 1, 2, 3]\n",
                "    timeout-minutes: 45\n    strategy:\n      fail-fast: false\n      matrix:\n        shard_index: [0, 1, 2]\n",
                "job app-unit-tests): strategy.matrix.shard_index must be [0, 1, 2, 3]",
            ),
            (
                "unit-tests missing excludeRoborazzi flag",
                "            -Plinkpoint.testShardCount=4 \\\n            -Plinkpoint.unitTestTimeoutMinutes=30 \\\n            -Plinkpoint.enableSpotless=false \\\n            -Plinkpoint.excludeRoborazzi=true \\\n",
                "            -Plinkpoint.testShardCount=4 \\\n            -Plinkpoint.unitTestTimeoutMinutes=30 \\\n            -Plinkpoint.enableSpotless=false \\\n",
                "job app-unit-tests, step app-unit-tests): must pass -Plinkpoint.excludeRoborazzi=true",
            ),
            (
                "unit-tests missing unitTestTimeoutMinutes flag",
                "            -Plinkpoint.testShardCount=4 \\\n            -Plinkpoint.unitTestTimeoutMinutes=30 \\\n            -Plinkpoint.enableSpotless=false \\\n",
                "            -Plinkpoint.testShardCount=4 \\\n            -Plinkpoint.enableSpotless=false \\\n",
                "job app-unit-tests, step app-unit-tests): must pass an explicit positive integer -Plinkpoint.unitTestTimeoutMinutes=<N>",
            ),
            (
                "unit-tests timeout not strictly below job timeout-minutes",
                "            -Plinkpoint.testShardCount=4 \\\n            -Plinkpoint.unitTestTimeoutMinutes=30 \\\n            -Plinkpoint.enableSpotless=false \\\n",
                "            -Plinkpoint.testShardCount=4 \\\n            -Plinkpoint.unitTestTimeoutMinutes=45 \\\n            -Plinkpoint.enableSpotless=false \\\n",
                "job app-unit-tests, step app-unit-tests): -Plinkpoint.unitTestTimeoutMinutes=45 must be strictly below job timeout-minutes (45)",
            ),
            (
                "unit-tests restore-config-cache task-signature missing timeout flag",
                "task-signature: \":app:testDebugUnitTest -Plinkpoint.testShardIndex=${{ matrix.shard_index }} -Plinkpoint.testShardCount=4 -Plinkpoint.unitTestTimeoutMinutes=30 -Plinkpoint.enableSpotless=false -Plinkpoint.excludeRoborazzi=true -Plinkpoint.skipNativeBuild=true\"",
                "task-signature: \":app:testDebugUnitTest -Plinkpoint.testShardIndex=${{ matrix.shard_index }} -Plinkpoint.testShardCount=4 -Plinkpoint.enableSpotless=false -Plinkpoint.excludeRoborazzi=true -Plinkpoint.skipNativeBuild=true\"",
                "job app-unit-tests, step restore-config-cache): task-signature must include -Plinkpoint.unitTestTimeoutMinutes=30 to match step app-unit-tests",
            ),
            (
                "roborazzi missing roborazziOnly flag",
                "            :app:verifyRoborazziDebug \\\n            -Plinkpoint.roborazziOnly=true \\\n",
                "            :app:verifyRoborazziDebug \\\n",
                "job app-roborazzi, step app-roborazzi): must pass -Plinkpoint.roborazziOnly=true",
            ),
            (
                "roborazzi missing unitTestTimeoutMinutes flag",
                "            -Plinkpoint.roborazziOnly=true \\\n            -Plinkpoint.unitTestTimeoutMinutes=35 \\\n            -Plinkpoint.enableSpotless=false \\\n",
                "            -Plinkpoint.roborazziOnly=true \\\n            -Plinkpoint.enableSpotless=false \\\n",
                "job app-roborazzi, step app-roborazzi): must pass an explicit positive integer -Plinkpoint.unitTestTimeoutMinutes=<N>",
            ),
            (
                "roborazzi timeout not strictly below job timeout-minutes",
                "            -Plinkpoint.roborazziOnly=true \\\n            -Plinkpoint.unitTestTimeoutMinutes=35 \\\n            -Plinkpoint.enableSpotless=false \\\n",
                "            -Plinkpoint.roborazziOnly=true \\\n            -Plinkpoint.unitTestTimeoutMinutes=45 \\\n            -Plinkpoint.enableSpotless=false \\\n",
                "job app-roborazzi, step app-roborazzi): -Plinkpoint.unitTestTimeoutMinutes=45 must be strictly below job timeout-minutes (45)",
            ),
            (
                "roborazzi restore-config-cache task-signature mismatched timeout flag",
                'task-signature: ":app:verifyRoborazziDebug -Plinkpoint.roborazziOnly=true -Plinkpoint.unitTestTimeoutMinutes=35 -Plinkpoint.enableSpotless=false -Plinkpoint.skipNativeBuild=true -Plinkpoint.skipFilamentMaterials=true"',
                'task-signature: ":app:verifyRoborazziDebug -Plinkpoint.roborazziOnly=true -Plinkpoint.unitTestTimeoutMinutes=30 -Plinkpoint.enableSpotless=false -Plinkpoint.skipNativeBuild=true -Plinkpoint.skipFilamentMaterials=true"',
                "job app-roborazzi, step restore-config-cache): task-signature must include -Plinkpoint.unitTestTimeoutMinutes=35 to match step app-roborazzi",
            ),
        )
        for label, target, replacement, expected_err in cases:
            with self.subTest(case=label):
                fixture = self._create_repo_fixture(writable_dirs=(".github",))
                workflow = fixture / ".github/workflows/reusable-verify.yml"
                content = workflow.read_text(encoding="utf-8")
                self.assertIn(target, content)
                workflow.write_text(content.replace(target, replacement, 1), encoding="utf-8")

                result = self._run_guardrails(fixture)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn(expected_err, result.stderr)

    def test_fails_when_app_lint_debug_depends_on_app_test_and_lint(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=(".github",))
        workflow = fixture / ".github/workflows/reusable-verify.yml"
        content = workflow.read_text(encoding="utf-8")
        target = (
            "  app-lint-debug:\n"
            "    name: Android App Debug Lint\n"
            "    needs: [detect-changes, lib-compile-debug, app-compile-debug]\n"
        )
        self.assertIn(target, content)
        workflow.write_text(
            content.replace(
                target,
                "  app-lint-debug:\n"
                "    name: Android App Debug Lint\n"
                "    needs: [detect-changes, app-checks]\n",
                1,
            ),
            encoding="utf-8",
        )

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("job app-lint-debug): needs must be", result.stderr)

    def test_fails_when_app_lint_debug_omits_lint_report_upload(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=(".github",))
        workflow = fixture / ".github/workflows/reusable-verify.yml"
        content = workflow.read_text(encoding="utf-8")
        target = (
            "          name: app-lint-debug-reports-${{ github.run_attempt }}\n"
            "          path: |\n"
            "            app/build/reports/lint-results-*.*\n"
        )
        self.assertIn(target, content)
        workflow.write_text(
            content.replace(
                target,
                "          name: app-lint-debug-reports-${{ github.run_attempt }}\n"
                "          path: |\n"
                "            app/build/reports/other-*.*\n",
                1,
            ),
            encoding="utf-8",
        )

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("must upload app/build/reports/lint-results-*.* reports on failure()", result.stderr)

    def test_fails_when_agents_md_omits_unskippable_debug_lint_doc(self) -> None:
        fixture = self._create_repo_fixture()
        agents_md = fixture / "AGENTS.md"
        content = agents_md.read_text(encoding="utf-8")
        self.assertIn("app-lint-debug", content)
        agents_md.write_text(
            content.replace("app-lint-debug", "app-lint-step"),
            encoding="utf-8",
        )

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("AGENTS.md: must document that app-tests passes --continue and app-lint-debug runs :app:lintDebug", result.stderr)

    def test_fails_when_gmd_performance_baselines_have_duplicate_keys(self) -> None:
        cases = (
            ("tools/ci/macrobenchmark_baseline.json", '"schemaVersion": 1,'),
            ("tools/ci/macrobenchmark_baseline_physical.json", '"schemaVersion": 1,'),
            ("tools/ci/pss_soak_baseline.json", '"schemaVersion": 1,'),
            ("tools/ci/thermal_stability_baseline.json", '"schemaVersion": 1,'),
        )
        for rel_path, needle in cases:
            with self.subTest(baseline=rel_path):
                fixture = self._create_repo_fixture(writable_dirs=("tools/ci",))
                target = fixture / rel_path
                content = target.read_text(encoding="utf-8")
                self.assertIn(needle, content)
                target.write_text(
                    content.replace(needle, f"{needle}\n  {needle}", 1),
                    encoding="utf-8",
                )
                result = self._run_guardrails(fixture)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn("Duplicate JSON key", result.stderr)

    def test_fails_when_macrobenchmark_baseline_missing_commit_or_spread_or_drifted(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=("tools/ci",))
        macro_path = fixture / "tools/ci/macrobenchmark_baseline.json"
        original = json.loads(macro_path.read_text(encoding="utf-8"))

        # 1) Missing commit.sha
        no_commit = json.loads(json.dumps(original))
        del no_commit["commit"]
        macro_path.write_text(json.dumps(no_commit, indent=2) + "\n", encoding="utf-8")
        res = self._run_guardrails(fixture)
        self.assertNotEqual(res.returncode, 0)
        self.assertIn("commit", res.stderr + res.stdout)

        # 2) Missing maxP95ToMedianRatio
        no_spread = json.loads(json.dumps(original))
        del no_spread["defaults"]["maxP95ToMedianRatio"]
        macro_path.write_text(json.dumps(no_spread, indent=2) + "\n", encoding="utf-8")
        res = self._run_guardrails(fixture)
        self.assertNotEqual(res.returncode, 0)
        self.assertIn("maxP95ToMedianRatio", res.stderr + res.stdout)

        # 3) Drifted defaults vs macrobenchmark-baseline-refresh.yml
        drifted = json.loads(json.dumps(original))
        drifted["defaults"]["hardThresholdPct"] = 999.0
        macro_path.write_text(json.dumps(drifted, indent=2) + "\n", encoding="utf-8")
        res = self._run_guardrails(fixture)
        self.assertNotEqual(res.returncode, 0)
        self.assertIn("hardThresholdPct", res.stderr + res.stdout)

    def test_fails_when_physical_macrobenchmark_baseline_missing_commit_spread_or_invalid_json(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=("tools/ci",))
        physical_path = fixture / "tools/ci/macrobenchmark_baseline_physical.json"
        original = json.loads(physical_path.read_text(encoding="utf-8"))

        # 1) Missing commit metadata
        no_commit = json.loads(json.dumps(original))
        del no_commit["commit"]
        physical_path.write_text(json.dumps(no_commit, indent=2) + "\n", encoding="utf-8")
        res = self._run_guardrails(fixture)
        self.assertNotEqual(res.returncode, 0)
        self.assertIn("commit", res.stderr + res.stdout)

        # 2) Missing defaults.maxP95ToMedianRatio
        no_spread = json.loads(json.dumps(original))
        del no_spread["defaults"]["maxP95ToMedianRatio"]
        physical_path.write_text(json.dumps(no_spread, indent=2) + "\n", encoding="utf-8")
        res = self._run_guardrails(fixture)
        self.assertNotEqual(res.returncode, 0)
        self.assertIn("maxP95ToMedianRatio", res.stderr + res.stdout)

        # 3) Invalid JSON
        physical_path.write_text("{not valid json\n", encoding="utf-8")
        res = self._run_guardrails(fixture)
        self.assertNotEqual(res.returncode, 0)
        self.assertIn(
            "Baseline validation failed for tools/ci/macrobenchmark_baseline_physical.json",
            res.stderr + res.stdout,
        )

    def test_fails_when_avatar_prefetch_baseline_has_copied_placeholder_metrics(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=("tools/ci",))
        bench_path = fixture / "tools/ci/benchmark_baseline.json"
        doc = json.loads(bench_path.read_text(encoding="utf-8"))
        dense = doc["benchmarks"]["AvatarPrefetchBenchmarkTest::dense_15k_prefetch_pass"]
        sparse = doc["benchmarks"]["AvatarPrefetchBenchmarkTest::sparse_prefetch_pass"]
        sparse["median"] = dense["median"]
        sparse["p95"] = dense["p95"]
        bench_path.write_text(json.dumps(doc, indent=2) + "\n", encoding="utf-8")
        res = self._run_guardrails(fixture)
        self.assertNotEqual(res.returncode, 0)
        self.assertIn("identical copied (median, p95)", res.stderr + res.stdout)

    def test_baseline_profile_anti_placeholder_no_wildcard_count_ceiling(self) -> None:
        fixture = self._create_repo_fixture()
        prof_path = fixture / "app/src/main/baseline-prof.txt"

        # 1) Wildcard-only profile must fail.
        prof_path.write_text("HSPLapp/linkpoint/viewer/Foo;->**(**)**\n", encoding="utf-8")
        res = self._run_guardrails(fixture)
        self.assertNotEqual(res.returncode, 0)
        self.assertIn("wildcard-only", res.stderr + res.stdout)

        # 2) Any wildcard count passes when concrete rules exist (no ceiling).
        lines = [f"HSPLapp/linkpoint/viewer/Class{i}->**(**)**" for i in range(37)]
        lines.append("Lapp/linkpoint/viewer/ConcreteClass;")
        prof_path.write_text("\n".join(lines) + "\n", encoding="utf-8")
        startup_path = fixture / "app/src/main/startup-prof.txt"
        startup_path.write_text("Lapp/linkpoint/viewer/MainActivity;\n", encoding="utf-8")
        res = self._run_guardrails(fixture)
        self.assertEqual(res.returncode, 0, msg=res.stderr + res.stdout)

        # 3) Strict mode enforces zero wildcard rules in baseline-prof.txt.
        prof_path.write_text(
            "HSPLapp/linkpoint/viewer/Class0->**(**)**\nLapp/linkpoint/viewer/ConcreteClass;\n",
            encoding="utf-8",
        )
        res = self._run_guardrails(fixture, env_overrides={"STRICT_BASELINE_PROFILE": "1"})
        self.assertNotEqual(res.returncode, 0)
        self.assertIn("exceeding limit 0 under STRICT_BASELINE_PROFILE=1", res.stderr + res.stdout)

        # 4) Strict mode requires non-empty startup-prof.txt with zero wildcards.
        prof_path.write_text("Lapp/linkpoint/viewer/ConcreteClass;\n", encoding="utf-8")
        startup_path = fixture / "app/src/main/startup-prof.txt"
        if startup_path.exists():
            startup_path.unlink()
        res = self._run_guardrails(fixture, env_overrides={"STRICT_BASELINE_PROFILE": "1"})
        self.assertNotEqual(res.returncode, 0)
        self.assertIn("startup-prof.txt", res.stderr + res.stdout)

        # 5) Present startup-prof.txt must not be empty or contain wildcards.
        startup_path.write_text("# comment only\n", encoding="utf-8")
        res = self._run_guardrails(fixture)
        self.assertNotEqual(res.returncode, 0)
        self.assertIn("startup-prof.txt", res.stderr + res.stdout)

        startup_path.write_text("HSPLapp/linkpoint/viewer/MainActivity;->**(**)**\n", encoding="utf-8")
        res = self._run_guardrails(fixture)
        self.assertNotEqual(res.returncode, 0)
        self.assertIn("exceeding limit 0", res.stderr + res.stdout)

        # 6) Strict mode passes when both baseline-prof.txt and startup-prof.txt are concrete.
        startup_path.write_text("Lapp/linkpoint/viewer/MainActivity;\n", encoding="utf-8")
        res = self._run_guardrails(fixture, env_overrides={"STRICT_BASELINE_PROFILE": "1"})
        self.assertEqual(
            res.returncode,
            0,
            msg=f"Expected exit code 0 in strict mode.\nstdout:\n{res.stdout}\nstderr:\n{res.stderr}",
        )

    def test_emits_non_blocking_uncalibrated_device_ratchet_status_and_summary(self) -> None:
        fixture = self._create_repo_fixture()
        summary_file = fixture / "step_summary.md"
        summary_file.write_text("", encoding="utf-8")

        res = self._run_guardrails(
            fixture,
            env_overrides={"GITHUB_STEP_SUMMARY": str(summary_file)},
        )
        self.assertEqual(
            res.returncode,
            0,
            msg=f"Expected non-blocking status line with exit 0.\nstdout:\n{res.stdout}\nstderr:\n{res.stderr}",
        )
        self.assertIn(
            "[check_repo_guardrails] STATUS: uncalibrated device baseline ratchets remaining at 0 (5/5):",
            res.stdout,
        )
        for ratchet_name in (
            "EMULATOR_MACROBENCHMARK_STRICT",
            "PHYSICAL_MACROBENCHMARK_STRICT",
            "PSS_SOAK_STRICT",
            "THERMAL_STABILITY_STRICT",
            "STRICT_BASELINE_PROFILE",
        ):
            self.assertIn(ratchet_name, res.stdout)
        self.assertIn("emulatorMacrobenchmarkFailOnNew", res.stdout)
        self.assertIn("physicalMacrobenchmarkFailOnNew", res.stdout)

        summary_text = summary_file.read_text(encoding="utf-8")
        self.assertIn("### Device Baseline Ratchet Status", summary_text)
        self.assertIn("Uncalibrated strict ratchets remaining at `0` (5/5):", summary_text)
        self.assertIn("`EMULATOR_MACROBENCHMARK_STRICT`", summary_text)
        self.assertIn("`emulatorMacrobenchmarkFailOnNew`", summary_text)

        # Partially enabling STRICT_BASELINE_PROFILE reduces the uncalibrated count to 4/5.
        (fixture / "app/src/main/baseline-prof.txt").write_text(
            "Lapp/linkpoint/viewer/ConcreteClass;\n", encoding="utf-8"
        )
        (fixture / "app/src/main/startup-prof.txt").write_text(
            "Lapp/linkpoint/viewer/MainActivity;\n", encoding="utf-8"
        )
        summary_file.write_text("", encoding="utf-8")
        res_partial = self._run_guardrails(
            fixture,
            env_overrides={
                "STRICT_BASELINE_PROFILE": "1",
                "GITHUB_STEP_SUMMARY": str(summary_file),
            },
        )
        self.assertEqual(res_partial.returncode, 0, msg=res_partial.stderr)
        self.assertIn(
            "[check_repo_guardrails] STATUS: uncalibrated device baseline ratchets remaining at 0 (4/5):",
            res_partial.stdout,
        )
        self.assertNotIn("STRICT_BASELINE_PROFILE", summary_file.read_text(encoding="utf-8"))

    def test_promotion_readiness_warns_on_uncalibrated_renderer_traces_and_missing_startup_profile_until_locked(
        self,
    ) -> None:
        fixture = self._create_repo_fixture(writable_dirs=("tools/ci",))
        summary_file = fixture / "step_summary.md"
        summary_file.write_text("", encoding="utf-8")

        # 1) Uncalibrated baselines + missing startup-prof.txt emit explicit non-blocking CI warnings.
        res_uncal = self._run_guardrails(
            fixture,
            env_overrides={"GITHUB_STEP_SUMMARY": str(summary_file)},
        )
        self.assertEqual(res_uncal.returncode, 0, msg=res_uncal.stderr)
        self.assertIn("::warning title=Promotion readiness (emulator-macrobenchmark)::", res_uncal.stdout)
        self.assertIn("::warning title=Promotion readiness (physical-macrobenchmark)::", res_uncal.stdout)
        self.assertIn("::warning title=Promotion readiness (profile)::", res_uncal.stdout)
        summary_uncal = summary_file.read_text(encoding="utf-8")
        self.assertIn("Promotion readiness warning (`emulator-macrobenchmark`)", summary_uncal)
        self.assertIn("Promotion readiness warning (`physical-macrobenchmark`)", summary_uncal)
        self.assertIn("Promotion readiness warning (`profile`)", summary_uncal)

        # 2) Locking profile scope (concrete baseline-prof + startup-prof + STRICT_BASELINE_PROFILE=1)
        #    clears only the profile promotion-readiness warning.
        (fixture / "app/src/main/baseline-prof.txt").write_text(
            "Lapp/linkpoint/viewer/ConcreteClass;->run()V\n", encoding="utf-8"
        )
        (fixture / "app/src/main/startup-prof.txt").write_text(
            "Lapp/linkpoint/viewer/MainActivity;->onCreate(Landroid/os/Bundle;)V\n",
            encoding="utf-8",
        )
        summary_file.write_text("", encoding="utf-8")
        res_profile_locked = self._run_guardrails(
            fixture,
            env_overrides={
                "STRICT_BASELINE_PROFILE": "1",
                "GITHUB_STEP_SUMMARY": str(summary_file),
            },
        )
        self.assertEqual(res_profile_locked.returncode, 0, msg=res_profile_locked.stderr)
        self.assertNotIn("::warning title=Promotion readiness (profile)::", res_profile_locked.stdout)
        self.assertIn("::warning title=Promotion readiness (emulator-macrobenchmark)::", res_profile_locked.stdout)
        self.assertIn("::warning title=Promotion readiness (physical-macrobenchmark)::", res_profile_locked.stdout)

        # Helper to add valid provenance + all required renderer trace entries to a macrobenchmark baseline.
        def _calibrate_macrobenchmark_baseline(path: Path, workflow_name: str) -> None:
            data = json.loads(path.read_text(encoding="utf-8"))
            benchmarks = data["benchmarks"]
            viewport_cases: list[tuple[str, str, str]] = []
            seen: set[tuple[str, str]] = set()
            for key, entry in list(benchmarks.items()):
                suite = str(entry.get("suite") or key.split("::", 1)[0])
                metric = str(entry.get("metric") or key.split("::", 1)[1])
                case_name = metric.split(".", 1)[0]
                if case_name.startswith("viewport") and (suite, case_name) not in seen:
                    seen.add((suite, case_name))
                    viewport_cases.append((suite, case_name, str(entry.get("tier") or "pr")))
            for suite, case_name, tier in viewport_cases:
                for trace_metric in (
                    "rendererFrameDurationMs",
                    "rendererRenderDurationMs",
                    "rendererGpuSubmitSwapDurationMs",
                ):
                    for pct, median_val in (("P50", 10.0), ("P95", 13.0), ("P99", 15.0)):
                        k = f"{suite}::{case_name}.{trace_metric}.{pct}"
                        benchmarks[k] = {
                            "suite": suite,
                            "metric": f"{case_name}.{trace_metric}.{pct}",
                            "unit": "ms",
                            "direction": "lower_is_better",
                            "sampleCount": 5,
                            "median": median_val,
                            "p95": median_val * 1.15,
                            "tier": tier,
                        }
            data["commit"] = {
                "sha": "a" * 40,
                "ref": "refs/heads/main",
                "workflow": workflow_name,
                "runId": "987654321",
                "benchmarksSha256": report_benchmarks.compute_benchmarks_digest(benchmarks),
            }
            path.write_text(json.dumps(data, indent=2) + "\n", encoding="utf-8")

        # 3) Locking emulator macrobenchmark clears emulator warning while physical warning remains.
        _calibrate_macrobenchmark_baseline(
            fixture / "tools/ci/macrobenchmark_baseline.json",
            "Macrobenchmark Baseline Refresh",
        )
        summary_file.write_text("", encoding="utf-8")
        res_emu_locked = self._run_guardrails(
            fixture,
            env_overrides={
                "STRICT_BASELINE_PROFILE": "1",
                "EMULATOR_MACROBENCHMARK_STRICT": "1",
                "GITHUB_STEP_SUMMARY": str(summary_file),
            },
        )
        self.assertEqual(res_emu_locked.returncode, 0, msg=res_emu_locked.stderr)
        self.assertNotIn("::warning title=Promotion readiness (emulator-macrobenchmark)::", res_emu_locked.stdout)
        self.assertNotIn("::warning title=Promotion readiness (profile)::", res_emu_locked.stdout)
        self.assertIn("::warning title=Promotion readiness (physical-macrobenchmark)::", res_emu_locked.stdout)

        # 4) Locking physical macrobenchmark clears all three promotion-readiness warnings.
        _calibrate_macrobenchmark_baseline(
            fixture / "tools/ci/macrobenchmark_baseline_physical.json",
            "Physical Device Lab",
        )
        summary_file.write_text("", encoding="utf-8")
        res_all_locked = self._run_guardrails(
            fixture,
            env_overrides={
                "STRICT_BASELINE_PROFILE": "1",
                "EMULATOR_MACROBENCHMARK_STRICT": "1",
                "PHYSICAL_MACROBENCHMARK_STRICT": "1",
                "GITHUB_STEP_SUMMARY": str(summary_file),
            },
        )
        self.assertEqual(res_all_locked.returncode, 0, msg=res_all_locked.stderr)
        self.assertNotIn("::warning title=Promotion readiness (", res_all_locked.stdout)
        self.assertNotIn("Promotion readiness warning (", summary_file.read_text(encoding="utf-8"))

    def test_renderer_trace_catalog_guardrail_flags_partial_core_baseline_and_clears_at_full_catalog(
        self,
    ) -> None:
        import perfetto_trace_catalog

        core_count = len(perfetto_trace_catalog.CORE_VIEWPORT_RENDERER_TRACE_METRICS)
        subsystem_count = len(perfetto_trace_catalog.SUBSYSTEM_VIEWPORT_RENDERER_TRACE_METRICS)
        total_count = len(perfetto_trace_catalog.ALL_VIEWPORT_RENDERER_TRACE_METRICS)
        self.assertGreaterEqual(total_count, 18)
        self.assertGreaterEqual(subsystem_count, 15)

        fixture = self._create_repo_fixture(writable_dirs=("tools/ci",))
        summary_file = fixture / "step_summary.md"
        emu_path = fixture / "tools/ci/macrobenchmark_baseline.json"
        phys_path = fixture / "tools/ci/macrobenchmark_baseline_physical.json"

        def _add_trace_metrics(path: Path, metrics: tuple[str, ...], workflow_name: str) -> None:
            data = json.loads(path.read_text(encoding="utf-8"))
            benchmarks = data["benchmarks"]
            viewport_cases: list[tuple[str, str, str]] = []
            seen: set[tuple[str, str]] = set()
            for key, entry in list(benchmarks.items()):
                suite = str(entry.get("suite") or key.split("::", 1)[0])
                metric = str(entry.get("metric") or key.split("::", 1)[1])
                case_name = metric.split(".", 1)[0]
                if case_name.startswith("viewport") and (suite, case_name) not in seen:
                    seen.add((suite, case_name))
                    viewport_cases.append((suite, case_name, str(entry.get("tier") or "pr")))
            for suite, case_name, tier in viewport_cases:
                for trace_metric in metrics:
                    for pct, median_val in (("P50", 10.0), ("P95", 13.0), ("P99", 15.0)):
                        k = f"{suite}::{case_name}.{trace_metric}.{pct}"
                        benchmarks[k] = {
                            "suite": suite,
                            "metric": f"{case_name}.{trace_metric}.{pct}",
                            "unit": "ms",
                            "direction": "lower_is_better",
                            "sampleCount": 5,
                            "median": median_val,
                            "p95": median_val * 1.15,
                            "tier": tier,
                        }
            data["commit"] = {
                "sha": "b" * 40,
                "ref": "refs/heads/main",
                "workflow": workflow_name,
                "runId": "987654322",
                "benchmarksSha256": report_benchmarks.compute_benchmarks_digest(benchmarks),
            }
            path.write_text(json.dumps(data, indent=2) + "\n", encoding="utf-8")

        # 1) Partial core-only baseline (omitting all subsystem traces) must still be flagged
        #    under both STRICT=0 (Promotion readiness) and STRICT=1 (Renderer trace coverage).
        _add_trace_metrics(
            emu_path,
            perfetto_trace_catalog.CORE_VIEWPORT_RENDERER_TRACE_METRICS,
            "Macrobenchmark Baseline Refresh",
        )
        summary_file.write_text("", encoding="utf-8")
        res_partial_unlocked = self._run_guardrails(
            fixture,
            env_overrides={"GITHUB_STEP_SUMMARY": str(summary_file)},
        )
        self.assertEqual(res_partial_unlocked.returncode, 0, msg=res_partial_unlocked.stderr)
        self.assertIn(
            f"::warning title=Promotion readiness (emulator-macrobenchmark)::tools/ci/macrobenchmark_baseline.json covers {core_count}/{total_count} cataloged 3D renderer trace metric(s) (missing 0/{core_count} core, {subsystem_count}/{subsystem_count} subsystem:",
            res_partial_unlocked.stdout,
        )
        self.assertIn(
            f"Promotion readiness warning (`emulator-macrobenchmark`): `tools/ci/macrobenchmark_baseline.json` covers {core_count}/{total_count} cataloged 3D renderer trace metrics (missing 0 core, {subsystem_count} subsystem; `EMULATOR_MACROBENCHMARK_STRICT=0`).",
            summary_file.read_text(encoding="utf-8"),
        )

        summary_file.write_text("", encoding="utf-8")
        res_partial_locked = self._run_guardrails(
            fixture,
            env_overrides={
                "EMULATOR_MACROBENCHMARK_STRICT": "1",
                "GITHUB_STEP_SUMMARY": str(summary_file),
            },
        )
        self.assertEqual(res_partial_locked.returncode, 0, msg=res_partial_locked.stderr)
        self.assertIn(
            f"::warning title=Renderer trace coverage (emulator-macrobenchmark)::tools/ci/macrobenchmark_baseline.json covers {core_count}/{total_count} cataloged 3D renderer trace metric(s) (missing 0/{core_count} core, {subsystem_count}/{subsystem_count} subsystem:",
            res_partial_locked.stdout,
        )
        self.assertIn(
            f"Renderer trace coverage warning (`emulator-macrobenchmark`): `tools/ci/macrobenchmark_baseline.json` covers {core_count}/{total_count} cataloged 3D renderer trace metrics (missing 0 core, {subsystem_count} subsystem).",
            summary_file.read_text(encoding="utf-8"),
        )

        # 2) Full-catalog calibration clears both Promotion readiness and Renderer trace coverage warnings.
        _add_trace_metrics(
            emu_path,
            perfetto_trace_catalog.ALL_VIEWPORT_RENDERER_TRACE_METRICS,
            "Macrobenchmark Baseline Refresh",
        )
        _add_trace_metrics(
            phys_path,
            perfetto_trace_catalog.ALL_VIEWPORT_RENDERER_TRACE_METRICS,
            "Physical Device Lab",
        )
        summary_file.write_text("", encoding="utf-8")
        res_full = self._run_guardrails(
            fixture,
            env_overrides={
                "EMULATOR_MACROBENCHMARK_STRICT": "1",
                "PHYSICAL_MACROBENCHMARK_STRICT": "1",
                "GITHUB_STEP_SUMMARY": str(summary_file),
            },
        )
        self.assertEqual(res_full.returncode, 0, msg=res_full.stderr)
        self.assertNotIn("Promotion readiness (emulator-macrobenchmark)", res_full.stdout)
        self.assertNotIn("Promotion readiness (physical-macrobenchmark)", res_full.stdout)
        self.assertNotIn("Renderer trace coverage (emulator-macrobenchmark)", res_full.stdout)
        self.assertNotIn("Renderer trace coverage (physical-macrobenchmark)", res_full.stdout)

    def test_fails_when_pss_soak_or_thermal_baseline_drifts_from_refresh_workflow(self) -> None:
        cases = (
            ("tools/ci/pss_soak_baseline.json", '"hardThresholdPct": 50.0', '"hardThresholdPct": 99.0'),
            ("tools/ci/thermal_stability_baseline.json", '"hardThresholdPct": 30.0', '"hardThresholdPct": 99.0'),
        )
        for rel_path, old_str, new_str in cases:
            with self.subTest(baseline=rel_path):
                fixture = self._create_repo_fixture(writable_dirs=("tools/ci",))
                target = fixture / rel_path
                content = target.read_text(encoding="utf-8")
                self.assertIn(old_str, content)
                target.write_text(content.replace(old_str, new_str, 1), encoding="utf-8")
                result = self._run_guardrails(fixture)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn("drifted from", result.stderr)

    def test_fails_when_distinct_jobs_share_unallowlisted_config_cache_scope(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=(".github",))
        target = fixture / ".github/workflows/reusable-verify.yml"
        original = target.read_text(encoding="utf-8")
        needle = "scope: app-lint-debug"
        replacement = "scope: app-lint-release"
        self.assertIn(needle, original)
        target.write_text(original.replace(needle, replacement, 1), encoding="utf-8")

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("gradle configuration-cache: duplicate (key-version, scope)", result.stderr)
        self.assertIn("app-lint-debug", result.stderr)
        self.assertIn("app-lint-release", result.stderr)

    def test_fails_when_gmd_workflow_omits_no_configuration_cache(self) -> None:
        no_config_cache_line_re = re.compile(r"(?m)^[ \t]*--no-configuration-cache\b[^\n]*\n?")
        for wf_name, anchor in (
            ("pss-soak-baseline-refresh.yml", ":app:pixel6Api34AtdDebugAndroidTest"),
            ("thermal-stability-baseline-refresh.yml", ":app:pixel6Api34AtdDebugAndroidTest"),
            ("macrobenchmark-baseline-refresh.yml", ":macrobenchmark:pixel6Api34AtdBenchmarkAndroidTest"),
            ("baseline-profile-refresh.yml", ":macrobenchmark:pixel6Api34AtdBenchmarkAndroidTest"),
            ("reusable-verify.yml", ":app:pixel6Api34AtdDebugAndroidTest"),
            ("reusable-verify.yml", ":macrobenchmark:pixel6Api34AtdBenchmarkAndroidTest"),
        ):
            with self.subTest(workflow=wf_name, anchor=anchor):
                fixture = self._create_repo_fixture(writable_dirs=(".github",))
                target = fixture / ".github/workflows" / wf_name
                original = target.read_text(encoding="utf-8")
                anchor_idx = original.find(anchor)
                self.assertNotEqual(
                    anchor_idx,
                    -1,
                    msg=f"Expected anchor {anchor!r} in {wf_name}",
                )
                match = no_config_cache_line_re.search(original, anchor_idx)
                self.assertIsNotNone(
                    match,
                    msg=f"Expected --no-configuration-cache line after {anchor!r} in {wf_name}",
                )
                assert match is not None
                mutated = original[:match.start()] + original[match.end():]
                target.write_text(mutated, encoding="utf-8")

                result = self._run_guardrails(fixture)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn(
                    "Gradle Managed Device invocation must pass --no-configuration-cache",
                    result.stderr,
                )
                self.assertIn(wf_name, result.stderr)

    def test_fails_when_gmd_job_uses_config_cache_steps(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=(".github",))
        target = fixture / ".github/workflows/pss-soak-baseline-refresh.yml"
        original = target.read_text(encoding="utf-8")
        anchor = "      - name: Set up and restore ccache (app-instrumentation)\n"
        self.assertIn(anchor, original)
        injected = (
            "      - name: Restore Gradle configuration cache (pss-soak)\n"
            "        id: restore-config-cache\n"
            "        uses: ./.github/actions/setup-gradle-config-cache\n"
            "        with:\n"
            "          scope: pss-soak\n"
            "          key-version: v3\n"
            "          path: .gradle/configuration-cache\n\n"
            + anchor
        )
        target.write_text(original.replace(anchor, injected, 1), encoding="utf-8")

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn(
            "Gradle Managed Device job must not restore or save .gradle/configuration-cache",
            result.stderr,
        )
        self.assertIn("pss-soak-baseline-refresh.yml", result.stderr)

    def test_allows_explicitly_allowlisted_shared_config_cache_scope_pair(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=(".github",))
        reusable = fixture / ".github/workflows/reusable-verify.yml"
        bench_refresh = fixture / ".github/workflows/benchmark-baseline-refresh.yml"
        needle = "scope: benchmarks"
        shared_scope = "scope: benchmarks-allowlisted-probe"

        reusable_original = reusable.read_text(encoding="utf-8")
        bench_original = bench_refresh.read_text(encoding="utf-8")
        self.assertIn(needle, reusable_original)
        self.assertIn(needle, bench_original)
        reusable.write_text(reusable_original.replace(needle, shared_scope), encoding="utf-8")
        bench_refresh.write_text(
            bench_original.replace(needle, shared_scope),
            encoding="utf-8",
        )

        allowed_result = self._run_guardrails(fixture)
        self.assertEqual(
            allowed_result.returncode,
            0,
            msg=(
                "Expected allowlisted shared config-cache scope pair to pass.\n"
                f"stdout:\n{allowed_result.stdout}\nstderr:\n{allowed_result.stderr}"
            ),
        )

        # Adding an unallowlisted job to the same shared scope must still fail.
        reusable_mutated = reusable.read_text(encoding="utf-8")
        extra_needle = "scope: app-build"
        self.assertIn(extra_needle, reusable_mutated)
        reusable.write_text(
            reusable_mutated.replace(extra_needle, shared_scope, 1),
            encoding="utf-8",
        )

        rejected_result = self._run_guardrails(fixture)
        self.assertNotEqual(rejected_result.returncode, 0)
        self.assertIn("gradle configuration-cache: duplicate (key-version, scope)", rejected_result.stderr)
        self.assertIn("app-build", rejected_result.stderr)

    def test_fails_when_config_cache_omits_task_signature_or_build_logic_path(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=(".github",))
        reusable = fixture / ".github/workflows/reusable-verify.yml"
        original = reusable.read_text(encoding="utf-8")

        task_sig_line = '          task-signature: ":app:verifyRoborazziDebug -Plinkpoint.roborazziOnly=true -Plinkpoint.unitTestTimeoutMinutes=35 -Plinkpoint.enableSpotless=false -Plinkpoint.skipNativeBuild=true -Plinkpoint.skipFilamentMaterials=true"\n'
        self.assertIn(task_sig_line, original)
        reusable.write_text(original.replace(task_sig_line, "", 1), encoding="utf-8")

        missing_sig_result = self._run_guardrails(fixture)
        self.assertNotEqual(missing_sig_result.returncode, 0)
        self.assertIn("must define a non-empty task-signature", missing_sig_result.stderr)
        self.assertIn("app-roborazzi", missing_sig_result.stderr)

        # Restore task-signature, but omit build-logic/build or build-logic/.gradle from restore paths.
        target_block = (
            "      - name: Restore Gradle configuration cache (app-roborazzi)\n"
            "        id: restore-config-cache\n"
            "        uses: ./.github/actions/setup-gradle-config-cache\n"
            "        with:\n"
            "          scope: app-roborazzi\n"
            "          key-version: v5\n"
            '          task-signature: ":app:verifyRoborazziDebug -Plinkpoint.roborazziOnly=true -Plinkpoint.unitTestTimeoutMinutes=35 -Plinkpoint.enableSpotless=false -Plinkpoint.skipNativeBuild=true -Plinkpoint.skipFilamentMaterials=true"\n'
            "          path: |\n"
            "            .gradle/configuration-cache\n"
            "            build-logic/.gradle\n"
            "            build-logic/build\n"
            "            ~/.gradle/caches/*/dependencies-accessors\n"
        )
        self.assertIn(target_block, original)
        reusable.write_text(
            original.replace(target_block, target_block.replace("            build-logic/build\n", ""), 1),
            encoding="utf-8",
        )
        missing_path_result = self._run_guardrails(fixture)
        self.assertNotEqual(missing_path_result.returncode, 0)
        self.assertIn("path must include build-logic/build", missing_path_result.stderr)
        self.assertIn("app-roborazzi", missing_path_result.stderr)

        reusable.write_text(
            original.replace(target_block, target_block.replace("            build-logic/.gradle\n", ""), 1),
            encoding="utf-8",
        )
        missing_gradle_path_result = self._run_guardrails(fixture)
        self.assertNotEqual(missing_gradle_path_result.returncode, 0)
        self.assertIn("path must include build-logic/.gradle", missing_gradle_path_result.stderr)
        self.assertIn("app-roborazzi", missing_gradle_path_result.stderr)

    def test_physical_device_lab_guardrails_pass_on_hardened_workflow(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=(".github",))
        result = self._run_guardrails(fixture)
        self.assertEqual(
            result.returncode,
            0,
            msg=f"Expected hardened physical-device-lab.yml to pass guardrails.\nstdout:\n{result.stdout}\nstderr:\n{result.stderr}",
        )

    def test_physical_device_lab_guardrails_reject_missing_environment(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=(".github",))
        workflow = fixture / ".github/workflows/physical-device-lab.yml"
        original = workflow.read_text(encoding="utf-8")
        needle = "    environment: physical-device-lab\n"
        self.assertIn(needle, original)
        workflow.write_text(original.replace(needle, "", 1), encoding="utf-8")

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("physical-device-lab.yml (job ftl-preflight): preflight job must target environment: physical-device-lab", result.stderr)

    def test_physical_device_lab_guardrails_reject_id_token_write_in_preflight(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=(".github",))
        workflow = fixture / ".github/workflows/physical-device-lab.yml"
        original = workflow.read_text(encoding="utf-8")
        needle = (
            "  ftl-preflight:\n"
            "    name: Preflight Firebase Test Lab Configuration\n"
            "    if: >-\n"
            "      github.repository == 'Kaleaon/Linkpoint-Android' &&\n"
            "      github.ref == 'refs/heads/main'\n"
            "    environment: physical-device-lab\n"
            "    runs-on: ubuntu-latest\n"
            "    timeout-minutes: 5\n"
            "    permissions:\n"
            "      contents: read\n"
        )
        replacement = needle + "      id-token: write\n"
        self.assertIn(needle, original)
        workflow.write_text(original.replace(needle, replacement, 1), encoding="utf-8")

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("preflight job permissions must be strictly {contents: read} without id-token: write", result.stderr)

    def test_physical_device_lab_guardrails_reject_missing_preflight_gate_on_dispatch_job(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=(".github",))
        workflow = fixture / ".github/workflows/physical-device-lab.yml"
        original = workflow.read_text(encoding="utf-8")
        needle = "      needs.ftl-preflight.outputs.ftl_configured == 'true' &&\n"
        self.assertIn(needle, original)
        workflow.write_text(original.replace(needle, "", 1), encoding="utf-8")

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("FTL dispatch job must gate on needs.ftl-preflight.outputs.ftl_configured == 'true'", result.stderr)

    def test_physical_device_lab_guardrails_reject_missing_preflight_gate_on_build_jobs(self) -> None:
        gate_line = (
            "      (needs.ftl-preflight.outputs.ftl_configured == 'true' || "
            "(github.event_name == 'workflow_dispatch' && inputs.build_only_if_unconfigured == true)) &&\n"
        )
        for job_id, occurrence in (("build-instrumentation-apks", 0), ("build-benchmark-apks", 1)):
            with self.subTest(job=job_id, case="removes ftl_configured gate"):
                fixture = self._create_repo_fixture(writable_dirs=(".github",))
                workflow = fixture / ".github/workflows/physical-device-lab.yml"
                original = workflow.read_text(encoding="utf-8")
                parts = original.split(gate_line)
                self.assertEqual(len(parts), 3, msg="Expected exact ftl_configured build gate on both APK build jobs")
                mutated = gate_line.join(parts[: occurrence + 1]) + gate_line.join(parts[occurrence + 1 :])
                workflow.write_text(mutated, encoding="utf-8")

                result = self._run_guardrails(fixture)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn(
                    f"physical-device-lab.yml (job {job_id}): build job must gate scheduled runs on needs.ftl-preflight.outputs.ftl_configured == 'true'",
                    result.stderr,
                )

            with self.subTest(job=job_id, case="allows unguarded build_only_if_unconfigured bypass"):
                fixture = self._create_repo_fixture(writable_dirs=(".github",))
                workflow = fixture / ".github/workflows/physical-device-lab.yml"
                original = workflow.read_text(encoding="utf-8")
                parts = original.split(gate_line)
                self.assertEqual(len(parts), 3)
                bad_gate = (
                    "      (needs.ftl-preflight.outputs.ftl_configured == 'true' || "
                    "inputs.build_only_if_unconfigured == true) &&\n"
                )
                mutated = (
                    gate_line.join(parts[: occurrence + 1])
                    + bad_gate
                    + gate_line.join(parts[occurrence + 1 :])
                )
                workflow.write_text(mutated, encoding="utf-8")

                result = self._run_guardrails(fixture)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn(
                    f"physical-device-lab.yml (job {job_id}): build_only_if_unconfigured bypass must be strictly scoped to github.event_name == 'workflow_dispatch' && inputs.build_only_if_unconfigured == true",
                    result.stderr,
                )

    def test_physical_device_lab_guardrails_reject_relaxed_main_gate(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=(".github",))
        workflow = fixture / ".github/workflows/physical-device-lab.yml"
        original = workflow.read_text(encoding="utf-8")
        needle = (
            "  ftl-instrumentation:\n"
            "    name: Physical ARM64 Instrumentation Dispatch (FTL)\n"
            "    needs: [ftl-preflight, build-instrumentation-apks]\n"
            "    if: >-\n"
            "      github.repository == 'Kaleaon/Linkpoint-Android' &&\n"
            "      github.ref == 'refs/heads/main' &&\n"
        )
        replacement = (
            "  ftl-instrumentation:\n"
            "    name: Physical ARM64 Instrumentation Dispatch (FTL)\n"
            "    needs: [ftl-preflight, build-instrumentation-apks]\n"
            "    if: >-\n"
            "      github.repository == 'Kaleaon/Linkpoint-Android' &&\n"
            "      (github.event_name == 'workflow_dispatch' || github.ref == 'refs/heads/main') &&\n"
        )
        self.assertIn(needle, original)
        workflow.write_text(original.replace(needle, replacement, 1), encoding="utf-8")

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("must not allow workflow_dispatch to bypass refs/heads/main", result.stderr)

    def test_physical_device_lab_guardrails_reject_checkout_and_gradlew_in_id_token_job(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=(".github",))
        workflow = fixture / ".github/workflows/physical-device-lab.yml"
        original = workflow.read_text(encoding="utf-8")
        needle = "      - name: Download ARM64 instrumentation APKs\n"
        injected = (
            "      - name: Check out repository\n"
            "        uses: actions/checkout@3d3c42e5aac5ba805825da76410c181273ba90b1 # v7.0.1\n"
            "      - name: Run gradle\n"
            "        run: ./gradlew --version\n"
            + needle
        )
        self.assertIn(needle, original)
        workflow.write_text(original.replace(needle, injected, 1), encoding="utf-8")

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("id-token: write job must not run actions/checkout", result.stderr)
        self.assertIn("id-token: write job must not invoke ./gradlew", result.stderr)

    def test_physical_device_lab_guardrails_reject_missing_always_shred_step(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=(".github",))
        workflow = fixture / ".github/workflows/physical-device-lab.yml"
        original = workflow.read_text(encoding="utf-8")
        needle = "      - name: Shred and remove temporary GCP OIDC credentials\n        if: always()\n"
        replacement = "      - name: Shred and remove temporary GCP OIDC credentials\n        if: success()\n"
        self.assertIn(needle, original)
        workflow.write_text(original.replace(needle, replacement, 1), encoding="utf-8")

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("must shred github-oidc-token.txt and gcp-wif-cred.json in an if: always() step", result.stderr)

    def test_physical_device_lab_guardrails_reject_missing_input_validation(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=(".github",))
        workflow = fixture / ".github/workflows/physical-device-lab.yml"
        original = workflow.read_text(encoding="utf-8")
        needle = '          if [[ ! "${DEVICE_TIMEOUT}" =~ ^([1-9]|[1-3][0-9]|4[0-5])m$ ]]; then\n'
        replacement = '          if false; then\n'
        self.assertIn(needle, original)
        workflow.write_text(original.replace(needle, replacement, 1), encoding="utf-8")

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("must validate DEVICE_MODEL, DEVICE_OS_VERSION, and DEVICE_TIMEOUT before invoking gcloud", result.stderr)

    def test_physical_device_lab_guardrails_reject_secrets_in_unprivileged_job(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=(".github",))
        workflow = fixture / ".github/workflows/physical-device-lab.yml"
        original = workflow.read_text(encoding="utf-8")
        needle = "      - name: Stage ARM64 instrumentation APKs\n"
        injected = (
            "      - name: Probe secret\n"
            "        env:\n"
            "          LEAK: ${{ secrets.GCP_SERVICE_ACCOUNT }}\n"
            "        run: echo ok\n"
            + needle
        )
        self.assertIn(needle, original)
        workflow.write_text(original.replace(needle, injected, 1), encoding="utf-8")

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("unprivileged job must not reference secrets.*", result.stderr)

    def test_rejects_yaml_workflow_and_nested_composite_checkout_omitting_persist_false(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=(".github",))
        workflow = fixture / ".github/workflows/synthetic-checkout.yaml"
        workflow.write_text(
            "name: Synthetic checkout test\n"
            "on: [push]\n"
            "jobs:\n"
            "  verify:\n"
            "    runs-on: ubuntu-latest\n"
            "    steps:\n"
            "      - name: Check out\n"
            "        uses: Actions/Checkout@3d3c42e5aac5ba805825da76410c181273ba90b1\n",
            encoding="utf-8",
        )
        action = fixture / ".github/actions/synthetic/nested/action.yaml"
        action.parent.mkdir(parents=True)
        action.write_text(
            "name: Synthetic checkout test\n"
            "description: Test nested composite checkout guardrail\n"
            "runs:\n"
            "  using: composite\n"
            "  steps:\n"
            "    - name: Check out\n"
            "      uses: actions/checkout@3d3c42e5aac5ba805825da76410c181273ba90b1\n",
            encoding="utf-8",
        )
        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn(
            '.github/workflows/synthetic-checkout.yaml (job verify, "Check out"): '
            "actions/checkout must set persist-credentials: false",
            result.stderr,
        )
        self.assertIn(
            '.github/actions/synthetic/nested/action.yaml (composite, "Check out"): '
            "actions/checkout must set persist-credentials: false",
            result.stderr,
        )

    def test_rejects_workflow_checkout_omitting_persist_credentials_false(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=(".github",))
        workflow = fixture / ".github/workflows/publish.yml"
        original = workflow.read_text(encoding="utf-8")
        needle = (
            "      - name: Check out verified commit\n"
            "        uses: actions/checkout@3d3c42e5aac5ba805825da76410c181273ba90b1 # v7.0.1\n"
            "        with:\n"
            "          persist-credentials: false\n"
        )
        replacement = (
            "      - name: Check out verified commit\n"
            "        uses: actions/checkout@3d3c42e5aac5ba805825da76410c181273ba90b1 # v7.0.1\n"
            "        with:\n"
        )
        self.assertIn(needle, original)
        workflow.write_text(original.replace(needle, replacement, 1), encoding="utf-8")

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn(
            '.github/workflows/publish.yml (job build, "Check out verified commit"): '
            "actions/checkout must set persist-credentials: false",
            result.stderr,
        )

    def test_rejects_write_workflows_omitting_persist_credentials_false_with_zero_exceptions(self) -> None:
        cases = (
            (
                ".github/workflows/refresh-verification-metadata.yml",
                "commit-and-comment",
                "Check out PR commit",
                (
                    "          rm -rf trusted-base\n"
                    "\n"
                    "      - name: Check out PR commit\n"
                    "        if: steps.validate.outputs.should_run == 'true'\n"
                    "        uses: actions/checkout@3d3c42e5aac5ba805825da76410c181273ba90b1 # v7.0.1\n"
                    "        with:\n"
                    "          ref: ${{ steps.validate.outputs.head_sha }}\n"
                    "          fetch-depth: 0\n"
                    "          persist-credentials: false\n"
                ),
            ),
            (
                ".github/workflows/promote-device-baselines.yml",
                "open-promotion-pr",
                "Check out main",
                (
                    "      - name: Check out main\n"
                    "        if: steps.check-bundle.outputs.available == 'true'\n"
                    "        uses: actions/checkout@3d3c42e5aac5ba805825da76410c181273ba90b1 # v7.0.1\n"
                    "        with:\n"
                    "          ref: ${{ github.sha }}\n"
                    "          fetch-depth: 0\n"
                    "          persist-credentials: false\n"
                ),
            ),
            (
                ".github/workflows/sync-branches.yml",
                "sync-branches",
                "Check out repository",
                (
                    "      - name: Check out repository\n"
                    "        uses: actions/checkout@3d3c42e5aac5ba805825da76410c181273ba90b1 # v7.0.1\n"
                    "        with:\n"
                    "          fetch-depth: 1\n"
                    "          persist-credentials: false\n"
                ),
            ),
        )
        for rel_path, job_id, step_name, needle in cases:
            with self.subTest(workflow=rel_path):
                fixture = self._create_repo_fixture(writable_dirs=(".github",))
                workflow = fixture / rel_path
                original = workflow.read_text(encoding="utf-8")
                self.assertIn(needle, original)
                replacement = needle.replace("          persist-credentials: false\n", "")
                workflow.write_text(original.replace(needle, replacement, 1), encoding="utf-8")

                result = self._run_guardrails(fixture)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn(
                    f'{rel_path} (job {job_id}, "{step_name}"): '
                    "actions/checkout must set persist-credentials: false",
                    result.stderr,
                )

    def test_rejects_composite_action_checkout_omitting_persist_credentials_false(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=(".github",))
        action_dir = fixture / ".github/actions/synthetic-checkout-test"
        action_dir.mkdir(parents=True, exist_ok=True)
        (action_dir / "action.yml").write_text(
            "name: Synthetic checkout test\n"
            "description: Test composite action checkout guardrail\n"
            "runs:\n"
            "  using: composite\n"
            "  steps:\n"
            "    - name: Check out in composite\n"
            "      uses: actions/checkout@3d3c42e5aac5ba805825da76410c181273ba90b1 # v7.0.1\n",
            encoding="utf-8",
        )

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn(
            '.github/actions/synthetic-checkout-test/action.yml (composite, "Check out in composite"): '
            "actions/checkout must set persist-credentials: false",
            result.stderr,
        )

    def test_fails_when_pre_commit_agents_md_or_auto_publish_omits_wear_contract_or_viewer_host_tasks(self) -> None:
        tasks = (
            ":wear-contract:test",
            ":viewer-host:testDebugUnitTest",
            ":viewer-host:lintDebug",
            ":viewer-host:lintRelease",
        )
        for task in tasks:
            cases = (
                (
                    ".githooks/pre-commit",
                    (".githooks",),
                    f'.githooks/pre-commit: missing required CI task "{task}"',
                ),
                (
                    "AGENTS.md",
                    (),
                    f'AGENTS.md: missing required CI task "{task}"',
                ),
                (
                    "docs/AUTO-PUBLISH.md",
                    (),
                    f'docs/AUTO-PUBLISH.md: missing required CI task "{task}"',
                ),
            )
            for rel_path, writable_dirs, expected_error in cases:
                with self.subTest(file=rel_path, task=task):
                    fixture = self._create_repo_fixture(writable_dirs=writable_dirs)
                    target_path = fixture / rel_path
                    content = target_path.read_text(encoding="utf-8")
                    self.assertIn(task, content)
                    target_path.write_text(
                        content.replace(task, "REMOVED_TASK"),
                        encoding="utf-8",
                    )

                    result = self._run_guardrails(fixture)
                    self.assertNotEqual(result.returncode, 0)
                    self.assertIn(expected_error, result.stderr)

    def test_dynamic_ci_task_extraction_fails_when_future_task_missing_from_hooks_and_docs(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=(".github",))
        workflow = fixture / ".github/workflows/reusable-verify.yml"
        original = workflow.read_text(encoding="utf-8")
        needle = "            :viewer-host:lintDebug \\\n"
        future_task = ":future-feature:lintDebug"
        self.assertIn(needle, original)
        workflow.write_text(
            original.replace(needle, needle + f"            {future_task} \\\n", 1),
            encoding="utf-8",
        )

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn(f'.githooks/pre-commit: missing required CI task "{future_task}"', result.stderr)
        self.assertIn(f'AGENTS.md: missing required CI task "{future_task}"', result.stderr)
        self.assertIn(f'docs/AUTO-PUBLISH.md: missing required CI task "{future_task}"', result.stderr)

    def test_dynamic_ci_task_extraction_ignores_dry_run_steps(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=(".github",))
        workflow = fixture / ".github/workflows/reusable-verify.yml"
        original = workflow.read_text(encoding="utf-8")
        needle = "            :app:assembleDebugAndroidTest \\\n"
        self.assertIn(needle, original)
        workflow.write_text(
            original.replace(
                needle,
                "            :app:assembleDebugAndroidTest :dry-run-only:test \\\n",
                1,
            ),
            encoding="utf-8",
        )

        result = self._run_guardrails(fixture)
        self.assertEqual(
            result.returncode,
            0,
            msg=f"Dry-run step task should not trigger parity error.\nstdout:\n{result.stdout}\nstderr:\n{result.stderr}",
        )

    def test_fails_when_pre_commit_roborazzi_gating_drifts_from_detect_ci_changes(self) -> None:
        with self.subTest(case="pre-commit drops --check-precommit-roborazzi"):
            fixture = self._create_repo_fixture(writable_dirs=(".githooks",))
            hook = fixture / ".githooks/pre-commit"
            content = hook.read_text(encoding="utf-8")
            self.assertIn("tools/ci/detect_ci_changes.py --check-precommit-roborazzi", content)
            hook.write_text(
                content.replace("tools/ci/detect_ci_changes.py --check-precommit-roborazzi", "true"),
                encoding="utf-8",
            )
            result = self._run_guardrails(fixture)
            self.assertNotEqual(result.returncode, 0)
            self.assertIn(
                ".githooks/pre-commit: must delegate Roborazzi path triggering to tools/ci/detect_ci_changes.py --check-precommit-roborazzi",
                result.stderr,
            )

        with self.subTest(case="agents md omits viewer-host roborazzi trigger path"):
            fixture = self._create_repo_fixture()
            agents = fixture / "AGENTS.md"
            content = agents.read_text(encoding="utf-8")
            self.assertIn("`viewer-host/`", content)
            agents.write_text(
                content.replace("`viewer-host/`", "`removed-path/`"),
                encoding="utf-8",
            )
            result = self._run_guardrails(fixture)
            self.assertNotEqual(result.returncode, 0)
            self.assertIn(
                'AGENTS.md: must document pre-commit Roborazzi trigger path "viewer-host/"',
                result.stderr,
            )

    def test_physical_pss_and_thermal_baselines_are_validated_unconditionally_and_enforce_strict_ratchets(
        self,
    ) -> None:
        with self.subTest(case="missing physical PSS soak baseline fails"):
            fixture = self._create_repo_fixture(writable_dirs=("tools/ci",))
            (fixture / "tools/ci/pss_soak_baseline_physical.json").unlink()
            result = self._run_guardrails(fixture)
            self.assertNotEqual(result.returncode, 0)
            self.assertIn("pss_soak_baseline_physical.json", result.stderr)

        with self.subTest(case="missing physical thermal stability baseline fails"):
            fixture = self._create_repo_fixture(writable_dirs=("tools/ci",))
            (fixture / "tools/ci/thermal_stability_baseline_physical.json").unlink()
            result = self._run_guardrails(fixture)
            self.assertNotEqual(result.returncode, 0)
            self.assertIn("thermal_stability_baseline_physical.json", result.stderr)

        with self.subTest(case="PHYSICAL_PSS_SOAK_STRICT=1 requires run provenance"):
            fixture = self._create_repo_fixture()
            result = self._run_guardrails(
                fixture,
                env_overrides={"PHYSICAL_PSS_SOAK_STRICT": "1"},
            )
            self.assertNotEqual(result.returncode, 0)
            self.assertIn("workflow", result.stderr)

        with self.subTest(case="PHYSICAL_PSS_SOAK_STRICT=1 rejects duplicate emulator backends"):
            fixture = self._create_repo_fixture(writable_dirs=("tools/ci",))
            phys_pss_path = fixture / "tools/ci/pss_soak_baseline_physical.json"
            phys_pss = json.loads(phys_pss_path.read_text(encoding="utf-8"))
            phys_pss["provenance"]["workflow"] = "Physical Device Lab (Vulkan & OpenGL ES)"
            phys_pss["provenance"]["runId"] = "555123456"
            phys_pss_path.write_text(json.dumps(phys_pss, indent=2) + "\n", encoding="utf-8")
            result = self._run_guardrails(
                fixture,
                env_overrides={"PHYSICAL_PSS_SOAK_STRICT": "1"},
            )
            self.assertNotEqual(result.returncode, 0)
            self.assertIn("duplicates", result.stderr)

        with self.subTest(case="PHYSICAL_PSS_SOAK_STRICT=1 accepts distinct hardware backends"):
            fixture = self._create_repo_fixture(writable_dirs=("tools/ci",))
            phys_pss_path = fixture / "tools/ci/pss_soak_baseline_physical.json"
            phys_pss = json.loads(phys_pss_path.read_text(encoding="utf-8"))
            phys_pss["provenance"]["workflow"] = "Physical Device Lab (Vulkan & OpenGL ES)"
            phys_pss["provenance"]["runId"] = "555123456"
            phys_pss["backends"]["filament"]["peakTotalPssKb"] = 412345.0
            phys_pss_path.write_text(json.dumps(phys_pss, indent=2) + "\n", encoding="utf-8")
            result = self._run_guardrails(
                fixture,
                env_overrides={"PHYSICAL_PSS_SOAK_STRICT": "1"},
            )
            self.assertEqual(result.returncode, 0, result.stderr)

        with self.subTest(case="PHYSICAL_THERMAL_STABILITY_STRICT=1 requires run provenance"):
            fixture = self._create_repo_fixture()
            result = self._run_guardrails(
                fixture,
                env_overrides={"PHYSICAL_THERMAL_STABILITY_STRICT": "1"},
            )
            self.assertNotEqual(result.returncode, 0)
            self.assertIn("workflow", result.stderr)

    def test_physical_device_lab_build_jobs_require_no_config_cache_and_failure_log_upload(
        self,
    ) -> None:
        with self.subTest(case="build-instrumentation-apks drops --no-configuration-cache"):
            fixture = self._create_repo_fixture(writable_dirs=(".github",))
            workflow = fixture / ".github/workflows/physical-device-lab.yml"
            content = workflow.read_text(encoding="utf-8")
            self.assertIn("--no-configuration-cache", content)
            workflow.write_text(
                content.replace("--no-configuration-cache \\\n", "", 1),
                encoding="utf-8",
            )
            result = self._run_guardrails(fixture)
            self.assertNotEqual(result.returncode, 0)
            self.assertIn(
                "physical-device-lab.yml (job build-instrumentation-apks): build job must invoke Gradle with --no-configuration-cache",
                result.stderr,
            )

        with self.subTest(case="build-benchmark-apks drops failure Gradle log upload"):
            fixture = self._create_repo_fixture(writable_dirs=(".github",))
            workflow = fixture / ".github/workflows/physical-device-lab.yml"
            content = workflow.read_text(encoding="utf-8")
            needle = "path: build/reports/physical-lab/benchmark-build-gradle.log"
            self.assertIn(needle, content)
            workflow.write_text(
                content.replace(needle, "path: build/reports/physical-lab/other.txt", 1),
                encoding="utf-8",
            )
            result = self._run_guardrails(fixture)
            self.assertNotEqual(result.returncode, 0)
            self.assertIn(
                "physical-device-lab.yml (job build-benchmark-apks): build job must upload Gradle build logs on failure()",
                result.stderr,
            )

    def test_rejects_expression_interpolation_in_workflow_and_composite_run_blocks(self) -> None:
        with self.subTest(case="workflow run block interpolation fails"):
            fixture = self._create_repo_fixture(writable_dirs=(".github",))
            workflow = fixture / ".github/workflows/pr-audit.yml"
            content = workflow.read_text(encoding="utf-8")
            # Anchor to the "Audit open pull requests" step's run block;
            # earlier steps (e.g. the single-flight guard) also start with
            # "run: |" + "set -euo pipefail".
            target = (
                "        run: |\n          set -euo pipefail\n"
                '          APP_CREDENTIAL_STATUS="${APP_CREDENTIAL_STATUS:-unset}"\n'
            )
            self.assertIn(target, content)
            workflow.write_text(
                content.replace(
                    target,
                    target + '          echo "${{ github.event_name }}"\n',
                    1,
                ),
                encoding="utf-8",
            )
            result = self._run_guardrails(fixture)
            self.assertNotEqual(result.returncode, 0)
            self.assertIn(
                '.github/workflows/pr-audit.yml (job audit-open-prs, "Audit open pull requests"): run: block must not interpolate ${{ ... }} expressions directly',
                result.stderr,
            )

        with self.subTest(case="composite action run block interpolation fails"):
            fixture = self._create_repo_fixture(writable_dirs=(".github",))
            action = fixture / ".github/actions/setup-filament-matc/action.yml"
            content = action.read_text(encoding="utf-8")
            target = 'run: echo "MATC=${MATC_DIR}/filament/bin/matc" >> "$GITHUB_ENV"'
            self.assertIn(target, content)
            action.write_text(
                content.replace(
                    target,
                    'run: echo "MATC=${{ steps.filament-matc.outputs.dir }}/filament/bin/matc" >> "$GITHUB_ENV"',
                    1,
                ),
                encoding="utf-8",
            )
            result = self._run_guardrails(fixture)
            self.assertNotEqual(result.returncode, 0)
            self.assertIn(
                '.github/actions/setup-filament-matc/action.yml (composite, "Export MATC to GITHUB_ENV"): run: block must not interpolate ${{ ... }} expressions directly',
                result.stderr,
            )

        with self.subTest(case="env, if, with, and YAML comments with expressions pass"):
            fixture = self._create_repo_fixture(writable_dirs=(".github",))
            workflow = fixture / ".github/workflows/pr-audit.yml"
            content = workflow.read_text(encoding="utf-8")
            extra_step = (
                "\n      # Comment mentioning ${{ github.event_name }} is ignored by YAML parsing\n"
                "      - name: Safe env expression step\n"
                "        if: ${{ github.event_name != '' }}\n"
                "        env:\n"
                "          SAFE_EVENT: ${{ github.event_name }}\n"
                '        run: echo "event=${SAFE_EVENT}"\n'
            )
            workflow.write_text(content + extra_step, encoding="utf-8")
            result = self._run_guardrails(fixture)
            self.assertEqual(
                result.returncode,
                0,
                msg=f"Safe env/if/comment expressions should pass.\nstdout:\n{result.stdout}\nstderr:\n{result.stderr}",
            )

    def test_fails_when_refresh_steps_or_docs_omit_jvm_compile_test_tasks(self) -> None:
        jvm_tasks = (
            ":wear-contract:compileTestKotlin",
            ":core:compileTestKotlin",
            ":mockgrid:compileTestKotlin",
        )
        for task in jvm_tasks:
            target = f"            {task} \\\n"

            with self.subTest(step="write", task=task):
                fixture = self._create_repo_fixture(writable_dirs=(".github",))
                workflow_path = fixture / ".github/workflows/refresh-verification-metadata.yml"
                content = workflow_path.read_text(encoding="utf-8")
                self.assertEqual(content.count(target), 2)
                workflow_path.write_text(content.replace(target, "", 1), encoding="utf-8")

                result = self._run_guardrails(fixture)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn(
                    f"write-verification-metadata step must include {task}",
                    result.stderr,
                )

            with self.subTest(step="strict", task=task):
                fixture = self._create_repo_fixture(writable_dirs=(".github",))
                workflow_path = fixture / ".github/workflows/refresh-verification-metadata.yml"
                content = workflow_path.read_text(encoding="utf-8")
                self.assertEqual(content.count(target), 2)
                first_idx = content.index(target)
                second_idx = content.index(target, first_idx + len(target))
                updated = content[:second_idx] + content[second_idx + len(target) :]
                workflow_path.write_text(updated, encoding="utf-8")

                result = self._run_guardrails(fixture)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn(
                    f"strict re-verification step must include {task}",
                    result.stderr,
                )

            for rel_path in ("AGENTS.md", "docs/AUTO-PUBLISH.md"):
                with self.subTest(doc=rel_path, missing=task):
                    fixture = self._create_repo_fixture()
                    doc_path = fixture / rel_path
                    content = doc_path.read_text(encoding="utf-8")
                    idx = content.index("--write-verification-metadata")
                    start = content.rfind("`", 0, idx)
                    end = content.find("`", idx)
                    cmd = content[start : end + 1]
                    self.assertIn(f" {task} ", cmd)
                    updated_cmd = cmd.replace(f" {task} ", " ", 1)
                    doc_path.write_text(
                        content[:start] + updated_cmd + content[end + 1 :],
                        encoding="utf-8",
                    )

                    result = self._run_guardrails(fixture)
                    self.assertNotEqual(result.returncode, 0)
                    self.assertIn(
                        f"{rel_path}: local --write-verification-metadata command must include {task}",
                        result.stderr,
                    )

    def test_fails_when_verification_metadata_tasks_drift_between_workflow_and_docs(self) -> None:
        with self.subTest(case="workflow-adds-extra-task-without-updating-docs"):
            fixture = self._create_repo_fixture(writable_dirs=(".github",))
            workflow_path = fixture / ".github/workflows/refresh-verification-metadata.yml"
            content = workflow_path.read_text(encoding="utf-8")
            anchor = "            :mockgrid:compileTestKotlin \\\n"
            extra_line = "            :core:compileExtraVerificationTaskKotlin \\\n"
            self.assertEqual(content.count(anchor), 2)
            workflow_path.write_text(
                content.replace(anchor, anchor + extra_line, 1),
                encoding="utf-8",
            )

            result = self._run_guardrails(fixture)
            self.assertNotEqual(result.returncode, 0)
            for rel_path in ("AGENTS.md", "docs/AUTO-PUBLISH.md"):
                self.assertIn(
                    f"{rel_path}: local --write-verification-metadata command is missing task(s) from refresh-verification-metadata.yml: :core:compileExtraVerificationTaskKotlin",
                    result.stderr,
                )

        for rel_path in ("AGENTS.md", "docs/AUTO-PUBLISH.md"):
            with self.subTest(case="doc-adds-extra-task-not-in-workflow", doc=rel_path):
                fixture = self._create_repo_fixture()
                doc_path = fixture / rel_path
                content = doc_path.read_text(encoding="utf-8")
                idx = content.index("--write-verification-metadata")
                start = content.rfind("`", 0, idx)
                end = content.find("`", idx)
                cmd = content[start : end + 1]
                anchor = " :mockgrid:compileTestKotlin "
                self.assertIn(anchor, cmd)
                updated_cmd = cmd.replace(
                    anchor,
                    " :mockgrid:compileTestKotlin :core:compileExtraDocOnlyTaskKotlin ",
                    1,
                )
                doc_path.write_text(
                    content[:start] + updated_cmd + content[end + 1 :],
                    encoding="utf-8",
                )

                result = self._run_guardrails(fixture)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn(
                    f"{rel_path}: local --write-verification-metadata command has extra task(s) not in refresh-verification-metadata.yml: :core:compileExtraDocOnlyTaskKotlin",
                    result.stderr,
                )

    def test_fails_when_app_compile_debug_omits_extracted_android_library_module(self) -> None:
        for mod in (":viewer-host", ":viewer-theme", ":viewer-ui-state"):
            for task_suffix in ("compileDebugKotlin", "compileDebugUnitTestKotlin"):
                task = f"{mod}:{task_suffix}"
                with self.subTest(module=mod, task=task, case="missing_from_run_step"):
                    fixture = self._create_repo_fixture(writable_dirs=(".github",))
                    workflow = fixture / ".github/workflows/reusable-verify.yml"
                    content = workflow.read_text(encoding="utf-8")
                    target = f"            {task} \\\n"
                    self.assertIn(target, content)
                    workflow.write_text(content.replace(target, "", 1), encoding="utf-8")

                    result = self._run_guardrails(fixture)
                    self.assertNotEqual(result.returncode, 0)
                    self.assertIn(
                        f"reusable-verify.yml (job lib-compile-debug): must run {task}",
                        result.stderr,
                    )

                with self.subTest(module=mod, task=task, case="missing_from_task_signature"):
                    fixture = self._create_repo_fixture(writable_dirs=(".github",))
                    workflow = fixture / ".github/workflows/reusable-verify.yml"
                    content = workflow.read_text(encoding="utf-8")
                    target = f" {task} "
                    self.assertIn(target, content)
                    workflow.write_text(content.replace(target, " ", 1), encoding="utf-8")

                    result = self._run_guardrails(fixture)
                    self.assertNotEqual(result.returncode, 0)
                    self.assertIn(
                        f"reusable-verify.yml (job lib-compile-debug, step restore-config-cache): task-signature must include {task}",
                        result.stderr,
                    )

    def test_dynamic_android_library_discovery_enforces_future_module_and_ignores_pure_jvm_module(
        self,
    ) -> None:
        future_mod = ":viewer-future-panel"
        future_dir = "viewer-future-panel"
        future_task = f"{future_mod}:compileDebugKotlin"
        future_unit_test_task = f"{future_mod}:compileDebugUnitTestKotlin"
        future_heap_prop = "linkpoint.viewerFuturePanelTestMaxHeapSize"
        future_forks_prop = "linkpoint.viewerFuturePanelTestMaxParallelForks"

        with self.subTest(case="future_android_library_omitted_from_app_compile_debug"):
            fixture = self._create_repo_fixture()
            settings = fixture / "settings.gradle.kts"
            settings_content = settings.read_text(encoding="utf-8")
            anchor = '    include(":viewer-ui-state")\n'
            self.assertIn(anchor, settings_content)
            settings.write_text(
                settings_content.replace(anchor, anchor + f'    include("{future_mod}")\n', 1),
                encoding="utf-8",
            )
            future_build = fixture / future_dir / "build.gradle.kts"
            future_build.parent.mkdir(parents=True, exist_ok=True)
            future_build.write_text(
                'plugins {\n    id("linkpoint.android-library")\n    alias(libs.plugins.android.library)\n}\n',
                encoding="utf-8",
            )

            result = self._run_guardrails(fixture)
            self.assertNotEqual(result.returncode, 0)
            self.assertIn(
                f"reusable-verify.yml (job lib-compile-debug): must run {future_task}",
                result.stderr,
            )
            self.assertIn(
                f"reusable-verify.yml (job lib-compile-debug, step restore-config-cache): task-signature must include {future_task}",
                result.stderr,
            )
            self.assertIn(
                f"reusable-verify.yml (job lib-compile-debug): must run {future_unit_test_task}",
                result.stderr,
            )
            self.assertIn(
                f"reusable-verify.yml (job lib-compile-debug, step restore-config-cache): task-signature must include {future_unit_test_task}",
                result.stderr,
            )

        def register_verification_metadata_task(
            fixture: Path,
            module_dir: str,
            task_name: str,
        ) -> None:
            refresh_wf = fixture / ".github/workflows/refresh-verification-metadata.yml"
            refresh_content = refresh_wf.read_text(encoding="utf-8")
            refresh_anchor = "            :mockgrid:compileTestKotlin \\\n"
            self.assertEqual(refresh_content.count(refresh_anchor), 2)
            refresh_wf.write_text(
                refresh_content.replace(
                    refresh_anchor,
                    refresh_anchor + f"            {task_name} \\\n",
                ),
                encoding="utf-8",
            )
            for doc_rel in ("AGENTS.md", "docs/AUTO-PUBLISH.md"):
                doc_path = fixture / doc_rel
                doc_content = doc_path.read_text(encoding="utf-8")
                idx = doc_content.index("--write-verification-metadata")
                start = doc_content.rfind("`", 0, idx)
                end = doc_content.find("`", idx)
                cmd = doc_content[start : end + 1]
                doc_anchor = " :mockgrid:compileTestKotlin "
                self.assertIn(doc_anchor, cmd)
                doc_path.write_text(
                    doc_content[:start]
                    + cmd.replace(doc_anchor, f" :mockgrid:compileTestKotlin {task_name} ", 1)
                    + doc_content[end + 1 :],
                    encoding="utf-8",
                )
            build_rel = f"{module_dir}/build.gradle.kts"
            codeowners_path = fixture / ".github/CODEOWNERS"
            codeowners_content = codeowners_path.read_text(encoding="utf-8")
            co_anchor = "/macrobenchmark/build.gradle.kts @Kaleaon\n"
            self.assertIn(co_anchor, codeowners_content)
            codeowners_path.write_text(
                codeowners_content.replace(
                    co_anchor,
                    co_anchor + f"/{build_rel} @Kaleaon\n",
                    1,
                ),
                encoding="utf-8",
            )

        with self.subTest(case="future_android_library_enforces_unit_test_memory_and_fork_guardrails"):
            for violation_case, extra_gradle, expected_err in (
                (
                    "hardcoded_2g_heap",
                    'plugins {\n    id("linkpoint.android-library")\n}\ntasks.withType<Test>().configureEach { maxHeapSize = "2g" }\n',
                    f'must not hardcode maxHeapSize = "2g"; use {future_heap_prop} with 1536m default.',
                ),
                (
                    "available_processors_outside_do_first",
                    'plugins {\n    id("linkpoint.android-library")\n}\ntasks.withType<Test>().configureEach { maxParallelForks = Runtime.getRuntime().availableProcessors() }\n',
                    "availableProcessors() must be evaluated inside doFirst",
                ),
                (
                    "raw_android_library_without_convention_plugin",
                    "plugins {\n    alias(libs.plugins.android.library)\n}\n",
                    f"-P{future_forks_prop} support",
                ),
            ):
                with self.subTest(violation=violation_case):
                    fixture = self._create_repo_fixture(writable_dirs=(".github",))
                    settings = fixture / "settings.gradle.kts"
                    settings_content = settings.read_text(encoding="utf-8")
                    anchor = '    include(":viewer-ui-state")\n'
                    settings.write_text(
                        settings_content.replace(anchor, anchor + f'    include("{future_mod}")\n', 1),
                        encoding="utf-8",
                    )
                    workflow = fixture / ".github/workflows/reusable-verify.yml"
                    wf_content = workflow.read_text(encoding="utf-8")
                    wf_content = wf_content.replace(
                        " :viewer-ui-state:compileDebugKotlin ",
                        f" :viewer-ui-state:compileDebugKotlin {future_task} ",
                        1,
                    ).replace(
                        "            :viewer-ui-state:compileDebugKotlin \\\n",
                        f"            :viewer-ui-state:compileDebugKotlin \\\n            {future_task} \\\n",
                        1,
                    ).replace(
                        " :viewer-ui-state:compileDebugUnitTestKotlin ",
                        f" :viewer-ui-state:compileDebugUnitTestKotlin {future_unit_test_task} ",
                        1,
                    ).replace(
                        "            :viewer-ui-state:compileDebugUnitTestKotlin \\\n",
                        f"            :viewer-ui-state:compileDebugUnitTestKotlin \\\n            {future_unit_test_task} \\\n",
                        1,
                    )
                    workflow.write_text(wf_content, encoding="utf-8")
                    register_verification_metadata_task(
                        fixture,
                        future_dir,
                        f"{future_mod}:compileDebugUnitTestKotlin",
                    )
                    auto_publish = fixture / "docs/AUTO-PUBLISH.md"
                    ap_content = auto_publish.read_text(encoding="utf-8")
                    auto_publish.write_text(
                        ap_content + f"\n<!-- {future_mod} -->\n`{future_mod}`\n",
                        encoding="utf-8",
                    )
                    future_build = fixture / future_dir / "build.gradle.kts"
                    future_build.parent.mkdir(parents=True, exist_ok=True)
                    future_build.write_text(extra_gradle, encoding="utf-8")

                    result = self._run_guardrails(fixture)
                    self.assertNotEqual(result.returncode, 0)
                    self.assertIn(f"{future_dir}/build.gradle.kts:", result.stderr)
                    self.assertIn(expected_err, result.stderr)

        with self.subTest(case="pure_jvm_module_does_not_trigger_false_positives"):
            fixture = self._create_repo_fixture(writable_dirs=(".github",))
            settings = fixture / "settings.gradle.kts"
            settings_content = settings.read_text(encoding="utf-8")
            anchor = 'include(":core")\n'
            self.assertIn(anchor, settings_content)
            settings.write_text(
                settings_content.replace(anchor, anchor + 'include(":future-jvm-tool")\n', 1),
                encoding="utf-8",
            )
            register_verification_metadata_task(
                fixture,
                "future-jvm-tool",
                ":future-jvm-tool:compileTestKotlin",
            )
            jvm_build = fixture / "future-jvm-tool" / "build.gradle.kts"
            jvm_build.parent.mkdir(parents=True, exist_ok=True)
            jvm_build.write_text(
                'plugins {\n    kotlin("jvm")\n}\n',
                encoding="utf-8",
            )

            result = self._run_guardrails(fixture)
            self.assertEqual(
                result.returncode,
                0,
                msg=f"Pure-JVM module should not trigger Android library guardrails.\nstdout:\n{result.stdout}\nstderr:\n{result.stderr}",
            )

    def test_no_configuration_cache_requires_isolated_projects_false_override(self) -> None:
        negative_cases = (
            (
                "refresh-verification-metadata.yml",
                "            -Dorg.gradle.unsafe.isolated-projects=false \\\n",
                "every --write-verification-metadata command must pass -Dorg.gradle.unsafe.isolated-projects=false alongside --no-configuration-cache",
            ),
            (
                "pss-soak-baseline-refresh.yml",
                "            -Dorg.gradle.unsafe.isolated-projects=false \\\n",
                "Gradle Managed Device invocation must pass -Dorg.gradle.unsafe.isolated-projects=false alongside --no-configuration-cache",
            ),
            (
                "physical-device-lab.yml",
                "            -Dorg.gradle.unsafe.isolated-projects=false \\\n",
                "physical-device-lab.yml (job build-instrumentation-apks): build job must invoke Gradle with -Dorg.gradle.unsafe.isolated-projects=false alongside --no-configuration-cache",
            ),
            (
                "spotless-apply.yml",
                "            -Dorg.gradle.unsafe.isolated-projects=false \\\n",
                "passes --no-configuration-cache without -Dorg.gradle.unsafe.isolated-projects=false while gradle.properties enables org.gradle.unsafe.isolated-projects=true",
            ),
            (
                "reusable-verify.yml",
                "            -Dorg.gradle.unsafe.isolated-projects=false \\\n",
                "passes --no-configuration-cache without -Dorg.gradle.unsafe.isolated-projects=false while gradle.properties enables org.gradle.unsafe.isolated-projects=true",
            ),
            (
                "dependency-submission.yml",
                "-Dorg.gradle.unsafe.isolated-projects=false ",
                "Gradle action gradle/actions/dependency-submission",
            ),
        )
        for wf_name, needle, expected_err in negative_cases:
            with self.subTest(case="missing-override", workflow=wf_name):
                fixture = self._create_repo_fixture(writable_dirs=(".github",))
                wf_path = fixture / ".github/workflows" / wf_name
                content = wf_path.read_text(encoding="utf-8")
                self.assertIn(needle, content)
                wf_path.write_text(content.replace(needle, "", 1), encoding="utf-8")

                result = self._run_guardrails(fixture)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn(expected_err, result.stderr)

        with self.subTest(case="isolated-projects-disabled-in-gradle-properties"):
            fixture = self._create_repo_fixture(writable_dirs=(".github",))
            props_path = fixture / "gradle.properties"
            props_content = props_path.read_text(encoding="utf-8")
            self.assertIn("org.gradle.unsafe.isolated-projects=true", props_content)
            props_path.write_text(
                props_content.replace(
                    "org.gradle.unsafe.isolated-projects=true",
                    "org.gradle.unsafe.isolated-projects=false",
                    1,
                ),
                encoding="utf-8",
            )
            wf_path = fixture / ".github/workflows/spotless-apply.yml"
            wf_content = wf_path.read_text(encoding="utf-8")
            wf_path.write_text(
                wf_content.replace(
                    "            -Dorg.gradle.unsafe.isolated-projects=false \\\n",
                    "",
                    1,
                ),
                encoding="utf-8",
            )

            result = self._run_guardrails(fixture)
            self.assertEqual(
                result.returncode,
                0,
                msg=f"Expected guardrails to pass when isolated-projects=false.\nstderr:\n{result.stderr}",
            )

    def test_manual_write_workflows_require_main_ref_guard_and_pinned_summarizer_checkout(self) -> None:
        unguarded_cases = (
            (
                "pr-branch-cleanup.yml",
                "post-merge-push-guard",
                "    if: github.event_name == 'workflow_dispatch' && github.ref == 'refs/heads/main'\n"
                "    environment: pr-automation\n",
                "    if: github.event_name == 'workflow_dispatch'\n",
            ),
            (
                "refresh-verification-metadata.yml",
                "commit-and-comment",
                "    if: github.event_name == 'workflow_dispatch' && github.ref == 'refs/heads/main'\n",
                "    if: github.event_name == 'workflow_dispatch'\n",
            ),
            (
                "drain-dynamic-runs.yml",
                "drain-dynamic-runs",
                "    if: >-\n"
                "      github.ref == 'refs/heads/main' &&\n"
                "      (github.event_name == 'workflow_dispatch' || vars.AUTO_DRAIN_DYNAMIC_RUNS != 'false')\n",
                "",
            ),
            (
                "prune-actions-caches.yml",
                "prune-superseded-caches",
                "    if: github.ref == 'refs/heads/main' && (github.event_name != 'workflow_run' || github.event.workflow_run.conclusion != 'cancelled')\n",
                "",
            ),
            (
                "dependency-submission.yml",
                "submit-gradle-dependencies",
                "    if: github.ref == 'refs/heads/main'\n",
                "",
            ),
            (
                "sync-branches.yml",
                "sync-branches",
                "    if: github.ref == 'refs/heads/main'\n",
                "",
            ),
        )
        for wf_name, job_id, target, replacement in unguarded_cases:
            with self.subTest(case="unguarded-write-job", workflow=wf_name, job=job_id):
                fixture = self._create_repo_fixture(writable_dirs=(".github",))
                wf_path = fixture / ".github/workflows" / wf_name
                content = wf_path.read_text(encoding="utf-8")
                self.assertIn(target, content)
                wf_path.write_text(content.replace(target, replacement, 1), encoding="utf-8")

                result = self._run_guardrails(fixture)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn(
                    f"{wf_name} (job {job_id}): workflow_dispatch job with write permissions",
                    result.stderr,
                )
                self.assertIn("must guard execution to refs/heads/main", result.stderr)

        with self.subTest(case="synthetic-write-all-rejected-and-environment-accepted"):
            fixture = self._create_repo_fixture(writable_dirs=(".github",))
            synthetic_wf = fixture / ".github/workflows/synthetic-manual-write.yml"
            synthetic_wf.write_text(
                "name: Synthetic Manual Write\n"
                "on:\n"
                "  workflow_dispatch:\n"
                "permissions: write-all\n"
                "jobs:\n"
                "  write-job:\n"
                "    runs-on: ubuntu-latest\n"
                "    steps:\n"
                "      - run: echo ok\n",
                encoding="utf-8",
            )
            result_rejected = self._run_guardrails(fixture)
            self.assertNotEqual(result_rejected.returncode, 0)
            self.assertIn(
                "synthetic-manual-write.yml (job write-job): workflow_dispatch job with write permissions (write-all)",
                result_rejected.stderr,
            )

            synthetic_wf.write_text(
                "name: Synthetic Manual Write\n"
                "on:\n"
                "  workflow_dispatch:\n"
                "permissions: write-all\n"
                "jobs:\n"
                "  write-job:\n"
                "    environment: production-release\n"
                "    runs-on: ubuntu-latest\n"
                "    steps:\n"
                "      - run: echo ok\n",
                encoding="utf-8",
            )
            result_accepted = self._run_guardrails(fixture)
            self.assertEqual(
                result_accepted.returncode,
                0,
                msg=f"Expected protected environment to satisfy manual write guard.\nstderr:\n{result_accepted.stderr}",
            )

        for case_name, replacement in (
            ("omitted-ref", ""),
            ("non-main-ref", "          ref: ${{ github.ref_name }}\n"),
        ):
            with self.subTest(case=f"summarizer-checkout-{case_name}"):
                fixture = self._create_repo_fixture(writable_dirs=(".github",))
                wf_path = fixture / ".github/workflows/refresh-verification-metadata.yml"
                content = wf_path.read_text(encoding="utf-8")
                target = (
                    "      - name: Check out trusted default branch to stage diff summarizer\n"
                    "        if: steps.validate.outputs.should_run == 'true'\n"
                    "        uses: actions/checkout@3d3c42e5aac5ba805825da76410c181273ba90b1 # v7.0.1\n"
                    "        with:\n"
                    "          ref: main\n"
                    "          path: trusted-base\n"
                )
                updated = (
                    "      - name: Check out trusted default branch to stage diff summarizer\n"
                    "        if: steps.validate.outputs.should_run == 'true'\n"
                    "        uses: actions/checkout@3d3c42e5aac5ba805825da76410c181273ba90b1 # v7.0.1\n"
                    "        with:\n"
                    f"{replacement}"
                    "          path: trusted-base\n"
                )
                self.assertIn(target, content)
                wf_path.write_text(content.replace(target, updated, 1), encoding="utf-8")

                result = self._run_guardrails(fixture)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn("diff summarizer checkout must pin ref: main", result.stderr)

    def test_aggregates_multiple_python_guardrail_failures_before_exiting(self) -> None:
        with self.subTest(case="two-guardrail-scripts-fail"):
            fixture = self._create_repo_fixture(
                writable_dirs=("app/src/main/kotlin",),
            )
            stub_rel = "app/src/main/kotlin/app/linkpoint/viewer/ui/AggregationStub.kt"
            stub_path = fixture / stub_rel
            stub_path.parent.mkdir(parents=True, exist_ok=True)
            padding_lines = "\n".join(f"// padding {i}" for i in range(1, 2006))
            stub_path.write_text(
                "package app.linkpoint.viewer.ui\n"
                "\n"
                "import java.util.UUID\n"
                "\n"
                "internal fun aggregationStub(): Int = 1\n"
                f"{padding_lines}\n",
                encoding="utf-8",
            )

            result = self._run_guardrails(fixture)
            self.assertNotEqual(result.returncode, 0)
            self.assertIn("check_kotlin_file_size", result.stderr)
            self.assertIn("check_unused_kotlin_imports error:", result.stderr)
            self.assertIn(
                "check_repo_guardrails error: 2 Python guardrail check(s) failed: "
                "check_kotlin_file_size.py (exit 1), check_unused_kotlin_imports.py (exit 1)",
                result.stderr,
            )

        with self.subTest(case="guardrail-and-baseline-workflow-both-reported"):
            fixture = self._create_repo_fixture(
                writable_dirs=("app/src/main/kotlin", ".github"),
            )
            stub_rel = "app/src/main/kotlin/app/linkpoint/viewer/ui/AggregationBaselineStub.kt"
            stub_path = fixture / stub_rel
            stub_path.parent.mkdir(parents=True, exist_ok=True)
            stub_path.write_text(
                "package app.linkpoint.viewer.ui\n"
                "\n"
                "import java.util.UUID\n"
                "\n"
                "internal fun aggregationBaselineStub(): Int = 2\n",
                encoding="utf-8",
            )
            wf_path = fixture / ".github/workflows/benchmark-record.yml"
            wf_text = wf_path.read_text(encoding="utf-8")
            self.assertIn("contents: read", wf_text)
            wf_path.write_text(
                wf_text.replace("contents: read", "contents: write", 1),
                encoding="utf-8",
            )

            result = self._run_guardrails(fixture)
            self.assertNotEqual(result.returncode, 0)
            self.assertIn("check_unused_kotlin_imports error:", result.stderr)
            self.assertIn(
                "diagnostic benchmark-record workflow must not request contents: write",
                result.stderr,
            )
            self.assertIn(
                "check_repo_guardrails error: 2 Python guardrail check(s) failed: "
                "check_unused_kotlin_imports.py (exit 1), benchmark-record.yml (exit 1)",
                result.stderr,
            )

    def test_docs_only_mode_skips_source_scanners_and_keeps_exec_workflow_and_docs_checks(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=("app/src/main/res", "tools/ci"))
        # Break XML sorting and a Kotlin source scanner to prove --docs-only skips them.
        strings_xml = fixture / "app/src/main/res/values/strings.xml"
        strings_xml.write_text(
            '<?xml version="1.0" encoding="utf-8"?>\n'
            "<resources>\n"
            '    <string name="z_key">Z</string>\n'
            '    <string name="a_key">A</string>\n'
            "</resources>\n",
            encoding="utf-8",
        )
        kotlin_scanner = fixture / "tools/ci/check_kotlin_source_invariants.py"
        kotlin_scanner.write_text(
            "#!/usr/bin/env python3\nimport sys\nprint('SHOULD_NOT_RUN', file=sys.stderr)\nsys.exit(1)\n",
            encoding="utf-8",
        )
        kotlin_scanner.chmod(kotlin_scanner.stat().st_mode | stat.S_IXUSR | stat.S_IXGRP | stat.S_IXOTH)

        docs_result = self._run_guardrails(fixture, "--docs-only")
        self.assertEqual(
            docs_result.returncode,
            0,
            msg=f"Expected --docs-only to pass.\nstdout:\n{docs_result.stdout}\nstderr:\n{docs_result.stderr}",
        )
        self.assertIn("--docs-only guardrails verified", docs_result.stdout)
        self.assertNotIn("SHOULD_NOT_RUN", docs_result.stderr)

        # Executable-bit violations must still fail in --docs-only mode.
        gradlew = fixture / "gradlew"
        gradlew.chmod(gradlew.stat().st_mode & ~0o111)
        exec_fail = self._run_guardrails(fixture, "--docs-only")
        self.assertNotEqual(exec_fail.returncode, 0)
        self.assertIn("gradlew", exec_fail.stderr)
        gradlew.chmod(gradlew.stat().st_mode | stat.S_IXUSR | stat.S_IXGRP | stat.S_IXOTH)

        # Docs parity violations must still fail in --docs-only mode.
        agents_md = fixture / "AGENTS.md"
        agents_md.write_text("# Broken AGENTS.md\n", encoding="utf-8")
        docs_fail = self._run_guardrails(fixture, "--docs-only")
        self.assertNotEqual(docs_fail.returncode, 0)
        self.assertIn("AGENTS.md", docs_fail.stderr)

    def test_parallel_scanners_emit_deterministic_order_and_propagate_failures(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=("tools/ci",))
        first_scanner = fixture / "tools/ci/check_android_string_escaping.py"
        second_scanner = fixture / "tools/ci/check_revyl_config.py"
        first_scanner.write_text(
            "#!/usr/bin/env python3\n"
            "import time\n"
            "time.sleep(0.15)\n"
            "print('MARKER_FIRST_SCANNER')\n",
            encoding="utf-8",
        )
        first_scanner.chmod(first_scanner.stat().st_mode | stat.S_IXUSR | stat.S_IXGRP | stat.S_IXOTH)
        second_scanner.write_text(
            "#!/usr/bin/env python3\n"
            "import sys\n"
            "print('MARKER_SECOND_SCANNER')\n"
            "print('MARKER_SECOND_ERR', file=sys.stderr)\n"
            "sys.exit(1)\n",
            encoding="utf-8",
        )
        second_scanner.chmod(second_scanner.stat().st_mode | stat.S_IXUSR | stat.S_IXGRP | stat.S_IXOTH)

        result = self._run_guardrails(fixture, env_overrides={"GUARDRAIL_SCANNER_WORKERS": "4"})
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("MARKER_FIRST_SCANNER", result.stdout)
        self.assertIn("MARKER_SECOND_SCANNER", result.stdout)
        self.assertLess(
            result.stdout.index("MARKER_FIRST_SCANNER"),
            result.stdout.index("MARKER_SECOND_SCANNER"),
            "Scanner stdout must be emitted in deterministic scanner order even when an earlier scanner finishes later",
        )
        self.assertIn("MARKER_SECOND_ERR", result.stderr)

        invalid_workers = self._run_guardrails(fixture, env_overrides={"GUARDRAIL_SCANNER_WORKERS": "0"})
        self.assertEqual(invalid_workers.returncode, 2)
        self.assertIn("GUARDRAIL_SCANNER_WORKERS", invalid_workers.stderr)

    def test_fails_when_polling_guardrail_coverage_is_missing(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=("app/src/test/kotlin",))
        guardrail_test = (
            fixture / "app/src/test/kotlin/app/linkpoint/viewer/NoWallClockPollingGuardrailTest.kt"
        )
        self.assertTrue(guardrail_test.is_file())
        guardrail_test.unlink()

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("check_polling_guardrail_coverage error", result.stderr)
        self.assertIn(
            "Module 'app' (app/src/test/kotlin) is missing "
            "WallClockPollingScanner.verifyNoWallClockPolling coverage.",
            result.stderr,
        )
        self.assertIn(
            "Module 'app' (app/src/test/kotlin) is missing "
            "WallClockPollingScanner.verifyRealDispatcherBaseline coverage.",
            result.stderr,
        )

    def test_fails_when_reusable_verify_caller_omits_debug_keystore_secrets(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=(".github",))
        publish_yml = fixture / ".github/workflows/publish.yml"
        original = publish_yml.read_text(encoding="utf-8")
        mutated = original.replace(
            "      DEBUG_KEY_PASSWORD: ${{ secrets.DEBUG_KEY_PASSWORD }}\n",
            "",
            1,
        )
        self.assertNotEqual(mutated, original)
        publish_yml.write_text(mutated, encoding="utf-8")

        result = self._run_guardrails(fixture, "--docs-only")
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("publish.yml (job verify-full)", result.stderr)
        self.assertIn("DEBUG_KEY_PASSWORD", result.stderr)

    def test_fails_when_debug_or_benchmark_apk_job_omits_setup_debug_keystore(self) -> None:
        for workflow_name, job_id in (
            ("pss-soak-baseline-refresh.yml", "refresh-pss-soak-baseline"),
            ("macrobenchmark-baseline-refresh.yml", "refresh-macrobenchmark-baseline"),
        ):
            with self.subTest(workflow=workflow_name):
                fixture = self._create_repo_fixture(writable_dirs=(".github",))
                wf_path = fixture / ".github/workflows" / workflow_name
                original = wf_path.read_text(encoding="utf-8")
                target_block = (
                    "      - name: Set up external debug signing keystore (optional)\n"
                    "        uses: ./.github/actions/setup-debug-keystore\n"
                    "        with:\n"
                    "          keystore_base64: ${{ secrets.DEBUG_KEYSTORE_BASE64 }}\n"
                    "          store_password: ${{ secrets.DEBUG_KEYSTORE_PASSWORD }}\n"
                    "          key_alias: ${{ secrets.DEBUG_KEY_ALIAS }}\n"
                    "          key_password: ${{ secrets.DEBUG_KEY_PASSWORD }}\n\n"
                )
                self.assertIn(target_block, original)
                wf_path.write_text(original.replace(target_block, "", 1), encoding="utf-8")

                result = self._run_guardrails(fixture, "--docs-only")
                self.assertNotEqual(result.returncode, 0)
                self.assertIn(f"{workflow_name} (job {job_id})", result.stderr)
                self.assertIn("./.github/actions/setup-debug-keystore", result.stderr)

    def test_debug_keystore_guardrail_exempts_dry_run_and_enforces_non_dry_run(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=(".github",))
        # Baseline repo (including reusable-verify.yml:app-build --dry-run) must pass.
        baseline_result = self._run_guardrails(fixture, "--docs-only")
        self.assertEqual(
            baseline_result.returncode,
            0,
            msg=f"Expected baseline --docs-only to pass.\nstdout:\n{baseline_result.stdout}\nstderr:\n{baseline_result.stderr}",
        )

        # Removing --dry-run from reusable-verify.yml:app-build must fail the guardrail.
        reusable_yml = fixture / ".github/workflows/reusable-verify.yml"
        original = reusable_yml.read_text(encoding="utf-8")
        mutated = original.replace("            --dry-run\n", "            --stacktrace\n", 1)
        self.assertNotEqual(mutated, original)
        reusable_yml.write_text(mutated, encoding="utf-8")

        result = self._run_guardrails(fixture, "--docs-only")
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("reusable-verify.yml (job app-build)", result.stderr)
        self.assertIn("./.github/actions/setup-debug-keystore", result.stderr)

    def test_fails_when_publish_release_jobs_reference_debug_signing(self) -> None:
        for job_id, needle, replacement in (
            (
                "build",
                "      - name: Check out verified commit\n",
                "      - name: Leaked debug keystore secret\n"
                "        env:\n"
                "          LEAKED: ${{ secrets.DEBUG_KEYSTORE_BASE64 }}\n"
                "        run: echo leaked\n\n"
                "      - name: Check out verified commit\n",
            ),
            (
                "build-wear",
                "      - name: Set up JDK 21\n",
                "      - name: Leaked setup-debug-keystore\n"
                "        uses: ./.github/actions/setup-debug-keystore\n\n"
                "      - name: Set up JDK 21\n",
            ),
        ):
            with self.subTest(job=job_id):
                fixture = self._create_repo_fixture(writable_dirs=(".github",))
                publish_yml = fixture / ".github/workflows/publish.yml"
                original = publish_yml.read_text(encoding="utf-8")
                # Locate the target job section so we mutate only the intended release job.
                job_header = f"  {job_id}:\n"
                job_pos = original.index(job_header)
                needle_pos = original.index(needle, job_pos)
                mutated = original[:needle_pos] + replacement + original[needle_pos + len(needle):]
                publish_yml.write_text(mutated, encoding="utf-8")

                result = self._run_guardrails(fixture, "--docs-only")
                self.assertNotEqual(result.returncode, 0)
                self.assertIn(f"publish.yml (job {job_id})", result.stderr)
                self.assertIn("must not reference DEBUG_KEYSTORE_* secrets or invoke setup-debug-keystore", result.stderr)

    def test_rejects_piped_tee_subshell_exit_code_leak_in_workflows_and_actions(self) -> None:
        with self.subTest(case="workflow PR #6761 subshell pattern fails"):
            fixture = self._create_repo_fixture(writable_dirs=(".github",))
            workflow = fixture / ".github/workflows/pss-soak-baseline-refresh.yml"
            content = workflow.read_text(encoding="utf-8")
            marker = "      - name: Print ccache statistics\n"
            self.assertIn(marker, content)
            bad_step = (
                "      - name: Bad piped subshell step\n"
                "        run: |\n"
                "          set -euo pipefail\n"
                "          OVERALL_RC=0\n"
                "          {\n"
                "            false || OVERALL_RC=$?\n"
                "          } 2>&1 | tee build/reports/pss-soak-gradle.log\n"
                '          exit "$OVERALL_RC"\n\n'
            )
            workflow.write_text(content.replace(marker, bad_step + marker, 1), encoding="utf-8")

            result = self._run_guardrails(fixture, "--docs-only")
            self.assertNotEqual(result.returncode, 0)
            self.assertIn(
                '.github/workflows/pss-soak-baseline-refresh.yml (job refresh-pss-soak-baseline, "Bad piped subshell step"): `{ ... } | tee` piped subshell assigns OVERALL_RC inside the subshell and references it in the parent shell after the pipe',
                result.stderr,
            )

        with self.subTest(case="composite action piped subshell variable leak fails"):
            fixture = self._create_repo_fixture(writable_dirs=(".github",))
            action = fixture / ".github/actions/setup-filament-matc/action.yml"
            content = action.read_text(encoding="utf-8")
            bad_step = (
                "\n    - name: Bad piped subshell step\n"
                "      shell: bash\n"
                "      run: |\n"
                "        set -euo pipefail\n"
                "        STEP_RC=0\n"
                "        {\n"
                "          false || STEP_RC=$?\n"
                "        } 2>&1 | tee /tmp/step.log\n"
                '        if [ "$STEP_RC" -ne 0 ]; then\n'
                '          exit "$STEP_RC"\n'
                "        fi\n"
            )
            action.write_text(content + bad_step, encoding="utf-8")

            result = self._run_guardrails(fixture, "--docs-only")
            self.assertNotEqual(result.returncode, 0)
            self.assertIn(
                '.github/actions/setup-filament-matc/action.yml (composite, "Bad piped subshell step"): `{ ... } | tee` piped subshell assigns STEP_RC inside the subshell and references it in the parent shell after the pipe',
                result.stderr,
            )

        with self.subTest(case="exit inside piped subshell and parent reassignment pass"):
            fixture = self._create_repo_fixture(writable_dirs=(".github",))
            workflow = fixture / ".github/workflows/pr-audit.yml"
            content = workflow.read_text(encoding="utf-8")
            good_step = (
                "\n      - name: Safe piped subshell step\n"
                "        run: |\n"
                "          set -euo pipefail\n"
                "          {\n"
                "            SLICE_RC=0\n"
                "            true || SLICE_RC=$?\n"
                '            exit "$SLICE_RC"\n'
                "          } 2>&1 | tee /tmp/safe.log\n"
                "          # Comment mentioning $SLICE_RC is ignored\n"
                "          SLICE_RC=0\n"
                '          echo "$SLICE_RC"\n'
            )
            workflow.write_text(content + good_step, encoding="utf-8")

            result = self._run_guardrails(fixture, "--docs-only")
            self.assertEqual(
                result.returncode,
                0,
                msg=f"Expected exit code 0 for safe piped subshell.\nstdout:\n{result.stdout}\nstderr:\n{result.stderr}",
            )

    def test_split_privilege_baseline_refresh_workflow_guardrails_reject_regressions(self) -> None:
        with self.subTest(case="stage1-write-permission-rejected"):
            fixture = self._create_repo_fixture(writable_dirs=(".github",))
            wf_path = fixture / ".github/workflows/pss-soak-baseline-refresh.yml"
            content = wf_path.read_text(encoding="utf-8")
            target = (
                "  refresh-pss-soak-baseline:\n"
                "    name: Generate Candidate PSS Soak Baseline\n"
                "    runs-on: ubuntu-latest\n"
                "    timeout-minutes: 110\n"
                "    permissions:\n"
                "      contents: read\n"
            )
            replacement = (
                "  refresh-pss-soak-baseline:\n"
                "    name: Generate Candidate PSS Soak Baseline\n"
                "    runs-on: ubuntu-latest\n"
                "    timeout-minutes: 110\n"
                "    permissions:\n"
                "      contents: write\n"
            )
            self.assertIn(target, content)
            wf_path.write_text(content.replace(target, replacement, 1), encoding="utf-8")
            res = self._run_guardrails(fixture, "--docs-only")
            self.assertNotEqual(res.returncode, 0)
            self.assertIn(
                "pss-soak-baseline-refresh.yml (job refresh-pss-soak-baseline): Stage 1 permissions must be strictly {contents: read}",
                res.stderr,
            )

        with self.subTest(case="stage2-gradlew-invocation-rejected"):
            fixture = self._create_repo_fixture(writable_dirs=(".github",))
            wf_path = fixture / ".github/workflows/macrobenchmark-baseline-refresh.yml"
            content = wf_path.read_text(encoding="utf-8")
            target = "          python3 tools/ci/promote_device_baselines.py \\"
            replacement = "          ./gradlew help\n          python3 tools/ci/promote_device_baselines.py \\"
            self.assertIn(target, content)
            wf_path.write_text(content.replace(target, replacement, 1), encoding="utf-8")
            res = self._run_guardrails(fixture, "--docs-only")
            self.assertNotEqual(res.returncode, 0)
            self.assertIn(
                "macrobenchmark-baseline-refresh.yml (job promote-macrobenchmark-baseline",
                res.stderr,
            )
            self.assertIn("must not invoke ./gradlew", res.stderr)

        with self.subTest(case="stage2-missing-provenance-revalidation-rejected"):
            fixture = self._create_repo_fixture(writable_dirs=(".github",))
            wf_path = fixture / ".github/workflows/thermal-stability-baseline-refresh.yml"
            content = wf_path.read_text(encoding="utf-8")
            marker = "  promote-thermal-stability-baseline:"
            head, tail = content.split(marker, 1)
            self.assertIn("--require-run-provenance", tail)
            wf_path.write_text(
                head + marker + tail.replace("--require-run-provenance", "--no-provenance"),
                encoding="utf-8",
            )
            res = self._run_guardrails(fixture, "--docs-only")
            self.assertNotEqual(res.returncode, 0)
            self.assertIn(
                "thermal-stability-baseline-refresh.yml (job promote-thermal-stability-baseline): must re-validate downloaded candidate artifact with --require-run-provenance",
                res.stderr,
            )

        with self.subTest(case="stage2-missing-wildcard-revalidation-rejected"):
            fixture = self._create_repo_fixture(writable_dirs=(".github",))
            wf_path = fixture / ".github/workflows/baseline-profile-refresh.yml"
            content = wf_path.read_text(encoding="utf-8")
            marker = "  promote-baseline-profile:"
            head, tail = content.split(marker, 1)
            self.assertIn("->**(**)**", tail)
            wf_path.write_text(
                head + marker + tail.replace("->**(**)**", "WILDCARD_DISABLED"),
                encoding="utf-8",
            )
            res = self._run_guardrails(fixture, "--docs-only")
            self.assertNotEqual(res.returncode, 0)
            self.assertIn(
                "baseline-profile-refresh.yml (job promote-baseline-profile): must re-validate downloaded candidate artifact with ->**(**)**",
                res.stderr,
            )

        with self.subTest(case="stage2-auto-merge-rejected"):
            fixture = self._create_repo_fixture(writable_dirs=(".github",))
            wf_path = fixture / ".github/workflows/pss-soak-baseline-refresh.yml"
            content = wf_path.read_text(encoding="utf-8")
            target = '            echo "Opened promotion PR: ${PR_URL}" >> "${GITHUB_STEP_SUMMARY}"'
            replacement = (
                '            echo "Opened promotion PR: ${PR_URL}" >> "${GITHUB_STEP_SUMMARY}"\n'
                '            gh pr merge --auto "${PR_URL}"'
            )
            self.assertIn(target, content)
            wf_path.write_text(content.replace(target, replacement, 1), encoding="utf-8")
            res = self._run_guardrails(fixture, "--docs-only")
            self.assertNotEqual(res.returncode, 0)
            self.assertIn("must never auto-merge pull requests", res.stderr)

    def test_baseline_freshness_guardrail_warns_and_enforces_strict_window(self) -> None:
        fixture = self._create_repo_fixture()
        summary_file = fixture / "freshness_summary.md"
        summary_file.write_text("", encoding="utf-8")

        # 1) Fresh baselines within window pass cleanly.
        fresh_res = self._run_guardrails(
            fixture,
            env_overrides={
                "BASELINE_FRESHNESS_NOW_UTC": "2026-12-30T12:00:00Z",
                "BASELINE_FRESHNESS_MAX_AGE_DAYS": "30",
                "BASELINE_FRESHNESS_STRICT": "1",
            },
        )
        self.assertEqual(
            fresh_res.returncode,
            0,
            msg=f"Expected fresh baselines to pass.\nstdout:\n{fresh_res.stdout}\nstderr:\n{fresh_res.stderr}",
        )
        self.assertIn("[check_repo_guardrails] OK: baseline freshness verified", fresh_res.stdout)

        # 2) Stale baselines emit non-blocking warnings with exact refresh workflow names by default.
        warn_res = self._run_guardrails(
            fixture,
            env_overrides={
                "BASELINE_FRESHNESS_NOW_UTC": "2027-03-01T00:00:00Z",
                "BASELINE_FRESHNESS_MAX_AGE_DAYS": "30",
                "BASELINE_FRESHNESS_STRICT": "0",
                "GITHUB_STEP_SUMMARY": str(summary_file),
            },
        )
        self.assertEqual(
            warn_res.returncode,
            0,
            msg=f"Expected non-strict freshness check to warn and exit 0.\nstdout:\n{warn_res.stdout}\nstderr:\n{warn_res.stderr}",
        )
        self.assertIn("::warning title=Baseline freshness (pss_soak_baseline.json)::", warn_res.stdout)
        self.assertIn(".github/workflows/pss-soak-baseline-refresh.yml", warn_res.stdout)
        self.assertIn(".github/workflows/thermal-stability-baseline-refresh.yml", warn_res.stdout)
        self.assertIn(".github/workflows/macrobenchmark-baseline-refresh.yml", warn_res.stdout)
        summary_text = summary_file.read_text(encoding="utf-8")
        self.assertIn("### Baseline Freshness (30-day window)", summary_text)

        # 3) Stale baselines fail hard when BASELINE_FRESHNESS_STRICT=1.
        strict_res = self._run_guardrails(
            fixture,
            env_overrides={
                "BASELINE_FRESHNESS_NOW_UTC": "2027-03-01T00:00:00Z",
                "BASELINE_FRESHNESS_MAX_AGE_DAYS": "30",
                "BASELINE_FRESHNESS_STRICT": "1",
            },
        )
        self.assertNotEqual(strict_res.returncode, 0)
        self.assertIn("check_repo_guardrails error: stale baseline 'tools/ci/pss_soak_baseline.json'", strict_res.stderr)
        self.assertIn(".github/workflows/pss-soak-baseline-refresh.yml", strict_res.stderr)

    def test_workflow_yaml_duplicate_mapping_key_guardrail(self) -> None:
        with self.subTest(case="valid workflow with yaml-like shell lines inside run block passes"):
            fixture = self._create_repo_fixture(writable_dirs=(".github",))
            workflow = fixture / ".github/workflows/pr-audit.yml"
            content = workflow.read_text(encoding="utf-8")
            valid_step = (
                "\n      - name: Emit YAML-like output inside shell block\n"
                "        run: |\n"
                "          cat <<'EOF'\n"
                "          task-signature: first\n"
                "          task-signature: second\n"
                "          EOF\n"
            )
            workflow.write_text(content + valid_step, encoding="utf-8")

            result = self._run_guardrails(fixture, "--docs-only")
            self.assertEqual(
                result.returncode,
                0,
                msg=(
                    "Expected valid workflow with YAML-like lines inside run: | to pass.\n"
                    f"stdout:\n{result.stdout}\nstderr:\n{result.stderr}"
                ),
            )

        with self.subTest(case="duplicate key inside workflow with block fails with file and line numbers"):
            fixture = self._create_repo_fixture(writable_dirs=(".github",))
            workflow = fixture / ".github/workflows/reusable-verify.yml"
            lines = workflow.read_text(encoding="utf-8").splitlines(keepends=True)
            target_prefix = '          task-signature: ":app:testNativeTexcomp '
            match_idx = next(
                (idx for idx, line in enumerate(lines) if line.startswith(target_prefix)),
                None,
            )
            self.assertIsNotNone(match_idx, "Expected app-checks task-signature line in reusable-verify.yml")
            assert match_idx is not None
            first_line_no = match_idx + 1
            dup_line_no = match_idx + 3
            lines.insert(match_idx + 1, "\n")
            lines.insert(
                match_idx + 2,
                '          task-signature: ":app:testNativeTexcomp :app:mergeDexBenchmark"\n',
            )
            workflow.write_text("".join(lines), encoding="utf-8")

            result = self._run_guardrails(fixture, "--docs-only")
            self.assertNotEqual(result.returncode, 0)
            self.assertIn(
                f'.github/workflows/reusable-verify.yml: duplicate YAML mapping key "task-signature" '
                f"(first defined at line {first_line_no}, duplicated at line {dup_line_no})",
                result.stderr,
            )

        with self.subTest(case="duplicate key inside composite action fails with file and line numbers"):
            fixture = self._create_repo_fixture(writable_dirs=(".github",))
            action = fixture / ".github/actions/setup-gradle-config-cache/action.yml"
            lines = action.read_text(encoding="utf-8").splitlines(keepends=True)
            target_line = "  task-signature:\n"
            match_idx = next(
                (idx for idx, line in enumerate(lines) if line == target_line),
                None,
            )
            self.assertIsNotNone(match_idx, "Expected task-signature input in setup-gradle-config-cache/action.yml")
            assert match_idx is not None
            first_line_no = match_idx + 1
            # Insert duplicate key right after the 3-line task-signature input block (description, required, default).
            insert_idx = match_idx + 4
            dup_line_no = insert_idx + 1
            lines.insert(
                insert_idx,
                "  task-signature:\n"
                "    description: 'Duplicate input key'\n"
                "    required: false\n"
                "    default: ''\n",
            )
            action.write_text("".join(lines), encoding="utf-8")

            result = self._run_guardrails(fixture, "--docs-only")
            self.assertNotEqual(result.returncode, 0)
            self.assertIn(
                f'.github/actions/setup-gradle-config-cache/action.yml: duplicate YAML mapping key "task-signature" '
                f"(first defined at line {first_line_no}, duplicated at line {dup_line_no})",
                result.stderr,
            )

    def test_fails_when_cache_save_omits_continue_on_error_or_late_wave_omits_core_and_mockgrid(self) -> None:
        with self.subTest(case="workflow actions/cache/save omits continue-on-error"):
            fixture = self._create_repo_fixture(writable_dirs=(".github",))
            pub_path = fixture / ".github/workflows/publish.yml"
            content = pub_path.read_text(encoding="utf-8")
            target = (
                "      - name: Save ccache (publish-release)\n"
                "        if: always() && !cancelled() && github.event_name != 'pull_request' && steps.build-release-apk.outcome != 'skipped' && steps.restore-ccache.outcome == 'success' && steps.restore-ccache.outputs.cache-hit != 'true' && steps.check-ccache.outputs.has_entries == 'true'\n"
                "        continue-on-error: true\n"
                "        uses: actions/cache/save@55cc8345863c7cc4c66a329aec7e433d2d1c52a9 # v6.1.0\n"
            )
            self.assertIn(target, content)
            pub_path.write_text(
                content.replace(target, target.replace("        continue-on-error: true\n", ""), 1),
                encoding="utf-8",
            )
            result = self._run_guardrails(fixture, "--docs-only")
            self.assertNotEqual(result.returncode, 0)
            self.assertIn(
                '.github/workflows/publish.yml (job build, "Save ccache (publish-release)"): actions/cache/save step must set continue-on-error: true',
                result.stderr,
            )

        with self.subTest(case="composite action actions/cache/save omits continue-on-error"):
            fixture = self._create_repo_fixture(writable_dirs=(".github",))
            action_path = fixture / ".github/actions/setup-ccache/action.yml"
            content = action_path.read_text(encoding="utf-8")
            target = (
                "      continue-on-error: true\n"
                "      uses: actions/cache/save@55cc8345863c7cc4c66a329aec7e433d2d1c52a9 # v6.1.0\n"
            )
            self.assertIn(target, content)
            action_path.write_text(
                content.replace(target, "      uses: actions/cache/save@55cc8345863c7cc4c66a329aec7e433d2d1c52a9 # v6.1.0\n", 1),
                encoding="utf-8",
            )
            result = self._run_guardrails(fixture, "--docs-only")
            self.assertNotEqual(result.returncode, 0)
            self.assertIn(
                '.github/actions/setup-ccache/action.yml (composite, "Save official static ccache archive"): actions/cache/save step must set continue-on-error: true',
                result.stderr,
            )

        with self.subTest(case="late-wave job omits core-and-mockgrid from needs"):
            fixture = self._create_repo_fixture(writable_dirs=(".github",))
            reusable_path = fixture / ".github/workflows/reusable-verify.yml"
            content = reusable_path.read_text(encoding="utf-8")
            target = (
                "  app-instrumentation:\n"
                "    name: Android App Instrumentation & JNI Tests\n"
                "    needs: [detect-changes, ci-helper-tests, core-and-mockgrid, android-spotless, lib-compile-debug, app-compile-debug, app-checks, lib-unit-tests, app-benchmark-dex-check, app-unit-tests, app-roborazzi, app-lint-debug, lib-lint-debug]\n"
            )
            self.assertIn(target, content)
            reusable_path.write_text(
                content.replace(target, target.replace("core-and-mockgrid, ", "", 1), 1),
                encoding="utf-8",
            )
            result = self._run_guardrails(fixture, "--docs-only")
            self.assertNotEqual(result.returncode, 0)
            self.assertIn(
                "reusable-verify.yml (job app-instrumentation): must include fast-wave job core-and-mockgrid in needs for fail-fast stage gating",
                result.stderr,
            )

        with self.subTest(case="late-wave job omits core-and-mockgrid from if"):
            fixture = self._create_repo_fixture(writable_dirs=(".github",))
            reusable_path = fixture / ".github/workflows/reusable-verify.yml"
            content = reusable_path.read_text(encoding="utf-8")
            target = (
                "  app-instrumentation:\n"
                "    name: Android App Instrumentation & JNI Tests\n"
                "    needs: [detect-changes, ci-helper-tests, core-and-mockgrid, android-spotless, lib-compile-debug, app-compile-debug, app-checks, lib-unit-tests, app-benchmark-dex-check, app-unit-tests, app-roborazzi, app-lint-debug, lib-lint-debug]\n"
                "    if: ${{ !cancelled() && needs.detect-changes.result == 'success' && (needs.ci-helper-tests.result == 'success' || needs.ci-helper-tests.result == 'skipped') && (needs.core-and-mockgrid.result == 'success' || needs.core-and-mockgrid.result == 'skipped') && "
            )
            self.assertIn(target, content)
            reusable_path.write_text(
                content.replace(
                    target,
                    target.replace(
                        "(needs.core-and-mockgrid.result == 'success' || needs.core-and-mockgrid.result == 'skipped') && ",
                        "",
                        1,
                    ),
                    1,
                ),
                encoding="utf-8",
            )
            result = self._run_guardrails(fixture, "--docs-only")
            self.assertNotEqual(result.returncode, 0)
            self.assertIn(
                "reusable-verify.yml (job app-instrumentation): \"if\" condition must gate on (needs.core-and-mockgrid.result == 'success' || needs.core-and-mockgrid.result == 'skipped')",
                result.stderr,
            )

        with self.subTest(case="stage1b release job regresses needs"):
            fixture = self._create_repo_fixture(writable_dirs=(".github",))
            reusable_path = fixture / ".github/workflows/reusable-verify.yml"
            content = reusable_path.read_text(encoding="utf-8")
            target = (
                "  app-build:\n"
                "    name: Android App Debug & Release APKs\n"
                "    needs: [detect-changes]\n"
            )
            self.assertIn(target, content)
            reusable_path.write_text(
                content.replace(
                    target,
                    target.replace("detect-changes]", "detect-changes, app-unit-tests]", 1),
                    1,
                ),
                encoding="utf-8",
            )
            result = self._run_guardrails(fixture, "--docs-only")
            self.assertNotEqual(result.returncode, 0)
            self.assertIn(
                'reusable-verify.yml (job app-build): must declare needs: ["detect-changes"] to run in parallel with debug warm-up',
                result.stderr,
            )

        with self.subTest(case="stage1b release job omits detect-changes success from if"):
            fixture = self._create_repo_fixture(writable_dirs=(".github",))
            reusable_path = fixture / ".github/workflows/reusable-verify.yml"
            content = reusable_path.read_text(encoding="utf-8")
            target = (
                "  app-lint-release:\n"
                "    name: Android App Release Lint\n"
                "    needs: [detect-changes]\n"
                "    if: ${{ !cancelled() && needs.detect-changes.result == 'success' && github.event_name != 'pull_request' && needs.detect-changes.outputs.app == 'true' }}\n"
            )
            self.assertIn(target, content)
            reusable_path.write_text(
                content.replace(
                    target,
                    target.replace(
                        "needs.detect-changes.result == 'success' && ",
                        "",
                        1,
                    ),
                    1,
                ),
                encoding="utf-8",
            )
            result = self._run_guardrails(fixture, "--docs-only")
            self.assertNotEqual(result.returncode, 0)
            self.assertIn(
                "reusable-verify.yml (job app-lint-release): \"if\" condition must gate on detect-changes success",
                result.stderr,
            )


def load_tests(
    loader: unittest.TestLoader,
    tests: unittest.TestSuite,
    pattern: str | None,
) -> unittest.TestSuite:
    del tests, pattern
    return parallel_unittest.load_parallel_tests(loader, CheckRepoGuardrailsTest)


if __name__ == "__main__":
    unittest.main()

