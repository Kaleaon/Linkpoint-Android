#!/usr/bin/env python3
"""Unit tests for tools/ci/baseline_common.py and strict_json.py additions."""

from __future__ import annotations

import argparse
import contextlib
import io
import json
import os
import sys
import tempfile
import unittest
from unittest import mock

_CI_DIR = os.path.dirname(os.path.abspath(__file__))
if _CI_DIR not in sys.path:
    sys.path.insert(0, _CI_DIR)

import baseline_common
import strict_json

VALID_SHA = "25c1f4ddf9ed6700557d7abf6aa10fec586e92cb"


def _sample_baseline_header(**overrides: object) -> dict:
    doc: dict = {
        "schemaVersion": 1,
        "provenance": {
            "commitSha": VALID_SHA,
            "timestampUtc": "2026-12-26T00:00:00Z",
            "deviceProfile": "pixel6Api34Atd",
            "gpuMode": "swiftshader_indirect",
        },
        "defaults": {
            "softThresholdPct": 20.0,
            "hardThresholdPct": 50.0,
            "minDeltaAbs": {"metricA": 1.5},
        },
        "backends": {"filament": {"metricA": 10.0}},
    }
    doc.update(overrides)
    return doc


class StrictJsonAdditionsTest(unittest.TestCase):
    def test_is_valid_run_id(self) -> None:
        self.assertTrue(strict_json.is_valid_run_id("1"))
        self.assertTrue(strict_json.is_valid_run_id("1234567890"))
        self.assertTrue(strict_json.is_valid_run_id(" 42 "))
        self.assertFalse(strict_json.is_valid_run_id("0"))
        self.assertFalse(strict_json.is_valid_run_id("-5"))
        self.assertFalse(strict_json.is_valid_run_id("abc"))
        self.assertFalse(strict_json.is_valid_run_id(""))
        self.assertFalse(strict_json.is_valid_run_id(12345))
        self.assertFalse(strict_json.is_valid_run_id(None))

    def test_validate_threshold_workflow_alignment_with_optional_mappings_and_job_label(self) -> None:
        workflow_yaml = """name: Sample Refresh
on:
  workflow_dispatch:
    inputs:
      soft_threshold_pct:
        default: '20'
      hard_threshold_pct:
        default: '50'
      min_samples:
        default: '15'
jobs:
  refresh-baseline:
    steps:
      - env:
          SOFT_THRESHOLD_PCT: ${{ inputs.soft_threshold_pct || '20' }}
          HARD_THRESHOLD_PCT: ${{ inputs.hard_threshold_pct || '50' }}
          MIN_SAMPLES: ${{ inputs.min_samples || '15' }}
"""
        baseline_doc = {
            "defaults": {
                "softThresholdPct": 20.0,
                "hardThresholdPct": 50.0,
                "minSamples": 15,
            }
        }
        with tempfile.TemporaryDirectory() as tmp:
            wf_path = os.path.join(tmp, "refresh.yml")
            with open(wf_path, "w", encoding="utf-8") as fh:
                fh.write(workflow_yaml)

            # Matching required + present optional mapping passes.
            strict_json.validate_threshold_workflow_alignment(
                baseline_doc,
                wf_path,
                baseline_source="sample.json",
                job_id=("refresh-baseline", "refresh-other"),
                job_label="jobs.refresh-baseline",
                optional_mappings=(
                    ("minSamples", "min_samples", "MIN_SAMPLES", int),
                    ("p95SoftThresholdPct", "p95_soft_threshold_pct", "P95_SOFT_THRESHOLD_PCT", float),
                ),
            )

            # Drifted optional mapping fails with the custom job_label.
            drifted = {"defaults": {**baseline_doc["defaults"], "minSamples": 10}}
            with self.assertRaisesRegex(ValueError, r"jobs\.refresh-baseline env\.MIN_SAMPLES"):
                strict_json.validate_threshold_workflow_alignment(
                    drifted,
                    wf_path,
                    baseline_source="sample.json",
                    job_id=("refresh-baseline", "refresh-other"),
                    job_label="jobs.refresh-baseline",
                    optional_mappings=(("minSamples", "min_samples", "MIN_SAMPLES", int),),
                )


