#!/usr/bin/env python3
"""Ruleset, branch-protection, and performance/shard-timing baseline guardrail tests."""

from __future__ import annotations

import json
import re
import sys
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
from guardrail_test_harness import (  # noqa: E402
    CheckRepoGuardrailsTestBase,
    REPO_ROOT,
)
import parallel_unittest  # noqa: E402
import report_benchmarks  # noqa: E402


class CheckRepoGuardrailsRulesetsBaselinesTest(CheckRepoGuardrailsTestBase):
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

        # Feature-branch commit.ref is rejected even on pre-calibration baselines (no workflow/runId)
        # when JVM_BENCHMARK_STRICT=0.
        fixture_legacy_bad_ref = self._create_repo_fixture(writable_dirs=("tools/ci",))
        baseline_legacy_bad_ref = fixture_legacy_bad_ref / "tools/ci/benchmark_baseline.json"
        data_legacy_bad_ref = json.loads(baseline_legacy_bad_ref.read_text(encoding="utf-8"))
        data_legacy_bad_ref["commit"].pop("workflow", None)
        data_legacy_bad_ref["commit"].pop("runId", None)
        data_legacy_bad_ref["commit"]["ref"] = "stitch/feature-branch"
        baseline_legacy_bad_ref.write_text(json.dumps(data_legacy_bad_ref, indent=2) + "\n", encoding="utf-8")
        result_legacy_bad_ref = self._run_guardrails(
            fixture_legacy_bad_ref,
            env_overrides={"JVM_BENCHMARK_STRICT": "0"},
        )
        self.assertNotEqual(result_legacy_bad_ref.returncode, 0)
        self.assertIn("Baseline validation failed", result_legacy_bad_ref.stderr)
        self.assertIn("commit.ref", result_legacy_bad_ref.stderr)

        # Legacy pre-calibration baseline on main (no workflow/runId) emits a CI warning and passes
        # until JVM_BENCHMARK_STRICT=1 or promote_device_baselines.apply_ci_ratchets locks it.
        fixture_legacy = self._create_repo_fixture(writable_dirs=("tools/ci",))
        baseline_legacy = fixture_legacy / "tools/ci/benchmark_baseline.json"
        data_legacy = json.loads(baseline_legacy.read_text(encoding="utf-8"))
        data_legacy["commit"].pop("workflow", None)
        data_legacy["commit"].pop("runId", None)
        data_legacy["commit"]["ref"] = "main"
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

    def test_opensim_workload_guardrail_enforces_bounded_pending_calibration_expiry(self) -> None:
        cases = (
            (
                "missing_createdAtUtc",
                lambda p: p.pop("createdAtUtc", None),
                "createdAtUtc",
            ),
            (
                "missing_expiresAtUtc",
                lambda p: p.pop("expiresAtUtc", None),
                "expiresAtUtc",
            ),
            (
                "window_exceeds_14_days",
                lambda p: p.update({
                    "createdAtUtc": "2026-12-30T18:03:18Z",
                    "expiresAtUtc": "2027-01-20T18:03:18Z",
                }),
                "14.0-day limit",
            ),
            (
                "expired_pending_calibration",
                lambda p: p.update({
                    "createdAtUtc": "2026-12-01T00:00:00Z",
                    "expiresAtUtc": "2026-12-10T00:00:00Z",
                }),
                "expired at",
            ),
        )
        for label, mutate, expected_token in cases:
            with self.subTest(case=label):
                fixture = self._create_repo_fixture(writable_dirs=("tools/ci",))
                baseline = fixture / "tools/ci/opensim_workload_baseline.json"
                data = json.loads(baseline.read_text(encoding="utf-8"))
                mutate(data["workloadContract"]["pendingCalibration"])
                baseline.write_text(json.dumps(data, indent=2) + "\n", encoding="utf-8")

                result = self._run_guardrails(fixture)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn("Baseline validation failed", result.stderr)
                self.assertIn(expected_token, result.stderr)

    def test_fails_when_benchmark_refresh_fallback_branch_omits_stale_json_cleanup(self) -> None:
        fixture = self._create_repo_fixture(writable_dirs=(".github",))
        workflow = fixture / ".github/workflows/benchmark-baseline-refresh.yml"
        content = workflow.read_text(encoding="utf-8")
        target = (
            '                elif find world/src/benchmarkTest -name "${suite}.kt" -print -quit | grep -q .; then\n'
            '                  WORLD_TESTS+=(--tests "*${suite}")\n'
            '                  rm -f "world/build/reports/benchmarks/${suite}.json"'
        )
        replacement = (
            '                elif find world/src/benchmarkTest -name "${suite}.kt" -print -quit | grep -q .; then\n'
            '                  WORLD_TESTS+=(--tests "*${suite}")'
        )
        self.assertIn(target, content)
        workflow.write_text(content.replace(target, replacement, 1), encoding="utf-8")

        result = self._run_guardrails(fixture)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("benchmark-baseline-refresh.yml", result.stderr)
        self.assertIn("world/build/reports/benchmarks/${suite}.json", result.stderr)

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


def load_tests(
    loader: unittest.TestLoader,
    tests: unittest.TestSuite,
    pattern: str | None,
) -> unittest.TestSuite:
    del tests, pattern
    return parallel_unittest.load_parallel_tests(loader, CheckRepoGuardrailsRulesetsBaselinesTest)


if __name__ == "__main__":
    unittest.main()
