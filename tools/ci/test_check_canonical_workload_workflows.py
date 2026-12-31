#!/usr/bin/env python3
"""Unit tests for tools/ci/check_canonical_workload_workflows.py."""

from __future__ import annotations

import json
from pathlib import Path
import shutil
import sys
import tempfile
import unittest

_CI_DIR = str(Path(__file__).resolve().parent)
if _CI_DIR not in sys.path:
    sys.path.insert(0, _CI_DIR)

import check_canonical_workload_workflows as guardrail  # noqa: E402

REPO_ROOT = Path(__file__).resolve().parents[2]


def _copy_fixture_repo(dest: Path) -> None:
    files = (
        guardrail.MANIFEST_REL,
        *guardrail.WORKFLOW_RELS,
    )
    for rel in files:
        src = REPO_ROOT / rel
        dst = dest / rel
        dst.parent.mkdir(parents=True, exist_ok=True)
        shutil.copy2(src, dst)


class CheckCanonicalWorkloadWorkflowsTest(unittest.TestCase):
    def test_real_repository_passes(self) -> None:
        errors = guardrail.check_repo(REPO_ROOT)
        self.assertEqual(errors, [], "\n".join(errors))

    def test_detects_missing_tier_in_opensim_live_dispatch_options(self) -> None:
        with tempfile.TemporaryDirectory() as tmp_dir:
            root = Path(tmp_dir)
            _copy_fixture_repo(root)
            wf = root / ".github/workflows/opensim-live.yml"
            wf.write_text(
                wf.read_text(encoding="utf-8").replace("          - 'region-crossing'\n", ""),
                encoding="utf-8",
            )
            errors = guardrail.check_repo(root)
            self.assertTrue(
                any("opensim-live.yml" in err and "workload_profile.options" in err for err in errors),
                errors,
            )

    def test_detects_hardcoded_matrix_in_reusable_opensim_live(self) -> None:
        with tempfile.TemporaryDirectory() as tmp_dir:
            root = Path(tmp_dir)
            _copy_fixture_repo(root)
            wf = root / ".github/workflows/reusable-opensim-live.yml"
            wf.write_text(
                wf.read_text(encoding="utf-8").replace(
                    "profile: ${{ fromJson(needs.opensim-live-gate.outputs.workload_profiles) }}",
                    "profile:\n          - sparse-baseline\n          - dense-pbr",
                ),
                encoding="utf-8",
            )
            errors = guardrail.check_repo(root)
            self.assertTrue(
                any("reusable-opensim-live.yml" in err and "fromJson" in err for err in errors),
                errors,
            )

    def test_detects_new_manifest_tier_drift_across_static_dispatch_options(self) -> None:
        with tempfile.TemporaryDirectory() as tmp_dir:
            root = Path(tmp_dir)
            _copy_fixture_repo(root)
            manifest_path = root / guardrail.MANIFEST_REL
            doc = json.loads(manifest_path.read_text(encoding="utf-8"))
            doc["tiers"].append({"id": "ultra-mesh"})
            manifest_path.write_text(json.dumps(doc, indent=2), encoding="utf-8")

            errors = guardrail.check_repo(root)
            self.assertTrue(any("opensim-live.yml" in err for err in errors), errors)
            self.assertTrue(any("physical-device-lab.yml" in err for err in errors), errors)

    def test_detects_missing_pss_soak_region_crossing_slice_and_upload_glob(self) -> None:
        with tempfile.TemporaryDirectory() as tmp_dir:
            root = Path(tmp_dir)
            _copy_fixture_repo(root)
            wf = root / ".github/workflows/pss-soak-baseline-refresh.yml"
            text = wf.read_text(encoding="utf-8")
            text = text.replace("filamentRegionCrossingPssSoakAndTrimReclamation", "removedMethod")
            text = text.replace("region-crossing-pss-soak-report-*.json", "removed-glob.json")
            wf.write_text(text, encoding="utf-8")

            errors = guardrail.check_repo(root)
            self.assertTrue(
                any("pss-soak-baseline-refresh.yml" in err and "filamentRegionCrossingPssSoakAndTrimReclamation" in err for err in errors),
                errors,
            )
            self.assertTrue(
                any("pss-soak-baseline-refresh.yml" in err and "region-crossing-pss-soak-report-*.json" in err for err in errors),
                errors,
            )

    def test_detects_forbidden_vulkan_region_crossing_on_software_emulator(self) -> None:
        with tempfile.TemporaryDirectory() as tmp_dir:
            root = Path(tmp_dir)
            _copy_fixture_repo(root)
            wf = root / ".github/workflows/thermal-stability-baseline-refresh.yml"
            text = wf.read_text(encoding="utf-8").replace(
                "glesRegionCrossingThermalStabilityAndDiagnosticsExport",
                "glesRegionCrossingThermalStabilityAndDiagnosticsExport\n            # filamentVulkanRegionCrossingThermalStabilityAndDiagnosticsExport",
            )
            wf.write_text(text, encoding="utf-8")

            errors = guardrail.check_repo(root)
            self.assertTrue(
                any(
                    "thermal-stability-baseline-refresh.yml" in err
                    and "filamentVulkanRegionCrossingThermalStabilityAndDiagnosticsExport" in err
                    for err in errors
                ),
                errors,
            )

    def test_detects_hardcoded_workload_filter_in_physical_device_lab(self) -> None:
        with tempfile.TemporaryDirectory() as tmp_dir:
            root = Path(tmp_dir)
            _copy_fixture_repo(root)
            wf = root / ".github/workflows/physical-device-lab.yml"
            text = wf.read_text(encoding="utf-8").replace(
                "ALLOWED_WORKLOADS_JSON: ${{ needs.build-benchmark-apks.outputs.allowed_workloads }}",
                "UNUSED_VAR: all|local|sparse-baseline",
            )
            wf.write_text(text, encoding="utf-8")

            errors = guardrail.check_repo(root)
            self.assertTrue(
                any("physical-device-lab.yml" in err and "ALLOWED_WORKLOADS_JSON" in err for err in errors),
                errors,
            )

    def test_detects_allow_missing_metrics_in_opensim_refresh_workflow(self) -> None:
        with tempfile.TemporaryDirectory() as tmp_dir:
            root = Path(tmp_dir)
            _copy_fixture_repo(root)
            wf = root / ".github/workflows/opensim-workload-baseline-refresh.yml"
            text = wf.read_text(encoding="utf-8").replace(
                "--no-fail-on-regression",
                "--no-fail-on-regression \\\n            --allow-missing-metrics",
            )
            wf.write_text(text, encoding="utf-8")

            errors = guardrail.check_repo(root)
            self.assertTrue(
                any(
                    "opensim-workload-baseline-refresh.yml" in err
                    and "--allow-missing-metrics" in err
                    for err in errors
                ),
                errors,
            )

    def test_detects_missing_candidate_completeness_check_in_opensim_refresh_workflow(self) -> None:
        with tempfile.TemporaryDirectory() as tmp_dir:
            root = Path(tmp_dir)
            _copy_fixture_repo(root)
            wf = root / ".github/workflows/opensim-workload-baseline-refresh.yml"
            text = wf.read_text(encoding="utf-8").replace(
                "python3 tools/ci/promote_device_baselines.py",
                "# removed promote_device_baselines.py",
            )
            wf.write_text(text, encoding="utf-8")

            errors = guardrail.check_repo(root)
            self.assertTrue(
                any(
                    "opensim-workload-baseline-refresh.yml" in err
                    and "promote_device_baselines.py" in err
                    for err in errors
                ),
                errors,
            )


if __name__ == "__main__":
    unittest.main()