class BaselineCommonTest(unittest.TestCase):
    def test_validate_baseline_header_accepts_valid_and_rejects_malformed(self) -> None:
        doc = _sample_baseline_header()
        provenance, defaults, soft, hard = baseline_common.validate_baseline_header(doc, source="ok.json")
        self.assertEqual(provenance["commitSha"], VALID_SHA)
        self.assertEqual(defaults["softThresholdPct"], 20.0)
        self.assertEqual(soft, 20.0)
        self.assertEqual(hard, 50.0)

        # Requiring run provenance fails when workflow/runId are omitted.
        with self.assertRaisesRegex(ValueError, "workflow"):
            baseline_common.validate_baseline_header(doc, require_run_provenance=True)

        # Valid workflow + runId passes with require_run_provenance=True.
        doc_with_run = json.loads(json.dumps(doc))
        doc_with_run["provenance"]["workflow"] = "PSS Soak Refresh"
        doc_with_run["provenance"]["runId"] = "987654321"
        baseline_common.validate_baseline_header(doc_with_run, require_run_provenance=True)

        # Invalid runId is rejected even when require_run_provenance=False.
        bad_run_id = json.loads(json.dumps(doc_with_run))
        bad_run_id["provenance"]["runId"] = "0"
        with self.assertRaisesRegex(ValueError, "provenance.runId"):
            baseline_common.validate_baseline_header(bad_run_id)

        # Non-UTC timestamp is rejected.
        bad_ts = json.loads(json.dumps(doc))
        bad_ts["provenance"]["timestampUtc"] = "2026-12-26T00:00:00-08:00"
        with self.assertRaisesRegex(ValueError, "timestampUtc"):
            baseline_common.validate_baseline_header(bad_ts)

        # Inverted thresholds are rejected.
        bad_thresh = json.loads(json.dumps(doc))
        bad_thresh["defaults"]["softThresholdPct"] = 60.0
        bad_thresh["defaults"]["hardThresholdPct"] = 50.0
        with self.assertRaisesRegex(ValueError, "softThresholdPct"):
            baseline_common.validate_baseline_header(bad_thresh)

        # Negative minDeltaAbs is rejected.
        bad_delta = json.loads(json.dumps(doc))
        bad_delta["defaults"]["minDeltaAbs"]["metricA"] = -1.0
        with self.assertRaisesRegex(ValueError, "minDeltaAbs"):
            baseline_common.validate_baseline_header(bad_delta)

    def test_load_baseline_handles_none_missing_duplicate_keys_and_valid(self) -> None:
        self.assertIsNone(baseline_common.load_baseline(None, lambda d, **kw: d))
        with tempfile.TemporaryDirectory() as tmp:
            missing = os.path.join(tmp, "missing.json")
            with self.assertRaises(FileNotFoundError):
                baseline_common.load_baseline(missing, lambda d, **kw: d)

            dup_path = os.path.join(tmp, "dup.json")
            with open(dup_path, "w", encoding="utf-8") as fh:
                fh.write('{"schemaVersion": 1, "schemaVersion": 1}')
            with self.assertRaisesRegex(ValueError, "Duplicate JSON key"):
                baseline_common.load_baseline(dup_path, lambda d, **kw: d)

            ok_path = os.path.join(tmp, "ok.json")
            baseline_common.write_baseline_file(ok_path, _sample_baseline_header())
            loaded = baseline_common.load_baseline(
                ok_path,
                lambda d, source, require_run_provenance=False: (
                    baseline_common.validate_baseline_header(
                        d, source=source, require_run_provenance=require_run_provenance
                    )
                    and d
                ),
            )
            assert loaded is not None
            self.assertEqual(loaded["schemaVersion"], 1)

    def test_build_baseline_provenance_and_resolve_threshold_defaults(self) -> None:
        with mock.patch.dict(
            os.environ,
            {
                "GITHUB_SHA": VALID_SHA,
                "GITHUB_WORKFLOW": "CI Refresh",
                "GITHUB_RUN_ID": "123456",
            },
            clear=False,
        ):
            prov = baseline_common.build_baseline_provenance(
                existing_provenance={"deviceProfile": "redfin-api34", "gpuMode": "hardware_vulkan"},
                timestamp_utc="2026-12-26T00:00:00Z",
            )
        self.assertEqual(prov["commitSha"], VALID_SHA)
        self.assertEqual(prov["timestampUtc"], "2026-12-26T00:00:00Z")
        self.assertEqual(prov["deviceProfile"], "redfin-api34")
        self.assertEqual(prov["gpuMode"], "hardware_vulkan")
        self.assertEqual(prov["workflow"], "CI Refresh")
        self.assertEqual(prov["runId"], "123456")

        soft, hard = baseline_common.resolve_threshold_defaults(
            existing_defaults={"softThresholdPct": 15.0},
            soft_threshold_pct=None,
            hard_threshold_pct=40.0,
            default_soft_threshold_pct=20.0,
            default_hard_threshold_pct=50.0,
        )
        self.assertEqual((soft, hard), (15.0, 40.0))

    def test_validate_hardware_soak_fidelity_errors_strict_flags_and_viewport(self) -> None:
        # Valid physical hardware soak report passes.
        self.assertEqual(
            baseline_common.validate_hardware_soak_fidelity_errors(
                subject="test.json (filament-vulkan)",
                soak_classification="hardware_soak",
                used_software_gl_fallback=False,
                viewport_width_px=1080,
                viewport_height_px=2400,
            ),
            [],
        )

        # Missing soakClassification and missing usedSoftwareGlFallback are both rejected.
        missing_errors = baseline_common.validate_hardware_soak_fidelity_errors(
            subject="missing.json (filament)",
            soak_classification=None,
            used_software_gl_fallback=None,
            viewport_width_px=1080,
            viewport_height_px=2400,
        )
        self.assertEqual(len(missing_errors), 2, missing_errors)
        self.assertTrue(any("soakClassification" in err for err in missing_errors), missing_errors)
        self.assertTrue(any("usedSoftwareGlFallback=None" in err for err in missing_errors), missing_errors)

        # usedSoftwareGlFallback=True and 512x512 shortcut viewport are rejected.
        bad_errors = baseline_common.validate_hardware_soak_fidelity_errors(
            subject="bad.json (filament)",
            soak_classification="emulator_functional",
            used_software_gl_fallback=True,
            viewport_width_px=512,
            viewport_height_px=512,
        )
        self.assertEqual(len(bad_errors), 3, bad_errors)
        self.assertTrue(any("usedSoftwareGlFallback=True" in err for err in bad_errors), bad_errors)
        self.assertTrue(any("512x512" in err for err in bad_errors), bad_errors)

        # Missing / non-positive / bool viewport dimensions are rejected.
        vp_errors = baseline_common.validate_hardware_soak_fidelity_errors(
            subject="vp.json (filament)",
            soak_classification="hardware_soak",
            used_software_gl_fallback=False,
            viewport_width_px=True,
            viewport_height_px=0,
        )
        self.assertEqual(len(vp_errors), 1, vp_errors)
        self.assertIn("missing or non-positive viewport dimensions", vp_errors[0])

    def test_run_validate_baseline_cli_and_extract_provenance_kwargs(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            path = os.path.join(tmp, "baseline.json")
            baseline_common.write_baseline_file(path, _sample_baseline_header())

            stdout_buf = io.StringIO()
            with contextlib.redirect_stdout(stdout_buf):
                rc = baseline_common.run_validate_baseline_cli(
                    path,
                    label="sample",
                    load_fn=lambda p, require_run_provenance=False: _sample_baseline_header(),
                )
            self.assertEqual(rc, 0)
            self.assertIn("OK: validated sample baseline", stdout_buf.getvalue())

            stderr_buf = io.StringIO()
            with contextlib.redirect_stderr(stderr_buf):
                rc_err = baseline_common.run_validate_baseline_cli(
                    path,
                    label="sample",
                    load_fn=lambda p, require_run_provenance=False: (_ for _ in ()).throw(ValueError("bad")),
                )
            self.assertEqual(rc_err, 1)
            self.assertIn("ERROR: bad", stderr_buf.getvalue())

        ns = argparse.Namespace(
            provenance_commit_sha=VALID_SHA,
            provenance_timestamp_utc="",
            provenance_device_profile="redfin",
            provenance_gpu_mode="",
            provenance_workflow="wf",
            provenance_run_id="42",
        )
        self.assertEqual(
            baseline_common.extract_provenance_kwargs(ns),
            {
                "provenance_commit_sha": VALID_SHA,
                "provenance_timestamp_utc": None,
                "provenance_device_profile": "redfin",
                "provenance_gpu_mode": None,
                "provenance_workflow": "wf",
                "provenance_run_id": "42",
            },
        )

    def test_resolve_noise_floor_caps_relative_and_handles_zero_and_opt_out(self) -> None:
        # Capped by abs(base_value) * min_delta_rel_cap when raw_min_abs is larger.
        self.assertAlmostEqual(
            baseline_common.resolve_noise_floor(512.0, 256.0, min_delta_rel_cap=0.08),
            40.96,
        )
        # Retains raw_min_abs when smaller than relative cap.
        self.assertAlmostEqual(
            baseline_common.resolve_noise_floor(465000.0, 16384.0, min_delta_rel_cap=0.08),
            16384.0,
        )
        # Zero baseline retains uncapped raw_min_abs.
        self.assertAlmostEqual(
            baseline_common.resolve_noise_floor(0.0, 5.0, min_delta_rel_cap=0.08),
            5.0,
        )
        # min_delta_rel_cap == 0 disables relative cap.
        self.assertAlmostEqual(
            baseline_common.resolve_noise_floor(100.0, 50.0, min_delta_rel_cap=0.0),
            50.0,
        )
        # Negative baseline uses abs(base_value).
        self.assertAlmostEqual(
            baseline_common.resolve_noise_floor(-100.0, 50.0, min_delta_rel_cap=0.10),
            10.0,
        )
        # allow_uncapped bypasses min_delta_rel_cap up to MAX_UNCAPPED_NOISE_FLOOR_REL_CAP (1.0).
        self.assertAlmostEqual(
            baseline_common.resolve_noise_floor(100.0, 50.0, min_delta_rel_cap=0.08, allow_uncapped=True),
            50.0,
        )
        self.assertAlmostEqual(
            baseline_common.resolve_noise_floor(100.0, 250.0, min_delta_rel_cap=0.08, allow_uncapped=True),
            100.0,
        )

    def test_validate_noise_floor_not_blinding_and_header_validation(self) -> None:
        # Effective floor below soft threshold passes.
        eff = baseline_common.validate_noise_floor_not_blinding(
            context="metricA",
            base_value=100.0,
            raw_min_abs=50.0,
            soft_threshold_pct=15.0,
            min_delta_rel_cap=0.10,
        )
        self.assertAlmostEqual(eff, 10.0)

        # Effective floor >= soft threshold raises ValueError naming metric, floor, and soft delta.
        with self.assertRaisesRegex(ValueError, r"metricA.*blinding effective noise floor.*soft threshold delta"):
            baseline_common.validate_noise_floor_not_blinding(
                context="metricA",
                base_value=100.0,
                raw_min_abs=50.0,
                soft_threshold_pct=15.0,
                min_delta_rel_cap=0.15,
            )

        # Zero baseline never fails blinding check.
        self.assertAlmostEqual(
            baseline_common.validate_noise_floor_not_blinding(
                context="metricZero",
                base_value=0.0,
                raw_min_abs=5.0,
                soft_threshold_pct=15.0,
                min_delta_rel_cap=0.10,
            ),
            5.0,
        )

        # Explicit allow_uncapped opt-out bypasses blinding rejection.
        self.assertAlmostEqual(
            baseline_common.validate_noise_floor_not_blinding(
                context="metricOptOut",
                base_value=100.0,
                raw_min_abs=50.0,
                soft_threshold_pct=15.0,
                min_delta_rel_cap=0.20,
                allow_uncapped=True,
            ),
            50.0,
        )

        # Header validation accepts valid optional fields and rejects invalid types/values.
        ok_doc = _sample_baseline_header()
        ok_doc["defaults"]["minDeltaRelCap"] = 0.08
        ok_doc["defaults"]["allowUncappedNoiseFloor"] = False
        ok_doc["defaults"]["allowUncappedNoiseFloorByMetric"] = {"metricA": True}
        baseline_common.validate_baseline_header(ok_doc)

        for bad_cap in (-0.01, True, "0.1", float("nan"), float("inf")):
            with self.subTest(bad_cap=bad_cap):
                bad_doc = _sample_baseline_header()
                bad_doc["defaults"]["minDeltaRelCap"] = bad_cap
                with self.assertRaisesRegex(ValueError, "minDeltaRelCap"):
                    baseline_common.validate_baseline_header(bad_doc)

        bad_flag = _sample_baseline_header()
        bad_flag["defaults"]["allowUncappedNoiseFloor"] = "yes"
        with self.assertRaisesRegex(ValueError, "allowUncappedNoiseFloor"):
            baseline_common.validate_baseline_header(bad_flag)

        bad_map = _sample_baseline_header()
        bad_map["defaults"]["allowUncappedNoiseFloorByMetric"] = {"metricA": 1}
        with self.assertRaisesRegex(ValueError, "allowUncappedNoiseFloorByMetric"):
            baseline_common.validate_baseline_header(bad_map)


if __name__ == "__main__":
    unittest.main()
