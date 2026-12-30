#!/usr/bin/env python3
"""Exercise the ratchet reader and its fail-closed workflow shell contract."""

import json
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest

SCRIPT = Path(__file__).with_name("device_baseline_ratchet.py")
KEYS = ("emulatorMacrobenchmarkFailOnNew", "physicalMacrobenchmarkFailOnNew")

sys.path.insert(0, str(Path(__file__).resolve().parent))
import device_baseline_ratchet  # noqa: E402
import report_benchmarks  # noqa: E402


class DeviceBaselineRatchetTest(unittest.TestCase):
    def test_ratchet_and_calibrated_baseline(self):
        for key in KEYS:
            with self.subTest(key=key), tempfile.TemporaryDirectory() as d:
                cfg = Path(d) / "ratchet.json"
                baseline = Path(d) / "baseline.json"
                for enabled, metadata, expected in (
                    (False, {}, "0"),
                    (True, {}, "1"),
                    (False, {"commit": {"benchmarksSha256": "digest"}}, "1"),
                    (False, {"benchmarks": {"renderer.rendererFrameDurationMs.P50": {}}}, "1"),
                    (False, {"benchmarks": {"renderer.rendererRenderDurationMs.P95": {}}}, "1"),
                    (False, {"benchmarks": {"renderer.rendererGpuSubmitSwapDurationMs.P99": {}}}, "1"),
                    (False, {"benchmarks": {"renderer.rendererSceneSyncDurationMs.P50": {}}}, "1"),
                    (False, {"benchmarks": {"renderer.rendererAvatarSkinDurationMs.P95": {}}}, "1"),
                    (False, {"benchmarks": {"renderer.rendererGpuTextureUploadDurationMs.P99": {}}}, "1"),
                    (False, {"benchmarks": {"renderer.rendererTextureDecodeDurationMs.P50": {}}}, "1"),
                    (False, {"benchmarks": {"renderer.rendererMeshDecodeDurationMs.P95": {}}}, "1"),
                    (False, {"benchmarks": {"renderer.rendererHudRenderDurationMs.P50": {}}}, "1"),
                    (False, {"benchmarks": {"renderer.rendererHudSyncDurationMs.P95": {}}}, "1"),
                    (False, {"benchmarks": {"renderer.rendererProjectedLabelsDurationMs.P99": {}}}, "1"),
                    (False, {"benchmarks": {"renderer.rendererSculptDecodeDurationMs.P50": {}}}, "1"),
                    (False, {"benchmarks": {"renderer.rendererGpuMediaUploadDurationMs.P95": {}}}, "1"),
                    (False, {"benchmarks": {"renderer.rendererEventQueuePollDurationMs.P99": {}}}, "1"),
                    (False, {"benchmarks": {"renderer.rendererAssetDecodeMaterialDurationMs.P50": {}}}, "1"),
                    (False, {"benchmarks": {"renderer.rendererAssetDecodeSculptMapDurationMs.P95": {}}}, "1"),
                    (False, {"benchmarks": {"renderer.rendererAssetDecodeAnimationDurationMs.P99": {}}}, "1"),
                    (False, {"benchmarks": {"renderer.rendererAssetDecodeSettingsDurationMs.P50": {}}}, "1"),
                ):
                    cfg.write_text(json.dumps({k: enabled if k == key else False for k in KEYS}))
                    baseline.write_text(json.dumps(metadata))
                    result = subprocess.run(
                        [sys.executable, str(SCRIPT), str(cfg), str(baseline), key],
                        capture_output=True, text=True, check=True,
                    )
                    self.assertEqual(result.stdout.strip(), expected)

    def test_renderer_trace_metric_tokens_match_report_benchmarks(self):
        expected_tokens = tuple(
            f".{metric}." for metric in report_benchmarks.ALL_VIEWPORT_RENDERER_TRACE_METRICS
        )
        self.assertEqual(device_baseline_ratchet.RENDERER_TRACE_METRIC_TOKENS, expected_tokens)

    def test_full_catalog_core_and_subsystem_tokens_activate_ratchet(self):
        import perfetto_trace_catalog

        core = perfetto_trace_catalog.CORE_VIEWPORT_RENDERER_TRACE_METRICS
        subsystem = perfetto_trace_catalog.SUBSYSTEM_VIEWPORT_RENDERER_TRACE_METRICS
        all_metrics = perfetto_trace_catalog.ALL_VIEWPORT_RENDERER_TRACE_METRICS
        self.assertGreaterEqual(len(core), 3)
        self.assertGreaterEqual(len(subsystem), 15)
        self.assertEqual(len(all_metrics), len(core) + len(subsystem))
        self.assertGreaterEqual(len(all_metrics), 18)
        self.assertEqual(
            set(device_baseline_ratchet.RENDERER_TRACE_METRIC_TOKENS),
            {*(f".{m}." for m in core), *(f".{m}." for m in subsystem)},
        )
        with tempfile.TemporaryDirectory() as d:
            cfg = Path(d) / "ratchet.json"
            cfg.write_text(json.dumps({k: False for k in KEYS}))
            baseline = Path(d) / "baseline.json"
            for metric in all_metrics:
                with self.subTest(metric=metric):
                    baseline.write_text(
                        json.dumps({"benchmarks": {f"ViewportBenchmark::viewportDense.{metric}.P50": {}}})
                    )
                    for key in KEYS:
                        self.assertTrue(device_baseline_ratchet.fail_on_new(cfg, baseline, key))

    def test_per_lane_ratchet_independence(self):
        with tempfile.TemporaryDirectory() as d:
            cfg = Path(d) / "ratchet.json"
            uncalibrated = Path(d) / "baseline.json"
            uncalibrated.write_text(json.dumps({"benchmarks": {"FrameTimingBenchmark::case.frameDurationCpuMs.P50": {}}}))

            cfg.write_text(json.dumps({
                "emulatorMacrobenchmarkFailOnNew": True,
                "physicalMacrobenchmarkFailOnNew": False,
            }))
            emu = subprocess.run(
                [sys.executable, str(SCRIPT), str(cfg), str(uncalibrated), "emulatorMacrobenchmarkFailOnNew"],
                capture_output=True, text=True, check=True,
            )
            phys = subprocess.run(
                [sys.executable, str(SCRIPT), str(cfg), str(uncalibrated), "physicalMacrobenchmarkFailOnNew"],
                capture_output=True, text=True, check=True,
            )
            self.assertEqual(emu.stdout.strip(), "1")
            self.assertEqual(phys.stdout.strip(), "0")

            cfg.write_text(json.dumps({
                "emulatorMacrobenchmarkFailOnNew": False,
                "physicalMacrobenchmarkFailOnNew": True,
            }))
            emu_after = subprocess.run(
                [sys.executable, str(SCRIPT), str(cfg), str(uncalibrated), "emulatorMacrobenchmarkFailOnNew"],
                capture_output=True, text=True, check=True,
            )
            phys_after = subprocess.run(
                [sys.executable, str(SCRIPT), str(cfg), str(uncalibrated), "physicalMacrobenchmarkFailOnNew"],
                capture_output=True, text=True, check=True,
            )
            self.assertEqual(emu_after.stdout.strip(), "0")
            self.assertEqual(phys_after.stdout.strip(), "1")

    def test_invalid_config_stops_shell_before_non_strict_comparison(self):
        with tempfile.TemporaryDirectory() as d:
            cfg = Path(d) / "ratchet.json"
            baseline = Path(d) / "baseline.json"
            baseline.write_text(json.dumps({"commit": {"benchmarksSha256": "digest"}}))
            for content in (None, "{", "{}", json.dumps({k: "true" for k in KEYS})):
                with self.subTest(content=content):
                    cfg.unlink(missing_ok=True)
                    if content is not None:
                        cfg.write_text(content)
                    proc = subprocess.run(
                        ["bash", "-c", 'set -euo pipefail; enabled="$("$@")"; echo COMPARE',
                         "test", sys.executable, str(SCRIPT), str(cfg), str(baseline), KEYS[0]],
                        capture_output=True, text=True,
                    )
                    self.assertNotEqual(proc.returncode, 0)
                    self.assertNotIn("COMPARE", proc.stdout)

    def test_workload_contract_with_pending_calibration_does_not_enable_ratchet_alone(self):
        canonical_contract = report_benchmarks.build_canonical_workload_contract()
        with tempfile.TemporaryDirectory() as d:
            cfg = Path(d) / "ratchet.json"
            cfg.write_text(json.dumps({k: False for k in KEYS}))
            baseline = Path(d) / "baseline.json"

            # Uncalibrated baseline carrying pendingCalibration without provenance stays disabled (0).
            baseline.write_text(json.dumps({
                "workloadContract": {
                    **canonical_contract,
                    "manifestSha256": "0" * 64,
                    "pendingCalibration": {
                        "targetManifestSha256": canonical_contract["manifestSha256"],
                        "targetTierFingerprints": dict(canonical_contract["tierFingerprints"]),
                        "reason": "Pending calibration.",
                    },
                },
                "benchmarks": {"FrameTimingBenchmark::case.frameDurationCpuMs.P50": {}},
            }))
            for key in KEYS:
                proc = subprocess.run(
                    [sys.executable, str(SCRIPT), str(cfg), str(baseline), key],
                    capture_output=True, text=True, check=True,
                )
                self.assertEqual(proc.stdout.strip(), "0")

            # Calibrated baseline with clean workloadContract and benchmarksSha256 auto-enables (1).
            baseline.write_text(json.dumps({
                "workloadContract": canonical_contract,
                "commit": {"benchmarksSha256": "a" * 64},
                "benchmarks": {"FrameTimingBenchmark::case.frameDurationCpuMs.P50": {}},
            }))
            for key in KEYS:
                proc = subprocess.run(
                    [sys.executable, str(SCRIPT), str(cfg), str(baseline), key],
                    capture_output=True, text=True, check=True,
                )
                self.assertEqual(proc.stdout.strip(), "1")


if __name__ == "__main__":
    unittest.main()
