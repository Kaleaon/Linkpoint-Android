#!/usr/bin/env python3
"""Unit tests for tools/ci/verify_thermal_stability_report.py."""

from __future__ import annotations

import contextlib
from datetime import datetime, timezone
import io
import json
import os
import tempfile
import unittest
from pathlib import Path
from unittest import mock

import baseline_common
import verify_thermal_stability_report as verifier


def _valid_phase(
    phase: str,
    budget_tier: str,
    pressure: str,
    headroom: float | None,
    headroom_tier: str,
    prefer_power_efficiency: bool,
    *,
    final_ema_ms: float = 12.0,
    max_ema_ms: float = 16.0,
    target_ms: float = 16.67,
    max_allowed_pacing_ratio: float | None = None,
    jank_percent: float = 2.0,
    p95_ms: float = 18.0,
    p99_ms: float = 22.0,
    gpu_sample_count: int = 8,
) -> dict:
    ratio = final_ema_ms / target_ms
    limit = (
        max_allowed_pacing_ratio
        if max_allowed_pacing_ratio is not None
        else verifier.DEFAULT_PHASE_MAX_PACING_RATIO[phase]
    )
    return {
        "phase": phase,
        "budgetTier": budget_tier,
        "emaFrameTimeMs": final_ema_ms,
        "finalEmaFrameTimeMs": final_ema_ms,
        "maxEmaFrameTimeMs": max_ema_ms,
        "targetFrameTimeMs": target_ms,
        "pacingRatio": ratio,
        "maxAllowedPacingRatio": limit,
        "pacingBudgetPassed": ratio <= limit,
        "sampleCount": 8,
        "jankPercent": jank_percent,
        "p95Ms": p95_ms,
        "p99Ms": p99_ms,
        "gpuSampleCount": gpu_sample_count,
        "thermalPressure": pressure,
        "thermalHeadroom": headroom,
        "thermalHeadroomTier": headroom_tier,
        "effectiveBatterySaver": False,
        "androidGameMode": "STANDARD",
        "preferPowerEfficiency": prefer_power_efficiency,
        "gpuOverloaded": False,
        "diagnosticsArtifact": f"thermal-stability-diagnostics-filament-{phase}.json",
        "sampledBudgetTiers": [budget_tier] * 8,
    }


def _valid_report(
    backend: str = "filament",
    oscillation_count: int = 4,
    *,
    recovery_tier: str = "FULL",
    saw_balanced_to_full: bool = True,
    provenance: str = "live_renderer",
    nominal_final_ema: float = 12.5,
    nominal_max_ema: float = 18.0,
    nominal_jank_percent: float = 2.0,
    nominal_p95_ms: float = 18.0,
    recovery_final_ema: float = 11.5,
    recovery_max_ema: float = 17.0,
    max_allowed_oscillations: int = 4,
) -> dict:
    return {
        "schemaVersion": 1,
        "suiteName": "ThermalStabilityInstrumentationTest",
        "backend": backend,
        "deviceSdkInt": 34,
        "workloadContract": baseline_common.build_report_workload_contract("teleport-churn"),
        "phases": [
            _valid_phase(
                "nominal",
                "FULL",
                "NONE",
                0.25,
                "NORMAL",
                False,
                final_ema_ms=nominal_final_ema,
                max_ema_ms=nominal_max_ema,
                target_ms=16.67,
                jank_percent=nominal_jank_percent,
                p95_ms=nominal_p95_ms,
            ),
            _valid_phase(
                "elevated",
                "BALANCED",
                "ELEVATED",
                0.82,
                "PRE_THROTTLE",
                True,
                final_ema_ms=15.0,
                max_ema_ms=22.0,
                target_ms=16.67,
                jank_percent=3.0,
                p95_ms=22.0,
            ),
            _valid_phase(
                "throttling",
                "CONSERVE",
                "THROTTLING",
                0.96,
                "THROTTLED",
                True,
                final_ema_ms=20.0,
                max_ema_ms=30.0,
                target_ms=33.33,
                jank_percent=4.0,
                p95_ms=30.0,
            ),
            _valid_phase(
                "recovery",
                recovery_tier,
                "NONE",
                0.20,
                "NORMAL",
                False,
                final_ema_ms=recovery_final_ema,
                max_ema_ms=recovery_max_ema,
                target_ms=16.67,
                jank_percent=2.0,
                p95_ms=17.0,
            ),
        ],
        "oscillationCount": oscillation_count,
        "maxAllowedOscillations": max_allowed_oscillations,
        "governorRamp": {
            "provenance": provenance,
            "tierTransitions": ["FULL", "BALANCED", "CONSERVE", "BALANCED"]
            + (["FULL"] if saw_balanced_to_full else []),
            "oscillationCount": 4 if saw_balanced_to_full else 3,
            "sawFullToBalanced": True,
            "sawBalancedToConserve": True,
            "sawConserveToBalanced": True,
            "sawBalancedToFull": saw_balanced_to_full,
            "sawPreferPowerEfficiencyTrue": True,
            "sawPreferPowerEfficiencyFalseAfterRecovery": True,
        },
        "passed": True,
    }


def _valid_asset_fetcher() -> dict:
    return {
        "ramHits": 12,
        "diskHits": 4,
        "misses": 2,
        "httpErrors": 0,
        "activeHttpRequests": 0,
        "pending": 0,
        "decodeCount": 6,
        "decodeAvgMs": 4.2,
        "decodeMaxMs": 11.5,
        "decodeLastMs": 3.1,
        "httpFetchCount": 2,
        "httpFetchAvgMs": 38.4,
        "httpFetchMaxMs": 52.0,
        "httpFetchLastMs": 24.8,
        "ramHitRate": 0.6667,
        "diskHitRate": 0.2222,
    }


def _valid_diagnostics_snapshot(include_sim_telemetry: bool = True) -> dict:
    return {
        "schemaVersion": 1,
        "regionName": "Mock Isle",
        "frameTelemetry": {
            "fps": 60,
            "targetFps": 60,
            "meanFrameMs": 16.2,
            "cpuFrameMs": 9.8,
            "gpuFrameMs": 6.4,
            "percentiles": {
                "p50Ms": 15.8,
                "p95Ms": 18.4,
                "p99Ms": 21.0,
            },
            "jankFrames": 1,
            "sampleCount": 120,
            "jankPercent": 0.83,
            "uiToSwapMs": 1.2,
            "source": "FrameMetrics",
            "phases": {
                "syncMs": 2.1,
                "avatarSkinMs": 1.4,
                "uiMs": 0.8,
                "swapMs": 1.1,
            },
            "drawLoad": {
                "drawCalls": 142,
                "triangleCount": 48200,
                "kTris": 48.2,
            },
            "memory": {
                "textureMb": 64,
                "geometryMb": 18,
                "shadowBufferMb": 8,
                "trackedGpuMb": 90,
                "nativePssMb": 180,
                "graphicsPssMb": 95,
                "totalPssMb": 320,
            },
            "gpu": {
                "meanMs": 6.4,
                "p50Ms": 6.1,
                "p95Ms": 7.9,
                "sampleCount": 120,
                "source": "GLES_TIMER_QUERY",
            },
        },
        "assetTelemetry": {
            "textures": _valid_asset_fetcher(),
            "meshes": _valid_asset_fetcher(),
            "materials": _valid_asset_fetcher(),
            "texturePreloadPending": 0,
            "ramHitRate": 0.6667,
            "diskHitRate": 0.2222,
            "overallCacheHitRate": 0.8889,
        },
        "networkTelemetry": {
            "udpInKbps": 42.5,
            "udpOutKbps": 11.2,
            "bytesIn": 102400,
            "bytesOut": 25600,
            "packetsSent": 410,
            "packetsReceived": 620,
            "packetsResent": 2,
            "packetsLost": 1,
            "packetLossRatio": 0.0024,
            "windowPacketLossRatio": 0.001,
            "windowSeconds": 10.0,
            "pingRttMs": 45,
            "eventQueuePollCount": 15,
            "eventQueueLastPollMs": 32,
            "eventQueueAvgPollMs": 28.5,
            "eventQueueMaxPollMs": 64,
        },
        "simTelemetry": (
            {
                "simFps": 45.0,
                "timeDilation": 1.0,
                "physicsFps": 45.0,
                "pingRttMs": 45,
                "packetLossRatio": 0.002,
                "activeAgents": 12,
                "activeScripts": 84,
                "updatedAtMs": 1700000000000,
                "frameTimeMs": 22.1,
                "netTimeMs": 1.2,
                "physicsTimeMs": 3.4,
                "scriptsTimeMs": 8.9,
                "agentTimeMs": 2.1,
                "imageTimeMs": 0.9,
            }
            if include_sim_telemetry
            else None
        ),
        "thermalGovernor": {
            "budgetTier": "CONSERVE",
            "emaFrameTimeMs": 22.1,
            "targetFrameTimeMs": 33.33,
            "thermalPressure": "THROTTLING",
            "thermalHeadroom": 0.96,
            "thermalHeadroomTier": "THROTTLED",
            "effectiveBatterySaver": False,
            "androidGameMode": "STANDARD",
            "preferPowerEfficiency": True,
            "gpuOverloaded": False,
        },
    }


class VerifyThermalStabilityReportTest(unittest.TestCase):
    def test_valid_reports_and_diagnostics_snapshots_pass(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            (root / "thermal-stability-report-filament.json").write_text(
                json.dumps(_valid_report("filament", recovery_tier="FULL", saw_balanced_to_full=True)),
                encoding="utf-8",
            )
            (root / "thermal-stability-report-gles.json").write_text(
                json.dumps(_valid_report("gles", recovery_tier="FULL", saw_balanced_to_full=True)),
                encoding="utf-8",
            )
            (root / "thermal-stability-diagnostics-filament-throttling.json").write_text(
                json.dumps(_valid_diagnostics_snapshot()),
                encoding="utf-8",
            )

            summaries, diag_count, errors = verifier.verify_directory(str(root))
            self.assertEqual(errors, [])
            self.assertEqual(len(summaries), 2)
            self.assertEqual(diag_count, 1)
            self.assertTrue(all(s["passed"] for s in summaries))

            md = verifier.render_markdown_summary("Thermal Report", summaries, diag_count, errors)
            self.assertIn("`filament`", md)
            self.assertIn("`gles`", md)
            self.assertIn("`live_renderer`", md)

    def test_oscillation_limit_breach_fails(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            report = _valid_report("filament", oscillation_count=12)
            (root / "thermal-stability-report-filament.json").write_text(
                json.dumps(report),
                encoding="utf-8",
            )

            _, _, errors = verifier.verify_directory(str(root))
            self.assertTrue(any("exceeds maxAllowedOscillations" in e for e in errors), errors)

    def test_recovery_stuck_in_conserve_fails(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            report = _valid_report("filament", recovery_tier="CONSERVE")
            (root / "thermal-stability-report-filament.json").write_text(
                json.dumps(report),
                encoding="utf-8",
            )

            _, _, errors = verifier.verify_directory(str(root))
            self.assertTrue(any("recovery phase expected live step-up" in e for e in errors), errors)

    def test_synthetic_provenance_fails(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            report = _valid_report("filament", provenance="deterministic_bridge")
            (root / "thermal-stability-report-filament.json").write_text(
                json.dumps(report),
                encoding="utf-8",
            )

            _, _, errors = verifier.verify_directory(str(root))
            self.assertTrue(any("governorRamp.provenance" in e for e in errors), errors)

    def test_pacing_ratio_budget_breach_fails(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            report = _valid_report("gles", recovery_final_ema=25.0, recovery_max_ema=28.0)
            (root / "thermal-stability-report-gles.json").write_text(
                json.dumps(report),
                encoding="utf-8",
            )

            _, _, errors = verifier.verify_directory(str(root))
            self.assertTrue(any("exceeds maxPacingRatio" in e for e in errors), errors)

    def test_missing_thermal_governor_field_in_diagnostics_fails(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            (root / "thermal-stability-report-filament.json").write_text(
                json.dumps(_valid_report("filament")),
                encoding="utf-8",
            )
            broken = _valid_diagnostics_snapshot()
            del broken["thermalGovernor"]["preferPowerEfficiency"]
            (root / "thermal-stability-diagnostics-filament-throttling.json").write_text(
                json.dumps(broken),
                encoding="utf-8",
            )

            _, _, errors = verifier.verify_directory(str(root))
            self.assertTrue(any("preferPowerEfficiency" in e for e in errors), errors)

    def test_missing_reports_fails_unless_allow_missing(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            _, _, errors = verifier.verify_directory(tmp, require_reports=True)
            self.assertTrue(errors)
            _, _, allowed_errors = verifier.verify_directory(tmp, require_reports=False)
            self.assertEqual(allowed_errors, [])

    def test_diagnostics_snapshot_null_sim_telemetry_passes(self) -> None:
        errors = verifier.validate_diagnostics_snapshot(
            _valid_diagnostics_snapshot(include_sim_telemetry=False),
            "offline.json",
        )
        self.assertEqual(errors, [])

    def test_diagnostics_snapshot_rejects_missing_or_malformed_sections(self) -> None:
        bad_schema = _valid_diagnostics_snapshot()
        bad_schema["schemaVersion"] = 2
        self.assertTrue(
            any("schemaVersion" in e for e in verifier.validate_diagnostics_snapshot(bad_schema, "bad_schema.json"))
        )

        missing_memory = _valid_diagnostics_snapshot()
        del missing_memory["frameTelemetry"]["memory"]
        self.assertTrue(
            any("memory" in e for e in verifier.validate_diagnostics_snapshot(missing_memory, "no_mem.json"))
        )

        missing_http = _valid_diagnostics_snapshot()
        del missing_http["assetTelemetry"]["textures"]["httpFetchAvgMs"]
        self.assertTrue(
            any("httpFetchAvgMs" in e for e in verifier.validate_diagnostics_snapshot(missing_http, "no_http.json"))
        )

        missing_net = _valid_diagnostics_snapshot()
        del missing_net["networkTelemetry"]
        self.assertTrue(
            any("networkTelemetry" in e for e in verifier.validate_diagnostics_snapshot(missing_net, "no_net.json"))
        )

        missing_sim_key = _valid_diagnostics_snapshot()
        del missing_sim_key["simTelemetry"]
        self.assertTrue(
            any("simTelemetry" in e for e in verifier.validate_diagnostics_snapshot(missing_sim_key, "no_sim.json"))
        )

        bad_sim_time = _valid_diagnostics_snapshot()
        bad_sim_time["simTelemetry"]["scriptsTimeMs"] = -1.0
        self.assertTrue(
            any("scriptsTimeMs" in e for e in verifier.validate_diagnostics_snapshot(bad_sim_time, "bad_sim.json"))
        )

    def test_committed_baseline_passes_validate_baseline_cli(self) -> None:
        baseline_path = os.path.join(os.path.dirname(__file__), "thermal_stability_baseline.json")
        self.assertTrue(os.path.isfile(baseline_path), f"Missing baseline: {baseline_path}")
        rc = verifier.main(["--validate-baseline", baseline_path])
        self.assertEqual(rc, 0)
        baseline = verifier.load_baseline(baseline_path)
        assert baseline is not None
        provenance = baseline.get("provenance")
        self.assertIsInstance(provenance, dict)
        assert isinstance(provenance, dict)
        self.assertEqual(provenance.get("deviceProfile"), "pixel6Api34Atd")
        self.assertEqual(provenance.get("gpuMode"), "swiftshader_indirect")
        self.assertTrue(provenance.get("commitSha"))
        self.assertTrue(str(provenance.get("timestampUtc", "")).endswith("Z"))

    def test_baseline_max_pacing_ratio_precedence_for_swiftshader_reports(self) -> None:
        baseline_path = os.path.join(os.path.dirname(__file__), "thermal_stability_baseline.json")
        baseline = verifier.load_baseline(baseline_path)
        assert baseline is not None

        def _swiftshader_report(
            backend: str,
            *,
            nominal_final_ema: float,
            nominal_max_ema: float,
            nominal_target_ms: float,
            nominal_limit: float = 2.60,
            nominal_jank_percent: float = 25.0,
            nominal_p95_ms: float = 120.0,
            recovery_final_ema: float = 70.0,
            recovery_max_ema: float = 120.0,
            recovery_target_ms: float = 41.67,
            recovery_limit: float = 2.25,
            recovery_tier: str = "FULL",
            saw_balanced_to_full: bool = True,
            provenance: str = "live_renderer",
            oscillation_count: int = 4,
        ) -> dict:
            return {
                "schemaVersion": 1,
                "suiteName": "ThermalStabilityInstrumentationTest",
                "backend": backend,
                "deviceSdkInt": 34,
                "executionProfile": "software_emulator",
                "isSoftwareEmulator": True,
                "workloadContract": baseline_common.build_report_workload_contract("teleport-churn"),
                "phases": [
                    _valid_phase(
                        "nominal",
                        "FULL",
                        "NONE",
                        0.25,
                        "NORMAL",
                        False,
                        final_ema_ms=nominal_final_ema,
                        max_ema_ms=nominal_max_ema,
                        target_ms=nominal_target_ms,
                        max_allowed_pacing_ratio=nominal_limit,
                        jank_percent=nominal_jank_percent,
                        p95_ms=nominal_p95_ms,
                    ),
                    _valid_phase(
                        "elevated",
                        "BALANCED",
                        "ELEVATED",
                        0.82,
                        "PRE_THROTTLE",
                        True,
                        final_ema_ms=95.0,
                        max_ema_ms=145.0,
                        target_ms=41.67,
                        max_allowed_pacing_ratio=2.75,
                        jank_percent=30.0,
                        p95_ms=145.0,
                    ),
                    _valid_phase(
                        "throttling",
                        "CONSERVE",
                        "THROTTLING",
                        0.96,
                        "THROTTLED",
                        True,
                        final_ema_ms=105.0,
                        max_ema_ms=155.0,
                        target_ms=50.0,
                        max_allowed_pacing_ratio=2.25,
                        jank_percent=35.0,
                        p95_ms=155.0,
                    ),
                    _valid_phase(
                        "recovery",
                        recovery_tier,
                        "NONE",
                        0.20,
                        "NORMAL",
                        False,
                        final_ema_ms=recovery_final_ema,
                        max_ema_ms=recovery_max_ema,
                        target_ms=recovery_target_ms,
                        max_allowed_pacing_ratio=recovery_limit,
                        jank_percent=25.0,
                        p95_ms=120.0,
                    ),
                ],
                "oscillationCount": oscillation_count,
                "maxAllowedOscillations": 4,
                "governorRamp": {
                    "provenance": provenance,
                    "tierTransitions": ["FULL", "BALANCED", "CONSERVE", "BALANCED", "FULL"],
                    "oscillationCount": oscillation_count,
                    "sawFullToBalanced": True,
                    "sawBalancedToConserve": True,
                    "sawConserveToBalanced": True,
                    "sawBalancedToFull": saw_balanced_to_full,
                    "sawPreferPowerEfficiencyTrue": True,
                    "sawPreferPowerEfficiencyFalseAfterRecovery": True,
                },
                "passed": True,
            }

        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            # Observed SwiftShader ratios from CI run 50874736856:
            # filament nominal ratio = 75.74 / 41.67 = 1.82 (> default 1.50, <= baseline 2.60)
            # gles nominal ratio = 72.75 / 33.33 = 2.18 (> default 1.50, <= baseline 2.60)
            (root / "thermal-stability-report-filament.json").write_text(
                json.dumps(
                    _swiftshader_report(
                        "filament",
                        nominal_final_ema=75.74,
                        nominal_max_ema=75.74,
                        nominal_target_ms=41.67,
                    )
                ),
                encoding="utf-8",
            )
            (root / "thermal-stability-report-gles.json").write_text(
                json.dumps(
                    _swiftshader_report(
                        "gles",
                        nominal_final_ema=72.75,
                        nominal_max_ema=130.50,
                        nominal_target_ms=33.33,
                    )
                ),
                encoding="utf-8",
            )
            (root / "thermal-stability-diagnostics-filament-throttling.json").write_text(
                json.dumps(_valid_diagnostics_snapshot()),
                encoding="utf-8",
            )

            # With calibrated SwiftShader baseline: passes cleanly with no errors or warnings.
            summaries, _, errors, warnings, _ = verifier.verify_directory_with_baseline(
                str(root),
                baseline=baseline,
            )
            self.assertEqual(errors, [])
            self.assertEqual(warnings, [])
            self.assertEqual(len(summaries), 2)
            self.assertTrue(all(s["passed"] for s in summaries))

            # Without baseline: falls back to strict hardware DEFAULT_PHASE_MAX_PACING_RATIO (1.50) and fails.
            _, _, no_baseline_errors = verifier.verify_directory(str(root), baseline=None)
            self.assertTrue(
                any("exceeds maxPacingRatio 1.50" in e for e in no_baseline_errors),
                no_baseline_errors,
            )

            # Exceeding baseline maxPacingRatio (e.g. 95 / 33.33 = 2.85 > 2.60) still fails even with baseline.
            (root / "thermal-stability-report-gles.json").write_text(
                json.dumps(
                    _swiftshader_report(
                        "gles",
                        nominal_final_ema=95.0,
                        nominal_max_ema=150.0,
                        nominal_target_ms=33.33,
                        nominal_limit=4.0,
                    )
                ),
                encoding="utf-8",
            )
            _, _, ratio_breach_errors, _, _ = verifier.verify_directory_with_baseline(
                str(root),
                baseline=baseline,
            )
            self.assertTrue(
                any("exceeds maxPacingRatio 2.60" in e for e in ratio_breach_errors),
                ratio_breach_errors,
            )

            # Stricter report limit (e.g. physical device 1.50) is still enforced even with emulator baseline.
            (root / "thermal-stability-report-gles.json").write_text(
                json.dumps(
                    _swiftshader_report(
                        "gles",
                        nominal_final_ema=60.0,
                        nominal_max_ema=80.0,
                        nominal_target_ms=33.33,
                        nominal_limit=1.50,
                    )
                ),
                encoding="utf-8",
            )
            _, _, stricter_report_errors, _, _ = verifier.verify_directory_with_baseline(
                str(root),
                baseline=baseline,
            )
            self.assertTrue(
                any("exceeds maxPacingRatio 1.50" in e for e in stricter_report_errors),
                stricter_report_errors,
            )

            # Strict governor checks (recovery tier, synthetic provenance, oscillation limit) still fail with baseline.
            (root / "thermal-stability-report-gles.json").write_text(
                json.dumps(
                    _swiftshader_report(
                        "gles",
                        nominal_final_ema=72.75,
                        nominal_max_ema=130.50,
                        nominal_target_ms=33.33,
                        recovery_tier="CONSERVE",
                        provenance="deterministic_bridge",
                        oscillation_count=10,
                    )
                ),
                encoding="utf-8",
            )
            _, _, strict_gov_errors, _, _ = verifier.verify_directory_with_baseline(
                str(root),
                baseline=baseline,
            )
            self.assertTrue(any("recovery phase expected live step-up" in e for e in strict_gov_errors), strict_gov_errors)
            self.assertTrue(any("governorRamp.provenance" in e for e in strict_gov_errors), strict_gov_errors)
            self.assertTrue(any("exceeds maxAllowedOscillations" in e for e in strict_gov_errors), strict_gov_errors)

    def test_baseline_soft_warning_and_hard_failure_gating(self) -> None:
        baseline_path = os.path.join(os.path.dirname(__file__), "thermal_stability_baseline.json")
        baseline = verifier.load_baseline(baseline_path)
        self.assertIsNotNone(baseline)
        assert baseline is not None

        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            # Soft regression against calibrated SwiftShader baseline (filament nominal = 80.0ms,
            # soft=20%, hard=30%, minDeltaAbs=5.0ms): 100.0ms is +25.0% and ratio=100/41.67=2.40 <= 2.60.
            soft_report = _valid_report("filament")
            soft_report["phases"][0] = _valid_phase(
                "nominal",
                "FULL",
                "NONE",
                0.25,
                "NORMAL",
                False,
                final_ema_ms=100.0,
                max_ema_ms=140.0,
                target_ms=41.67,
                max_allowed_pacing_ratio=2.60,
                jank_percent=25.0,
                p95_ms=120.0,
            )
            (root / "thermal-stability-report-filament.json").write_text(
                json.dumps(soft_report),
                encoding="utf-8",
            )
            (root / "thermal-stability-report-gles.json").write_text(
                json.dumps(_valid_report("gles")),
                encoding="utf-8",
            )
            (root / "thermal-stability-diagnostics-filament-throttling.json").write_text(
                json.dumps(_valid_diagnostics_snapshot()),
                encoding="utf-8",
            )
            _, _, errors, warnings, _ = verifier.verify_directory_with_baseline(
                str(root),
                baseline=baseline,
            )
            self.assertEqual(errors, [])
            self.assertTrue(any("Soft thermal pacing regression" in w for w in warnings), warnings)

            # Hard regression: 106.0ms is +32.5% (>=30%), delta=26.0ms (>=5.0ms), ratio=106/41.67=2.54 <= 2.60.
            hard_report = _valid_report("filament")
            hard_report["phases"][0] = _valid_phase(
                "nominal",
                "FULL",
                "NONE",
                0.25,
                "NORMAL",
                False,
                final_ema_ms=106.0,
                max_ema_ms=140.0,
                target_ms=41.67,
                max_allowed_pacing_ratio=2.60,
                jank_percent=25.0,
                p95_ms=120.0,
            )
            (root / "thermal-stability-report-filament.json").write_text(
                json.dumps(hard_report),
                encoding="utf-8",
            )
            _, _, hard_errors, _, _ = verifier.verify_directory_with_baseline(
                str(root),
                baseline=baseline,
            )
            self.assertTrue(any("Hard thermal pacing regression" in e for e in hard_errors), hard_errors)

    def test_baseline_noise_floor_ignores_small_delta(self) -> None:
        baseline_path = os.path.join(os.path.dirname(__file__), "thermal_stability_baseline.json")
        baseline = verifier.load_baseline(baseline_path)
        assert baseline is not None
        # Small delta below effective noise floor (1.5ms < min(5.0, 20.0 * 0.1) = 2.0ms) is ignored.
        baseline["backends"]["filament"]["phases"]["nominal"] = {
            "finalEmaFrameTimeMs": 20.0,
            "maxEmaFrameTimeMs": 24.0,
            "pacingRatio": 1.25,
            "maxPacingRatio": 1.5,
            "jankPercent": 2.0,
            "p95Ms": 18.0,
        }
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            report = _valid_report("filament", nominal_final_ema=21.5, nominal_max_ema=24.0)
            (root / "thermal-stability-report-filament.json").write_text(
                json.dumps(report),
                encoding="utf-8",
            )
            (root / "thermal-stability-report-gles.json").write_text(
                json.dumps(_valid_report("gles")),
                encoding="utf-8",
            )
            (root / "thermal-stability-diagnostics-filament-throttling.json").write_text(
                json.dumps(_valid_diagnostics_snapshot()),
                encoding="utf-8",
            )
            _, _, errors, warnings, _ = verifier.verify_directory_with_baseline(
                str(root),
                baseline=baseline,
            )
            self.assertEqual(errors, [])
            self.assertEqual(warnings, [])

            # Relative cap prevents a +50% regression on a small 8.0ms baseline (delta=4.0ms)
            # from being masked by raw minDeltaAbs=5.0ms.
            small_base = json.loads(json.dumps(baseline))
            small_base["backends"]["filament"]["phases"]["nominal"] = {
                "finalEmaFrameTimeMs": 8.0,
                "maxEmaFrameTimeMs": 22.0,
                "pacingRatio": 0.65,
                "maxPacingRatio": 1.5,
                "jankPercent": 2.0,
                "p95Ms": 18.0,
            }
            (root / "thermal-stability-report-filament.json").write_text(
                json.dumps(_valid_report("filament", nominal_final_ema=12.0, nominal_max_ema=18.0)),
                encoding="utf-8",
            )
            _, _, capped_errors, _, _ = verifier.verify_directory_with_baseline(
                str(root),
                baseline=small_base,
            )
            self.assertTrue(
                any("metric=finalEmaFrameTimeMs" in e and "Hard thermal pacing regression" in e for e in capped_errors),
                capped_errors,
            )

    def test_baseline_provenance_validation_and_preservation(self) -> None:
        baseline_path = os.path.join(os.path.dirname(__file__), "thermal_stability_baseline.json")
        baseline = verifier.load_baseline(baseline_path)
        assert baseline is not None

        bad_provenance = json.loads(json.dumps(baseline))
        bad_provenance["provenance"] = "pixel6Api34Atd"
        with self.assertRaises(ValueError):
            verifier.validate_baseline_document(bad_provenance, source="bad_prov.json")

        empty_gpu_mode = json.loads(json.dumps(baseline))
        empty_gpu_mode["provenance"]["gpuMode"] = "   "
        with self.assertRaises(ValueError):
            verifier.validate_baseline_document(empty_gpu_mode, source="empty_gpu.json")

        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            (root / "thermal-stability-report-filament.json").write_text(
                json.dumps(_valid_report("filament")),
                encoding="utf-8",
            )
            (root / "thermal-stability-report-gles.json").write_text(
                json.dumps(_valid_report("gles")),
                encoding="utf-8",
            )
            (root / "thermal-stability-diagnostics-filament-throttling.json").write_text(
                json.dumps(_valid_diagnostics_snapshot()),
                encoding="utf-8",
            )
            out_path = root / "refreshed_baseline.json"
            rc = verifier.main([
                "--results-dir",
                str(root),
                "--baseline",
                baseline_path,
                "--write-baseline",
                str(out_path),
            ])
            self.assertEqual(rc, 0)
            self.assertEqual(verifier.main(["--validate-baseline", str(out_path)]), 0)
            parsed = json.loads(out_path.read_text(encoding="utf-8"))
            self.assertEqual(parsed["provenance"]["deviceProfile"], baseline["provenance"]["deviceProfile"])
            self.assertEqual(parsed["provenance"]["gpuMode"], baseline["provenance"]["gpuMode"])
            self.assertTrue(parsed["provenance"]["timestampUtc"].endswith("Z"))

    def test_write_baseline_produces_valid_baseline_document(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            (root / "thermal-stability-report-filament.json").write_text(
                json.dumps(_valid_report("filament")),
                encoding="utf-8",
            )
            (root / "thermal-stability-report-gles.json").write_text(
                json.dumps(_valid_report("gles")),
                encoding="utf-8",
            )
            (root / "thermal-stability-diagnostics-filament-throttling.json").write_text(
                json.dumps(_valid_diagnostics_snapshot()),
                encoding="utf-8",
            )
            out_path = root / "generated_baseline.json"
            rc = verifier.main([
                "--results-dir",
                str(root),
                "--write-baseline",
                str(out_path),
                "--provenance-commit-sha",
                "abcdef0123456789abcdef0123456789abcdef01",
            ])
            self.assertEqual(rc, 0)
            self.assertTrue(out_path.is_file())
            self.assertEqual(verifier.main(["--validate-baseline", str(out_path)]), 0)
            parsed = json.loads(out_path.read_text(encoding="utf-8"))
            self.assertEqual(set(parsed["backends"].keys()), {"filament", "gles"})
            self.assertIn("provenance", parsed)
            self.assertEqual(parsed["provenance"]["deviceProfile"], verifier.DEFAULT_DEVICE_PROFILE)
            self.assertEqual(parsed["provenance"]["gpuMode"], verifier.DEFAULT_GPU_MODE)

    def test_validate_baseline_rejects_missing_or_invalid_provenance(self) -> None:
        baseline_path = os.path.join(os.path.dirname(__file__), "thermal_stability_baseline.json")
        valid_doc = json.loads(Path(baseline_path).read_text(encoding="utf-8"))

        no_provenance = dict(valid_doc)
        del no_provenance["provenance"]
        with self.assertRaisesRegex(ValueError, "provenance"):
            verifier.validate_baseline_document(no_provenance)

        for field in ("commitSha", "timestampUtc", "deviceProfile", "gpuMode"):
            with self.subTest(missing_field=field):
                broken = json.loads(json.dumps(valid_doc))
                broken["provenance"][field] = "   "
                with self.assertRaisesRegex(ValueError, field):
                    verifier.validate_baseline_document(broken)

        non_utc = json.loads(json.dumps(valid_doc))
        non_utc["provenance"]["timestampUtc"] = "2026-12-21T19:38:16-05:00"
        with self.assertRaisesRegex(ValueError, "timestampUtc"):
            verifier.validate_baseline_document(non_utc)

        bad_iso = json.loads(json.dumps(valid_doc))
        bad_iso["provenance"]["timestampUtc"] = "not-a-timestampZ"
        with self.assertRaisesRegex(ValueError, "timestampUtc"):
            verifier.validate_baseline_document(bad_iso)

    def test_write_baseline_records_explicit_provenance_flags(self) -> None:
        # Explicit flags only: scrub the CI env fallback (GITHUB_WORKFLOW /
        # GITHUB_RUN_ID) so provenance carries exactly the flag values.
        saved_env = {
            key: os.environ.pop(key)
            for key in ("GITHUB_WORKFLOW", "GITHUB_RUN_ID")
            if key in os.environ
        }
        self.addCleanup(os.environ.update, saved_env)
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            (root / "thermal-stability-report-filament.json").write_text(
                json.dumps(_valid_report("filament")),
                encoding="utf-8",
            )
            (root / "thermal-stability-diagnostics-filament-throttling.json").write_text(
                json.dumps(_valid_diagnostics_snapshot()),
                encoding="utf-8",
            )
            out_path = root / "candidate_baseline.json"
            args = [
                "--results-dir",
                str(root),
                "--write-baseline",
                str(out_path),
                "--provenance-commit-sha",
                "abcdef0123456789abcdef0123456789abcdef01",
                "--provenance-timestamp-utc",
                "2026-12-21T20:00:00Z",
                "--provenance-device-profile",
                "pixel6Api34Atd",
                "--provenance-gpu-mode",
                "swiftshader_indirect",
            ]
            # Isolate optional CI provenance, and independently exercise its real fallback.
            for workflow, run_id in (("", ""), ("Thermal Test CI", "123456789")):
                with self.subTest(workflow=workflow), mock.patch.dict(
                    os.environ, {"GITHUB_WORKFLOW": workflow, "GITHUB_RUN_ID": run_id}
                ):
                    rc = verifier.main(args)
                    self.assertEqual(rc, 0)
                    self.assertEqual(verifier.main(["--validate-baseline", str(out_path)]), 0)
                    parsed = json.loads(out_path.read_text(encoding="utf-8"))
                    expected = {
                        "commitSha": "abcdef0123456789abcdef0123456789abcdef01",
                        "timestampUtc": "2026-12-21T20:00:00Z",
                        "deviceProfile": "pixel6Api34Atd",
                        "gpuMode": "swiftshader_indirect",
                    }
                    if workflow:
                        expected["workflow"] = workflow
                        expected["runId"] = run_id
                    self.assertEqual(parsed["provenance"], expected)

    def test_no_fail_on_regression_exits_zero_on_hard_regression_and_writes_candidate(self) -> None:
        baseline_path = os.path.join(os.path.dirname(__file__), "thermal_stability_baseline.json")
        baseline = verifier.load_baseline(baseline_path)
        assert baseline is not None
        baseline["backends"]["filament"]["phases"]["nominal"] = {
            "finalEmaFrameTimeMs": 14.0,
            "maxEmaFrameTimeMs": 22.0,
            "pacingRatio": 0.84,
            "maxPacingRatio": 1.5,
            "jankPercent": 2.0,
            "p95Ms": 18.0,
        }

        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            tight_baseline_path = root / "baseline.json"
            tight_baseline_path.write_text(json.dumps(baseline), encoding="utf-8")

            # Hard regression: 22.0ms vs 14.0ms (+57.1%, >= 50% hard threshold), ratio 1.32 <= 1.50.
            hard_report = _valid_report("filament", nominal_final_ema=22.0, nominal_max_ema=24.0)
            (root / "thermal-stability-report-filament.json").write_text(
                json.dumps(hard_report),
                encoding="utf-8",
            )
            (root / "thermal-stability-report-gles.json").write_text(
                json.dumps(_valid_report("gles")),
                encoding="utf-8",
            )
            (root / "thermal-stability-diagnostics-filament-throttling.json").write_text(
                json.dumps(_valid_diagnostics_snapshot()),
                encoding="utf-8",
            )
            out_path = root / "candidate.json"

            # Without --no-fail-on-regression, CLI must exit 1.
            strict_out, strict_err = io.StringIO(), io.StringIO()
            with contextlib.redirect_stdout(strict_out), contextlib.redirect_stderr(strict_err):
                rc_strict = verifier.main([
                    "--results-dir",
                    str(root),
                    "--baseline",
                    str(tight_baseline_path),
                ])
            self.assertEqual(rc_strict, 1)
            self.assertIn("::error::Hard thermal pacing regression", strict_err.getvalue())

            # With --no-fail-on-regression, CLI exits 0 and writes a validated candidate baseline.
            relaxed_out, relaxed_err = io.StringIO(), io.StringIO()
            with contextlib.redirect_stdout(relaxed_out), contextlib.redirect_stderr(relaxed_err):
                rc_relaxed = verifier.main([
                    "--results-dir",
                    str(root),
                    "--baseline",
                    str(tight_baseline_path),
                    "--write-baseline",
                    str(out_path),
                    "--provenance-commit-sha",
                    "1234567890abcdef1234567890abcdef12345678",
                    "--provenance-timestamp-utc",
                    "2026-12-21T21:00:00Z",
                    "--no-fail-on-regression",
                ])
            self.assertEqual(rc_relaxed, 0)
            self.assertIn("::warning::Hard thermal pacing regression", relaxed_err.getvalue())
            self.assertNotIn("::error::", relaxed_err.getvalue())
            self.assertTrue(out_path.is_file())
            validate_out, validate_err = io.StringIO(), io.StringIO()
            with contextlib.redirect_stdout(validate_out), contextlib.redirect_stderr(validate_err):
                rc_validate = verifier.main(["--validate-baseline", str(out_path)])
            self.assertEqual(rc_validate, 0)
            self.assertEqual(validate_err.getvalue(), "")
            parsed = json.loads(out_path.read_text(encoding="utf-8"))
            self.assertEqual(parsed["provenance"]["commitSha"], "1234567890abcdef1234567890abcdef12345678")
            self.assertEqual(parsed["backends"]["filament"]["phases"]["nominal"]["finalEmaFrameTimeMs"], 22.0)

    def test_no_fail_on_regression_still_fails_on_oscillation_schema_and_parse_errors(self) -> None:
        baseline_path = os.path.join(os.path.dirname(__file__), "thermal_stability_baseline.json")

        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            # Oscillation breach must still fail under --no-fail-on-regression.
            osc_dir = root / "osc"
            osc_dir.mkdir()
            (osc_dir / "thermal-stability-report-filament.json").write_text(
                json.dumps(_valid_report("filament", oscillation_count=12)),
                encoding="utf-8",
            )
            osc_out, osc_err = io.StringIO(), io.StringIO()
            with contextlib.redirect_stdout(osc_out), contextlib.redirect_stderr(osc_err):
                rc_osc = verifier.main([
                    "--results-dir",
                    str(osc_dir),
                    "--baseline",
                    baseline_path,
                    "--no-fail-on-regression",
                ])
            self.assertEqual(rc_osc, 1)
            self.assertIn("::error::", osc_err.getvalue())
            self.assertIn("oscillationCount 12 exceeds maxAllowedOscillations", osc_err.getvalue())

            # Invalid SceneDiagnostics snapshot must still fail under --no-fail-on-regression.
            diag_dir = root / "diag"
            diag_dir.mkdir()
            (diag_dir / "thermal-stability-report-filament.json").write_text(
                json.dumps(_valid_report("filament")),
                encoding="utf-8",
            )
            broken_diag = _valid_diagnostics_snapshot()
            del broken_diag["thermalGovernor"]["budgetTier"]
            (diag_dir / "thermal-stability-diagnostics-filament-throttling.json").write_text(
                json.dumps(broken_diag),
                encoding="utf-8",
            )
            diag_out, diag_err = io.StringIO(), io.StringIO()
            with contextlib.redirect_stdout(diag_out), contextlib.redirect_stderr(diag_err):
                rc_diag = verifier.main([
                    "--results-dir",
                    str(diag_dir),
                    "--baseline",
                    baseline_path,
                    "--no-fail-on-regression",
                ])
            self.assertEqual(rc_diag, 1)
            self.assertIn("::error::", diag_err.getvalue())
            self.assertIn("missing required field 'budgetTier'", diag_err.getvalue())
            self.assertIn("invalid budgetTier", diag_err.getvalue())

            # Malformed JSON must still fail under --no-fail-on-regression.
            bad_json_dir = root / "bad_json"
            bad_json_dir.mkdir()
            (bad_json_dir / "thermal-stability-report-filament.json").write_text("{not-json", encoding="utf-8")
            bad_json_out, bad_json_err = io.StringIO(), io.StringIO()
            with contextlib.redirect_stdout(bad_json_out), contextlib.redirect_stderr(bad_json_err):
                rc_bad_json = verifier.main([
                    "--results-dir",
                    str(bad_json_dir),
                    "--baseline",
                    baseline_path,
                    "--no-fail-on-regression",
                ])
            self.assertEqual(rc_bad_json, 1)
            self.assertIn("::error::", bad_json_err.getvalue())
            self.assertIn("failed to parse JSON", bad_json_err.getvalue())

    def test_load_baseline_and_cli_reject_duplicate_json_keys(self) -> None:
        dup_json = """
        {
          "schemaVersion": 1,
          "provenance": {
            "commitSha": "25c1f4ddf9ed6700557d7abf6aa10fec586e92cb",
            "timestampUtc": "2026-12-21T16:53:07Z",
            "deviceProfile": "pixel6Api34Atd",
            "gpuMode": "swiftshader_indirect"
          },
          "defaults": {
            "softThresholdPct": 20.0,
            "hardThresholdPct": 50.0,
            "minDeltaAbsMs": 3.0
          },
          "backends": {
            "filament": {
              "nominal": {"finalEmaFrameTimeMs": 12.0, "maxEmaFrameTimeMs": 18.0, "maxPacingRatio": 2.0}
            },
            "filament": {
              "nominal": {"finalEmaFrameTimeMs": 15.0, "maxEmaFrameTimeMs": 20.0, "maxPacingRatio": 2.0}
            }
          }
        }
        """
        with tempfile.TemporaryDirectory() as tmp:
            bad_path = Path(tmp) / "dup_thermal_baseline.json"
            bad_path.write_text(dup_json, encoding="utf-8")
            with self.assertRaises(ValueError) as ctx:
                verifier.load_baseline(str(bad_path))
            self.assertIn("Duplicate JSON key", str(ctx.exception))
            self.assertEqual(verifier.main(["--validate-baseline", str(bad_path)]), 1)

    def test_saw_balanced_to_full_false_fails_validation(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            report = _valid_report("filament", recovery_tier="BALANCED", saw_balanced_to_full=False)
            (root / "thermal-stability-report-filament.json").write_text(
                json.dumps(report),
                encoding="utf-8",
            )
            _, _, errors = verifier.verify_directory(str(root))
            self.assertTrue(
                any("governorRamp.sawBalancedToFull is False, expected True" in e for e in errors),
                errors,
            )

    def test_oscillation_above_four_fails_even_if_report_limit_is_eight(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            report = _valid_report("filament", oscillation_count=5, max_allowed_oscillations=8)
            (root / "thermal-stability-report-filament.json").write_text(
                json.dumps(report),
                encoding="utf-8",
            )
            _, _, errors = verifier.verify_directory(str(root))
            self.assertTrue(
                any("oscillationCount 5 exceeds maxAllowedOscillations 4" in e for e in errors),
                errors,
            )

    def test_pacing_ratio_jank_percent_and_p95_baseline_gating(self) -> None:
        baseline_path = os.path.join(os.path.dirname(__file__), "thermal_stability_baseline.json")
        baseline = verifier.load_baseline(baseline_path)
        assert baseline is not None
        self.assertEqual(baseline["defaults"]["hardThresholdPct"], 30.0)

        # Configure tight nominal targets so each metric can be regressed independently without breaching maxPacingRatio.
        baseline["backends"]["filament"]["phases"]["nominal"] = {
            "finalEmaFrameTimeMs": 80.0,
            "maxEmaFrameTimeMs": 140.0,
            "pacingRatio": 1.0,
            "maxPacingRatio": 2.6,
            "jankPercent": 20.0,
            "p95Ms": 100.0,
        }

        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)

            # 1) pacingRatio hard regression: actual=1.40x vs baseline=1.00x (+40.0%, >= 30%, delta=0.40 >= 0.20)
            #    while finalEmaFrameTimeMs (70.0ms) and maxEmaFrameTimeMs (100.0ms) remain below baseline.
            pacing_report = _valid_report("filament")
            pacing_report["phases"][0] = _valid_phase(
                "nominal",
                "FULL",
                "NONE",
                0.25,
                "NORMAL",
                False,
                final_ema_ms=70.0,
                max_ema_ms=100.0,
                target_ms=50.0,
                max_allowed_pacing_ratio=2.6,
                jank_percent=20.0,
                p95_ms=100.0,
            )
            (root / "thermal-stability-report-filament.json").write_text(
                json.dumps(pacing_report),
                encoding="utf-8",
            )
            (root / "thermal-stability-report-gles.json").write_text(
                json.dumps(_valid_report("gles")),
                encoding="utf-8",
            )
            (root / "thermal-stability-diagnostics-filament-throttling.json").write_text(
                json.dumps(_valid_diagnostics_snapshot()),
                encoding="utf-8",
            )
            summaries, diag_count, errors, warnings, comparison = verifier.verify_directory_with_baseline(
                str(root),
                baseline=baseline,
            )
            self.assertTrue(
                any("metric=pacingRatio" in e and "Hard thermal pacing regression" in e for e in errors),
                errors,
            )
            md = verifier.render_markdown_summary(
                "Thermal Report",
                summaries,
                diag_count,
                errors,
                warnings=warnings,
                comparison=comparison,
            )
            self.assertIn("`pacingRatio`", md)
            self.assertIn("1.40x", md)

            # 2) jankPercent hard regression: actual=30.0% vs baseline=20.0% (+50.0%, delta=10.0 >= 5.0)
            jank_report = _valid_report("filament")
            jank_report["phases"][0] = _valid_phase(
                "nominal",
                "FULL",
                "NONE",
                0.25,
                "NORMAL",
                False,
                final_ema_ms=50.0,
                max_ema_ms=100.0,
                target_ms=50.0,
                max_allowed_pacing_ratio=2.6,
                jank_percent=30.0,
                p95_ms=100.0,
            )
            (root / "thermal-stability-report-filament.json").write_text(
                json.dumps(jank_report),
                encoding="utf-8",
            )
            summaries, diag_count, jank_errors, jank_warnings, jank_comp = verifier.verify_directory_with_baseline(
                str(root),
                baseline=baseline,
            )
            self.assertTrue(
                any("metric=jankPercent" in e and "Hard thermal pacing regression" in e for e in jank_errors),
                jank_errors,
            )
            jank_md = verifier.render_markdown_summary(
                "Thermal Report",
                summaries,
                diag_count,
                jank_errors,
                warnings=jank_warnings,
                comparison=jank_comp,
            )
            self.assertIn("`jankPercent`", jank_md)
            self.assertIn("30.00%", jank_md)

            # 3) p95Ms hard regression: actual=140.0ms vs baseline=100.0ms (+40.0%, delta=40.0 >= 10.0)
            p95_report = _valid_report("filament")
            p95_report["phases"][0] = _valid_phase(
                "nominal",
                "FULL",
                "NONE",
                0.25,
                "NORMAL",
                False,
                final_ema_ms=50.0,
                max_ema_ms=100.0,
                target_ms=50.0,
                max_allowed_pacing_ratio=2.6,
                jank_percent=20.0,
                p95_ms=140.0,
            )
            (root / "thermal-stability-report-filament.json").write_text(
                json.dumps(p95_report),
                encoding="utf-8",
            )
            _, _, p95_errors, _, _ = verifier.verify_directory_with_baseline(
                str(root),
                baseline=baseline,
            )
            self.assertTrue(
                any("metric=p95Ms" in e and "Hard thermal pacing regression" in e for e in p95_errors),
                p95_errors,
            )

            # 4) Capped noise floor ignores genuinely small deltas (< min(minDeltaAbs, base * minDeltaRelCap))
            baseline["backends"]["filament"]["phases"]["nominal"] = {
                "finalEmaFrameTimeMs": 80.0,
                "maxEmaFrameTimeMs": 140.0,
                "pacingRatio": 1.0,
                "maxPacingRatio": 2.6,
                "jankPercent": 20.0,
                "p95Ms": 100.0,
            }
            noisy_report = _valid_report("filament")
            noisy_report["phases"][0] = _valid_phase(
                "nominal",
                "FULL",
                "NONE",
                0.25,
                "NORMAL",
                False,
                final_ema_ms=52.5,
                max_ema_ms=100.0,
                target_ms=50.0,  # pacingRatio = 1.05 (+5%, delta=0.05 < capped floor 0.10)
                max_allowed_pacing_ratio=2.6,
                jank_percent=21.5,  # +7.5%, delta=1.5 < capped floor 2.0
                p95_ms=108.0,  # +8.0%, delta=8.0 < capped floor 10.0
            )
            (root / "thermal-stability-report-filament.json").write_text(
                json.dumps(noisy_report),
                encoding="utf-8",
            )
            _, _, noise_errors, noise_warnings, _ = verifier.verify_directory_with_baseline(
                str(root),
                baseline=baseline,
            )
            self.assertEqual(noise_errors, [])
            self.assertEqual(noise_warnings, [])

    def test_validate_baseline_rejects_missing_or_invalid_pacing_jank_and_p95(self) -> None:
        baseline_path = os.path.join(os.path.dirname(__file__), "thermal_stability_baseline.json")
        valid_doc = json.loads(Path(baseline_path).read_text(encoding="utf-8"))

        for required_field in ("pacingRatio", "jankPercent", "p95Ms"):
            with self.subTest(missing_field=required_field):
                broken = json.loads(json.dumps(valid_doc))
                del broken["backends"]["filament"]["phases"]["nominal"][required_field]
                with self.assertRaisesRegex(ValueError, required_field):
                    verifier.validate_baseline_document(broken)

        bad_ratio = json.loads(json.dumps(valid_doc))
        bad_ratio["backends"]["filament"]["phases"]["nominal"]["pacingRatio"] = 3.0
        with self.assertRaisesRegex(ValueError, "pacingRatio"):
            verifier.validate_baseline_document(bad_ratio)

        bad_jank = json.loads(json.dumps(valid_doc))
        bad_jank["backends"]["filament"]["phases"]["nominal"]["jankPercent"] = 105.0
        with self.assertRaisesRegex(ValueError, "jankPercent"):
            verifier.validate_baseline_document(bad_jank)

        bad_p95 = json.loads(json.dumps(valid_doc))
        bad_p95["backends"]["filament"]["phases"]["nominal"]["p95Ms"] = 0.0
        with self.assertRaisesRegex(ValueError, "p95Ms"):
            verifier.validate_baseline_document(bad_p95)

    def test_write_baseline_emits_pacing_ratio_jank_percent_and_p95(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            report = _valid_report(
                "filament",
                nominal_final_ema=12.5,
                nominal_max_ema=18.0,
                nominal_jank_percent=4.5,
                nominal_p95_ms=19.25,
            )
            (root / "thermal-stability-report-filament.json").write_text(
                json.dumps(report),
                encoding="utf-8",
            )
            (root / "thermal-stability-diagnostics-filament-throttling.json").write_text(
                json.dumps(_valid_diagnostics_snapshot()),
                encoding="utf-8",
            )
            out_path = root / "generated_baseline.json"
            rc = verifier.main([
                "--results-dir",
                str(root),
                "--write-baseline",
                str(out_path),
                "--provenance-commit-sha",
                "abcdef0123456789abcdef0123456789abcdef01",
            ])
            self.assertEqual(rc, 0)
            self.assertEqual(verifier.main(["--validate-baseline", str(out_path)]), 0)
            parsed = json.loads(out_path.read_text(encoding="utf-8"))
            self.assertEqual(parsed["defaults"]["hardThresholdPct"], 30.0)
            self.assertIn("jankPercent", parsed["defaults"]["minDeltaAbs"])
            self.assertIn("p95Ms", parsed["defaults"]["minDeltaAbs"])
            nominal = parsed["backends"]["filament"]["phases"]["nominal"]
            self.assertEqual(nominal["pacingRatio"], 0.75)
            self.assertEqual(nominal["jankPercent"], 4.5)
            self.assertEqual(nominal["p95Ms"], 19.25)

    def test_validate_baseline_rejects_non_40_char_sha_and_enforces_run_provenance(self) -> None:
        baseline_path = os.path.join(os.path.dirname(__file__), "thermal_stability_baseline.json")
        valid_doc = json.loads(Path(baseline_path).read_text(encoding="utf-8"))

        bad_sha = json.loads(json.dumps(valid_doc))
        bad_sha["provenance"]["commitSha"] = "deadbeef"
        with self.assertRaisesRegex(ValueError, "40-character hexadecimal"):
            verifier.validate_baseline_document(bad_sha)

        with self.assertRaisesRegex(ValueError, "workflow"):
            verifier.validate_baseline_document(valid_doc, require_run_provenance=True)

        bad_run_id = json.loads(json.dumps(valid_doc))
        bad_run_id["provenance"]["workflow"] = "Thermal Stability Baseline Refresh"
        bad_run_id["provenance"]["runId"] = "0"
        with self.assertRaisesRegex(ValueError, "provenance.runId"):
            verifier.validate_baseline_document(bad_run_id)

        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            (root / "thermal-stability-report-filament.json").write_text(
                json.dumps(_valid_report("filament")),
                encoding="utf-8",
            )
            (root / "thermal-stability-diagnostics-filament-throttling.json").write_text(
                json.dumps(_valid_diagnostics_snapshot()),
                encoding="utf-8",
            )
            out_path = root / "candidate.json"
            rc = verifier.main([
                "--results-dir",
                str(root),
                "--write-baseline",
                str(out_path),
                "--provenance-commit-sha",
                "abcdef0123456789abcdef0123456789abcdef01",
                "--provenance-workflow",
                "Thermal Stability Baseline Refresh",
                "--provenance-run-id",
                "987654321",
            ])
            self.assertEqual(rc, 0)
            self.assertEqual(
                verifier.main([
                    "--validate-baseline",
                    str(out_path),
                    "--require-run-provenance",
                ]),
                0,
            )
            parsed = json.loads(out_path.read_text(encoding="utf-8"))
            self.assertEqual(parsed["provenance"]["workflow"], "Thermal Stability Baseline Refresh")
            self.assertEqual(parsed["provenance"]["runId"], "987654321")

    def test_missing_baselined_backend_records_missing_status_and_exits_nonzero(self) -> None:
        baseline_path = os.path.join(os.path.dirname(__file__), "thermal_stability_baseline.json")
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            # Only emit filament; gles is declared in baseline["backends"] and missing.
            (root / "thermal-stability-report-filament.json").write_text(
                json.dumps(_valid_report("filament")),
                encoding="utf-8",
            )
            (root / "thermal-stability-diagnostics-filament-throttling.json").write_text(
                json.dumps(_valid_diagnostics_snapshot()),
                encoding="utf-8",
            )
            summary_path = root / "summary.md"
            err = io.StringIO()
            with contextlib.redirect_stderr(err):
                rc = verifier.main([
                    "--results-dir",
                    str(root),
                    "--baseline",
                    baseline_path,
                    "--summary-file",
                    str(summary_path),
                ])
            self.assertEqual(rc, 1)
            self.assertIn("Expected thermal stability backend 'gles'", err.getvalue())
            md = summary_path.read_text(encoding="utf-8")
            self.assertIn("**MISSING**", md)
            self.assertIn("`gles`", md)

    def test_missing_phase_or_null_baselined_metrics_record_failure(self) -> None:
        baseline_path = os.path.join(os.path.dirname(__file__), "thermal_stability_baseline.json")
        baseline = verifier.load_baseline(baseline_path)
        assert baseline is not None
        single_backend_baseline = json.loads(json.dumps(baseline))
        single_backend_baseline["backends"] = {"filament": single_backend_baseline["backends"]["filament"]}

        # Missing expected phase in summary
        summary_missing_phase = {
            "backend": "filament",
            "phases": {
                "nominal": {"budgetTier": "FULL", "finalEmaFrameTimeMs": 14.0, "maxEmaFrameTimeMs": 20.0, "pacingRatio": 0.84, "jankPercent": 2.0, "p95Ms": 18.0},
            },
        }
        comp_phase = verifier.compare_against_baseline([summary_missing_phase], single_backend_baseline)
        self.assertTrue(
            any("filament::elevated" in f for f in comp_phase["failures"]),
            comp_phase["failures"],
        )
        self.assertTrue(
            any(r["status"] == verifier.STATUS_MISSING and r["phase"] == "elevated" for r in comp_phase["rows"]),
            comp_phase["rows"],
        )

        # Null jankPercent and p95Ms for a baselined phase
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            report = _valid_report("filament")
            report["phases"][0]["jankPercent"] = None
            report["phases"][0]["p95Ms"] = None
            (root / "thermal-stability-report-filament.json").write_text(
                json.dumps(report),
                encoding="utf-8",
            )
            (root / "thermal-stability-diagnostics-filament-throttling.json").write_text(
                json.dumps(_valid_diagnostics_snapshot()),
                encoding="utf-8",
            )
            base_file = root / "baseline.json"
            base_file.write_text(json.dumps(single_backend_baseline), encoding="utf-8")
            err = io.StringIO()
            with contextlib.redirect_stderr(err):
                rc = verifier.main([
                    "--results-dir",
                    str(root),
                    "--baseline",
                    str(base_file),
                ])
            self.assertEqual(rc, 1)
            self.assertIn("filament::nominal::jankPercent", err.getvalue())
            self.assertIn("filament::nominal::p95Ms", err.getvalue())

    def test_zero_diagnostics_snapshots_fail_when_require_reports_true(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            (root / "thermal-stability-report-filament.json").write_text(
                json.dumps(_valid_report("filament")),
                encoding="utf-8",
            )
            _, diag_count, errors, _, _ = verifier.verify_directory_with_baseline(
                str(root),
                require_reports=True,
            )
            self.assertEqual(diag_count, 0)
            self.assertTrue(
                any("No SceneDiagnostics snapshots" in e for e in errors),
                errors,
            )

            _, diag_count_relaxed, errors_relaxed, _, _ = verifier.verify_directory_with_baseline(
                str(root),
                require_reports=False,
            )
            self.assertEqual(diag_count_relaxed, 0)
            self.assertEqual(errors_relaxed, [])

    def test_validate_baseline_rejects_placeholder_commit_sha_and_checks_refresh_workflow(self) -> None:
        baseline_path = os.path.join(os.path.dirname(__file__), "thermal_stability_baseline.json")
        workflow_path = os.path.join(
            os.path.dirname(__file__),
            "..",
            "..",
            ".github",
            "workflows",
            "thermal-stability-baseline-refresh.yml",
        )
        valid_doc = json.loads(Path(baseline_path).read_text(encoding="utf-8"))

        for bad_sha in ("local", "unknown", "placeholder", "abc1234", "z" * 40):
            with self.subTest(bad_sha=bad_sha):
                broken = json.loads(json.dumps(valid_doc))
                broken["provenance"]["commitSha"] = bad_sha
                with self.assertRaisesRegex(ValueError, "40-character hexadecimal"):
                    verifier.validate_baseline_document(broken)

        out = io.StringIO()
        with contextlib.redirect_stdout(out):
            rc = verifier.main([
                "--validate-baseline",
                baseline_path,
                "--check-refresh-workflow",
                workflow_path,
            ])
        self.assertEqual(rc, 0)
        self.assertIn("aligned with", out.getvalue())

        with tempfile.TemporaryDirectory() as tmp:
            drifted_path = Path(tmp) / "drifted.json"
            drifted = json.loads(json.dumps(valid_doc))
            drifted["defaults"]["hardThresholdPct"] = 99.0
            drifted_path.write_text(json.dumps(drifted), encoding="utf-8")
            err = io.StringIO()
            with contextlib.redirect_stderr(err):
                rc_drifted = verifier.main([
                    "--validate-baseline",
                    str(drifted_path),
                    "--check-refresh-workflow",
                    workflow_path,
                ])
            self.assertEqual(rc_drifted, 1)
            self.assertIn("drifted from", err.getvalue())

    def test_step_outcome_failure_with_empty_or_partial_reports_skips_write_and_exits_zero(self) -> None:
        baseline_path = os.path.join(os.path.dirname(__file__), "thermal_stability_baseline.json")
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            empty_dir = root / "empty"
            empty_dir.mkdir()
            out_baseline = root / "candidate.json"
            summary_empty = root / "summary_empty.md"
            err_empty = io.StringIO()
            with contextlib.redirect_stderr(err_empty):
                rc_empty = verifier.main([
                    "--results-dir",
                    str(empty_dir),
                    "--baseline",
                    baseline_path,
                    "--write-baseline",
                    str(out_baseline),
                    "--step-outcome",
                    "failure",
                    "--summary-file",
                    str(summary_empty),
                ])
            self.assertEqual(rc_empty, 0)
            self.assertFalse(out_baseline.exists())
            self.assertEqual(err_empty.getvalue(), "")
            md_empty = summary_empty.read_text(encoding="utf-8")
            self.assertIn("Upstream instrumentation step outcome: `failure`", md_empty)
            self.assertIn("produced no thermal stability JSON reports", md_empty)

            # Partial report (filament only; gles missing): still exits 0, omits MISSING rows, records step outcome.
            partial_dir = root / "partial"
            partial_dir.mkdir()
            (partial_dir / "thermal-stability-report-filament.json").write_text(
                json.dumps(_valid_report("filament")),
                encoding="utf-8",
            )
            (partial_dir / "thermal-stability-diagnostics-filament-nominal.json").write_text(
                json.dumps(_valid_diagnostics_snapshot()),
                encoding="utf-8",
            )
            summary_partial = root / "summary_partial.md"
            err_partial = io.StringIO()
            with contextlib.redirect_stderr(err_partial):
                rc_partial = verifier.main([
                    "--results-dir",
                    str(partial_dir),
                    "--baseline",
                    baseline_path,
                    "--write-baseline",
                    str(out_baseline),
                    "--step-outcome",
                    "FAILURE",
                    "--summary-file",
                    str(summary_partial),
                ])
            self.assertEqual(rc_partial, 0)
            self.assertFalse(out_baseline.exists())
            self.assertEqual(err_partial.getvalue(), "")
            md_partial = summary_partial.read_text(encoding="utf-8")
            self.assertIn("Upstream instrumentation step outcome: `failure`", md_partial)
            self.assertIn("`filament`", md_partial)
            self.assertNotIn("**MISSING**", md_partial)
            self.assertNotIn("### Validation Errors", md_partial)

    def test_step_outcome_failure_preserves_corrupt_json_and_invalid_baseline_errors(self) -> None:
        baseline_path = os.path.join(os.path.dirname(__file__), "thermal_stability_baseline.json")
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)

            # Corrupt JSON report with valid baseline: exits 0, shows parse error, suppresses
            # missing-artifact and missing-baseline errors, and does not claim no JSON reports were produced.
            corrupt_dir = root / "corrupt"
            corrupt_dir.mkdir()
            (corrupt_dir / "thermal-stability-report-filament.json").write_text(
                "{not valid json", encoding="utf-8"
            )
            summary_corrupt = root / "summary_corrupt.md"
            err_corrupt = io.StringIO()
            with contextlib.redirect_stderr(err_corrupt):
                rc_corrupt = verifier.main([
                    "--results-dir",
                    str(corrupt_dir),
                    "--baseline",
                    baseline_path,
                    "--step-outcome",
                    "failure",
                    "--summary-file",
                    str(summary_corrupt),
                ])
            self.assertEqual(rc_corrupt, 0)
            self.assertEqual(err_corrupt.getvalue(), "")
            md_corrupt = summary_corrupt.read_text(encoding="utf-8")
            self.assertIn("Upstream instrumentation step outcome: `failure`", md_corrupt)
            self.assertNotIn("produced no thermal stability JSON reports", md_corrupt)
            self.assertIn("no valid thermal stability summaries", md_corrupt)
            self.assertIn("see validation errors below", md_corrupt)
            self.assertIn("### Validation Errors", md_corrupt)
            self.assertIn("failed to parse JSON", md_corrupt)
            self.assertNotIn("No SceneDiagnostics snapshots", md_corrupt)
            self.assertNotIn("Missing thermal stability", md_corrupt)

            # Invalid baseline file with empty results dir: exits 0, shows baseline error,
            # suppresses missing-report errors, and does not claim no JSON reports were produced.
            empty_dir = root / "empty"
            empty_dir.mkdir()
            bad_baseline = root / "bad_baseline.json"
            bad_baseline.write_text("{broken baseline", encoding="utf-8")
            summary_bad_baseline = root / "summary_bad_baseline.md"
            err_bad_baseline = io.StringIO()
            with contextlib.redirect_stderr(err_bad_baseline):
                rc_bad_baseline = verifier.main([
                    "--results-dir",
                    str(empty_dir),
                    "--baseline",
                    str(bad_baseline),
                    "--step-outcome",
                    "failure",
                    "--summary-file",
                    str(summary_bad_baseline),
                ])
            self.assertEqual(rc_bad_baseline, 0)
            self.assertEqual(err_bad_baseline.getvalue(), "")
            md_bad_baseline = summary_bad_baseline.read_text(encoding="utf-8")
            self.assertNotIn("produced no thermal stability JSON reports", md_bad_baseline)
            self.assertIn("no valid thermal stability summaries", md_bad_baseline)
            self.assertIn("### Validation Errors", md_bad_baseline)
            self.assertIn(str(bad_baseline), md_bad_baseline)
            self.assertNotIn("No thermal stability reports", md_bad_baseline)

    def test_step_outcome_failure_preserves_partial_validation_regression_and_breach_warnings(self) -> None:
        baseline_path = os.path.join(os.path.dirname(__file__), "thermal_stability_baseline.json")
        baseline = verifier.load_baseline(baseline_path)
        assert baseline is not None
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)

            # Partial report (filament only; gles missing) with a schema/validation error and a
            # soft regression warning: exits 0, omits missing-backend errors and MISSING rows,
            # and preserves both validation errors and soft regression warnings.
            partial_dir = root / "partial_warn_err"
            partial_dir.mkdir()
            report = _valid_report("filament")
            baseline_nominal_final = baseline["backends"]["filament"]["phases"]["nominal"]["finalEmaFrameTimeMs"]
            # Push finalEmaFrameTimeMs by +25% (between default 20% soft and 30% hard thresholds)
            # while keeping pacingRatio within ceiling.
            elevated_ema = round(baseline_nominal_final * 1.25, 2)
            report["phases"][0]["finalEmaFrameTimeMs"] = elevated_ema
            report["phases"][0]["emaFrameTimeMs"] = elevated_ema
            report["phases"][0]["maxEmaFrameTimeMs"] = max(report["phases"][0]["maxEmaFrameTimeMs"], elevated_ema)
            report["passed"] = False
            report["violations"] = ["[filament] synthetic validation violation"]
            (partial_dir / "thermal-stability-report-filament.json").write_text(
                json.dumps(report), encoding="utf-8"
            )
            summary_partial = root / "summary_partial.md"
            err_partial = io.StringIO()
            with contextlib.redirect_stderr(err_partial):
                rc_partial = verifier.main([
                    "--results-dir",
                    str(partial_dir),
                    "--baseline",
                    baseline_path,
                    "--step-outcome",
                    "failure",
                    "--summary-file",
                    str(summary_partial),
                ])
            self.assertEqual(rc_partial, 0)
            self.assertEqual(err_partial.getvalue(), "")
            md_partial = summary_partial.read_text(encoding="utf-8")
            self.assertIn("`filament`", md_partial)
            self.assertNotIn("**MISSING**", md_partial)
            self.assertNotIn("Missing thermal stability", md_partial)
            self.assertNotIn("No SceneDiagnostics snapshots", md_partial)
            self.assertIn("### Soft Regression Warnings", md_partial)
            self.assertIn("Soft thermal pacing regression in filament phase=nominal", md_partial)
            self.assertIn("metric=finalEmaFrameTimeMs", md_partial)
            self.assertIn("### Validation Errors", md_partial)
            self.assertIn("report passed=False", md_partial)

            # Partial report with breach warnings in candidate refresh mode on upstream failure:
            # exits 0, does not write baseline, suppresses missing-backend errors, and renders breach warnings.
            breach_dir = root / "partial_breach"
            breach_dir.mkdir()
            breached_report = _valid_report(
                "filament",
                oscillation_count=6,
                recovery_tier="BALANCED",
                saw_balanced_to_full=False,
            )
            breached_report["passed"] = False
            breached_report["phases"][0]["pacingBudgetPassed"] = False
            breached_report["phases"][0]["finalEmaFrameTimeMs"] = 60.0
            breached_report["phases"][0]["emaFrameTimeMs"] = 60.0
            breached_report["phases"][0]["maxEmaFrameTimeMs"] = 65.0
            breached_report["phases"][0]["pacingRatio"] = 60.0 / 16.67
            breached_report["violations"] = [
                "[filament] Phase nominal exceeded pacing budget: ratio=3.60, limit=2.60"
            ]
            (breach_dir / "thermal-stability-report-filament.json").write_text(
                json.dumps(breached_report), encoding="utf-8"
            )
            out_baseline = root / "candidate_suppressed.json"
            summary_breach = root / "summary_breach.md"
            err_breach = io.StringIO()
            with contextlib.redirect_stderr(err_breach):
                rc_breach = verifier.main([
                    "--results-dir",
                    str(breach_dir),
                    "--baseline",
                    baseline_path,
                    "--write-baseline",
                    str(out_baseline),
                    "--allow-ceiling-breach-candidate",
                    "--no-fail-on-regression",
                    "--step-outcome",
                    "failure",
                    "--summary-file",
                    str(summary_breach),
                ])
            self.assertEqual(rc_breach, 0)
            self.assertFalse(out_baseline.exists())
            self.assertEqual(err_breach.getvalue(), "")
            md_breach = summary_breach.read_text(encoding="utf-8")
            self.assertIn("### Candidate Baseline Threshold & Pacing Violations (Review Required)", md_breach)
            self.assertIn("exceeded pacing budget", md_breach)
            self.assertNotIn("Missing thermal stability", md_breach)
            self.assertNotIn("**MISSING**", md_breach)

    def test_step_outcome_success_still_fails_when_reports_missing_and_renders_outcome(self) -> None:
        baseline_path = os.path.join(os.path.dirname(__file__), "thermal_stability_baseline.json")
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            empty_dir = root / "empty"
            empty_dir.mkdir()
            summary_path = root / "summary.md"
            err = io.StringIO()
            with contextlib.redirect_stderr(err):
                rc = verifier.main([
                    "--results-dir",
                    str(empty_dir),
                    "--baseline",
                    baseline_path,
                    "--step-outcome",
                    "success",
                    "--summary-file",
                    str(summary_path),
                ])
            self.assertEqual(rc, 1)
            self.assertIn("::error::", err.getvalue())
            md = summary_path.read_text(encoding="utf-8")
            self.assertIn("Upstream instrumentation step outcome: `success`", md)

    def test_repeated_baseline_refreshes_do_not_ratchet_max_pacing_ratio_above_ceiling(self) -> None:
        baseline_path = os.path.join(os.path.dirname(__file__), "thermal_stability_baseline.json")
        baseline = verifier.load_baseline(baseline_path)
        assert baseline is not None
        expected_ceilings = {
            phase: baseline["backends"]["filament"]["phases"][phase]["maxPacingRatio"]
            for phase in verifier.EXPECTED_PHASES
        }

        current_baseline = baseline
        for elevated_ratio, limit_delta in ((3.40, 0.0), (4.25, 1.50), (6.10, 4.00)):
            elevated_summary = {
                "backend": "filament",
                "phases": {
                    phase: {
                        "budgetTier": "FULL",
                        "finalEmaFrameTimeMs": 95.0,
                        "maxEmaFrameTimeMs": 140.0,
                        "pacingRatio": elevated_ratio,
                        "maxAllowedPacingRatio": expected_ceilings[phase] + limit_delta,
                        "jankPercent": 20.0,
                        "p95Ms": 120.0,
                    }
                    for phase in verifier.EXPECTED_PHASES
                },
            }
            current_baseline = verifier.build_baseline_document(
                [elevated_summary],
                existing_baseline=current_baseline,
                provenance_commit_sha="abcdef0123456789abcdef0123456789abcdef01",
                provenance_timestamp_utc="2026-12-22T00:00:00Z",
            )
            with self.assertRaisesRegex(ValueError, r"pacingRatio .* must be <= maxPacingRatio"):
                verifier.validate_baseline_document(current_baseline)
            for phase, ceiling in expected_ceilings.items():
                phase_cfg = current_baseline["backends"]["filament"]["phases"][phase]
                self.assertEqual(
                    phase_cfg["maxPacingRatio"],
                    ceiling,
                    f"Phase {phase} maxPacingRatio ratcheted above configured ceiling {ceiling}",
                )
                self.assertEqual(phase_cfg["pacingRatio"], round(elevated_ratio, 2))
                self.assertGreater(phase_cfg["pacingRatio"], ceiling)

        # A subsequent passing run within ceiling validates cleanly while keeping maxPacingRatio anchored.
        passing_summary = {
            "backend": "filament",
            "phases": {
                phase: {
                    "budgetTier": "FULL",
                    "finalEmaFrameTimeMs": 32.0,
                    "maxEmaFrameTimeMs": 38.0,
                    "pacingRatio": round(ceiling - 0.15, 2),
                    "maxAllowedPacingRatio": ceiling,
                    "jankPercent": 5.0,
                    "p95Ms": 36.0,
                }
                for phase, ceiling in expected_ceilings.items()
            },
        }
        passing_baseline = verifier.build_baseline_document(
            [passing_summary],
            existing_baseline=current_baseline,
            provenance_commit_sha="abcdef0123456789abcdef0123456789abcdef01",
            provenance_timestamp_utc="2026-12-22T00:00:00Z",
        )
        verifier.validate_baseline_document(passing_baseline)
        for phase, ceiling in expected_ceilings.items():
            phase_cfg = passing_baseline["backends"]["filament"]["phases"][phase]
            self.assertEqual(phase_cfg["maxPacingRatio"], ceiling)
            self.assertEqual(phase_cfg["pacingRatio"], round(ceiling - 0.15, 2))

        # Omitted pacingRatio falls back to previous phase (or min(maxPacingRatio, 1.0)) and enforces the 0.01 lower floor.
        omitted_and_floor_summary = {
            "backend": "filament",
            "phases": {
                "nominal": {
                    "budgetTier": "FULL",
                    "finalEmaFrameTimeMs": 16.0,
                    "maxEmaFrameTimeMs": 20.0,
                    "jankPercent": 0.0,
                    "p95Ms": 19.0,
                },
                "throttling": {
                    "budgetTier": "BALANCED",
                    "finalEmaFrameTimeMs": 16.0,
                    "maxEmaFrameTimeMs": 20.0,
                    "pacingRatio": 0.0,
                    "jankPercent": 0.0,
                    "p95Ms": 19.0,
                },
                "severe": {
                    "budgetTier": "THERMAL_EMERGENCY",
                    "finalEmaFrameTimeMs": 16.0,
                    "maxEmaFrameTimeMs": 20.0,
                    "pacingRatio": 1.0,
                    "jankPercent": 0.0,
                    "p95Ms": 19.0,
                },
                "recovery": {
                    "budgetTier": "FULL",
                    "finalEmaFrameTimeMs": 16.0,
                    "maxEmaFrameTimeMs": 20.0,
                    "pacingRatio": 1.0,
                    "jankPercent": 0.0,
                    "p95Ms": 19.0,
                },
            },
        }
        fallback_baseline = verifier.build_baseline_document(
            [omitted_and_floor_summary],
            existing_baseline=None,
            provenance_commit_sha="abcdef0123456789abcdef0123456789abcdef01",
            provenance_timestamp_utc="2026-12-22T00:00:00Z",
        )
        self.assertEqual(
            fallback_baseline["backends"]["filament"]["phases"]["nominal"]["pacingRatio"],
            1.0,
        )
        self.assertEqual(
            fallback_baseline["backends"]["filament"]["phases"]["throttling"]["pacingRatio"],
            0.01,
        )

    def test_fail_on_new_promotes_unbaselined_metrics_to_blocking_failure(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            baseline = verifier.load_baseline(
                os.path.join(os.path.dirname(__file__), "thermal_stability_baseline.json")
            )
            assert baseline is not None
            baseline = json.loads(json.dumps(baseline))
            del baseline["backends"]["gles"]
            baseline_path = os.path.join(tmp, "baseline.json")
            Path(baseline_path).write_text(json.dumps(baseline), encoding="utf-8")

            report_dir = Path(tmp) / "reports"
            report_dir.mkdir()
            (report_dir / "thermal-stability-report-filament.json").write_text(
                json.dumps(_valid_report("filament")), encoding="utf-8"
            )
            (report_dir / "thermal-stability-report-gles.json").write_text(
                json.dumps(_valid_report("gles")), encoding="utf-8"
            )
            (report_dir / "thermal-stability-diagnostics-filament-nominal.json").write_text(
                json.dumps(_valid_diagnostics_snapshot()), encoding="utf-8"
            )

            # Without --fail-on-new, unbaselined metrics are reported as STATUS_NEW and exit 0.
            summary_no_flag = Path(tmp) / "summary_no_flag.md"
            with contextlib.redirect_stdout(io.StringIO()), contextlib.redirect_stderr(io.StringIO()):
                rc_default = verifier.main([
                    "--results-dir", str(report_dir),
                    "--baseline", baseline_path,
                    "--summary-file", str(summary_no_flag),
                ])
            self.assertEqual(rc_default, 0)
            self.assertIn("**NEW**", summary_no_flag.read_text(encoding="utf-8"))

            # With --fail-on-new, unbaselined metrics become STATUS_FAIL and exit 1 (even with --no-fail-on-regression).
            summary_fail_new = Path(tmp) / "summary_fail_new.md"
            err_buf = io.StringIO()
            with contextlib.redirect_stdout(io.StringIO()), contextlib.redirect_stderr(err_buf):
                rc_fail_new = verifier.main([
                    "--results-dir", str(report_dir),
                    "--baseline", baseline_path,
                    "--fail-on-new",
                    "--no-fail-on-regression",
                    "--summary-file", str(summary_fail_new),
                ])
            self.assertEqual(rc_fail_new, 1)
            self.assertIn("::error::Unbaselined thermal stability metric gles::nominal::finalEmaFrameTimeMs", err_buf.getvalue())
            summary_text = summary_fail_new.read_text(encoding="utf-8")
            self.assertIn("**FAIL**", summary_text)
            self.assertNotIn("**NEW**", summary_text)

    def test_candidate_baseline_emitted_and_validated_when_thermal_thresholds_fail(self) -> None:
        repo_root = os.path.abspath(os.path.join(os.path.dirname(__file__), "..", ".."))
        workflow_path = os.path.join(repo_root, ".github", "workflows", "thermal-stability-baseline-refresh.yml")
        baseline_path = os.path.join(os.path.dirname(__file__), "thermal_stability_baseline.json")
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            report_dir = root / "reports"
            report_dir.mkdir()
            failed_report = _valid_report("filament")
            failed_report["passed"] = False
            failed_report["phases"][0]["passed"] = False
            (report_dir / "thermal-stability-report-filament.json").write_text(
                json.dumps(failed_report), encoding="utf-8"
            )
            (report_dir / "thermal-stability-report-gles.json").write_text(
                json.dumps(_valid_report("gles")), encoding="utf-8"
            )
            (report_dir / "thermal-stability-diagnostics-filament-throttling.json").write_text(
                json.dumps(_valid_diagnostics_snapshot()), encoding="utf-8"
            )
            candidate_path = root / "thermal_stability_baseline_candidate.json"

            # Without --step-outcome, the verifier still writes the candidate JSON even though
            # threshold/report failures cause exit code 1.
            with contextlib.redirect_stdout(io.StringIO()), contextlib.redirect_stderr(io.StringIO()):
                rc_write = verifier.main([
                    "--results-dir", str(report_dir),
                    "--baseline", baseline_path,
                    "--write-baseline", str(candidate_path),
                    "--soft-threshold-pct", "20",
                    "--hard-threshold-pct", "30",
                    "--provenance-commit-sha", "abcdef0123456789abcdef0123456789abcdef01",
                    "--provenance-timestamp-utc", "2026-12-23T05:30:00Z",
                    "--provenance-device-profile", "pixel6Api34Atd",
                    "--provenance-gpu-mode", "swiftshader_indirect",
                    "--provenance-workflow", "Thermal Stability Baseline Refresh",
                    "--provenance-run-id", "51257371040",
                    "--no-fail-on-regression",
                ])
            self.assertEqual(rc_write, 1)
            self.assertTrue(candidate_path.is_file())

            # The emitted candidate passes strict schema, provenance, and workflow-alignment validation.
            with contextlib.redirect_stdout(io.StringIO()), contextlib.redirect_stderr(io.StringIO()):
                rc_val = verifier.main([
                    "--validate-baseline", str(candidate_path),
                    "--require-run-provenance",
                    "--check-refresh-workflow", workflow_path,
                ])
            self.assertEqual(rc_val, 0)

            # Passing --step-outcome failure suppresses candidate emission (must not be used in refresh).
            suppressed_path = root / "suppressed_candidate.json"
            with contextlib.redirect_stdout(io.StringIO()), contextlib.redirect_stderr(io.StringIO()):
                rc_suppressed = verifier.main([
                    "--results-dir", str(report_dir),
                    "--baseline", baseline_path,
                    "--write-baseline", str(suppressed_path),
                    "--step-outcome", "failure",
                    "--no-fail-on-regression",
                ])
            self.assertEqual(rc_suppressed, 0)
            self.assertFalse(suppressed_path.exists())

    def test_thermal_stability_refresh_workflow_runs_candidate_generation_and_validation_on_test_failure(self) -> None:
        repo_root = os.path.abspath(os.path.join(os.path.dirname(__file__), "..", ".."))
        workflow_path = os.path.join(repo_root, ".github", "workflows", "thermal-stability-baseline-refresh.yml")
        wf_text = Path(workflow_path).read_text(encoding="utf-8")
        self.assertIn("contents: read", wf_text)
        step_marker = "- name: Generate candidate thermal stability baseline JSON"
        self.assertIn(step_marker, wf_text)
        step_block = wf_text.split(step_marker, 1)[1].split("- name: Upload candidate baseline", 1)[0]
        self.assertIn("if: ${{ !cancelled() && steps.thermal-stability-tests.outcome != 'skipped' }}", step_block)
        self.assertNotIn("--step-outcome", step_block)
        self.assertIn("if [ -f build/reports/thermal_stability_baseline_candidate.json ]; then", step_block)
        self.assertIn("--validate-baseline build/reports/thermal_stability_baseline_candidate.json", step_block)
        self.assertIn('exit "$REPORT_RC"', step_block)

    def test_allow_ceiling_breach_candidate_writes_candidate_with_warnings_while_default_mode_fails(self) -> None:
        repo_root = os.path.abspath(os.path.join(os.path.dirname(__file__), "..", ".."))
        workflow_path = os.path.join(repo_root, ".github", "workflows", "thermal-stability-baseline-refresh.yml")
        baseline_path = os.path.join(os.path.dirname(__file__), "thermal_stability_baseline.json")
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            report_dir = root / "reports"
            report_dir.mkdir()
            breached_report = _valid_report(
                "filament",
                oscillation_count=6,
                recovery_tier="BALANCED",
                saw_balanced_to_full=False,
            )
            breached_report["passed"] = False
            breached_report["phases"][0]["pacingBudgetPassed"] = False
            breached_report["phases"][0]["finalEmaFrameTimeMs"] = 60.0
            breached_report["phases"][0]["emaFrameTimeMs"] = 60.0
            breached_report["phases"][0]["maxEmaFrameTimeMs"] = 65.0
            breached_report["phases"][0]["pacingRatio"] = 60.0 / 16.67
            breached_report["violations"] = [
                "[filament] Phase nominal exceeded pacing budget: ratio=3.60, limit=2.60"
            ]
            (report_dir / "thermal-stability-report-filament.json").write_text(
                json.dumps(breached_report), encoding="utf-8"
            )
            (report_dir / "thermal-stability-report-gles.json").write_text(
                json.dumps(_valid_report("gles")), encoding="utf-8"
            )
            (report_dir / "thermal-stability-diagnostics-filament-throttling.json").write_text(
                json.dumps(_valid_diagnostics_snapshot()), encoding="utf-8"
            )

            # Default PR mode fails with exit 1 and ::error annotations.
            pr_err = io.StringIO()
            with contextlib.redirect_stdout(io.StringIO()), contextlib.redirect_stderr(pr_err):
                rc_pr = verifier.main([
                    "--results-dir", str(report_dir),
                    "--baseline", baseline_path,
                ])
            self.assertEqual(rc_pr, 1)
            self.assertIn("::error::", pr_err.getvalue())

            # Refresh mode with --allow-ceiling-breach-candidate + --write-baseline emits ::warning
            # annotations, renders reviewer callout, writes diagnostic candidate JSON preserving
            # measured pacingRatio, and exits 0; strict --validate-baseline must then reject it.
            candidate_path = root / "thermal_stability_baseline_candidate.json"
            summary_path = root / "refresh_summary.md"
            refresh_err = io.StringIO()
            with contextlib.redirect_stdout(io.StringIO()), contextlib.redirect_stderr(refresh_err):
                rc_refresh = verifier.main([
                    "--results-dir", str(report_dir),
                    "--baseline", baseline_path,
                    "--write-baseline", str(candidate_path),
                    "--soft-threshold-pct", "20",
                    "--hard-threshold-pct", "30",
                    "--provenance-commit-sha", "abcdef0123456789abcdef0123456789abcdef01",
                    "--provenance-timestamp-utc", "2026-12-23T05:30:00Z",
                    "--provenance-device-profile", "pixel6Api34Atd",
                    "--provenance-gpu-mode", "swiftshader_indirect",
                    "--provenance-workflow", "Thermal Stability Baseline Refresh",
                    "--provenance-run-id", "51257371040",
                    "--no-fail-on-regression",
                    "--allow-ceiling-breach-candidate",
                    "--summary-file", str(summary_path),
                ])
            self.assertEqual(rc_refresh, 0)
            self.assertTrue(candidate_path.is_file())
            stderr_text = refresh_err.getvalue()
            self.assertIn("::warning::", stderr_text)
            self.assertIn("oscillationCount 6", stderr_text)
            self.assertIn("exceeded pacing budget", stderr_text)
            self.assertNotIn("::error::", stderr_text)
            summary_md = summary_path.read_text(encoding="utf-8")
            self.assertIn("Candidate Baseline Threshold & Pacing Violations (Review Required)", summary_md)
            self.assertIn("oscillationCount 6", summary_md)

            candidate_doc = json.loads(candidate_path.read_text(encoding="utf-8"))
            nominal_cfg = candidate_doc["backends"]["filament"]["phases"]["nominal"]
            self.assertEqual(nominal_cfg["pacingRatio"], round(60.0 / 16.67, 2))
            self.assertGreater(nominal_cfg["pacingRatio"], nominal_cfg["maxPacingRatio"])

            val_err = io.StringIO()
            with contextlib.redirect_stdout(io.StringIO()), contextlib.redirect_stderr(val_err):
                rc_val = verifier.main([
                    "--validate-baseline", str(candidate_path),
                    "--require-run-provenance",
                    "--check-refresh-workflow", workflow_path,
                ])
            self.assertEqual(rc_val, 1)
            self.assertIn("pacingRatio", val_err.getvalue())
            self.assertIn("maxPacingRatio", val_err.getvalue())

            # A passing report (within pacing ceiling) still writes a candidate that validates cleanly.
            passing_dir = root / "passing_reports"
            passing_dir.mkdir()
            (passing_dir / "thermal-stability-report-filament.json").write_text(
                json.dumps(_valid_report("filament")), encoding="utf-8"
            )
            (passing_dir / "thermal-stability-report-gles.json").write_text(
                json.dumps(_valid_report("gles")), encoding="utf-8"
            )
            (passing_dir / "thermal-stability-diagnostics-filament-throttling.json").write_text(
                json.dumps(_valid_diagnostics_snapshot()), encoding="utf-8"
            )
            passing_candidate_path = root / "passing_candidate.json"
            with contextlib.redirect_stdout(io.StringIO()), contextlib.redirect_stderr(io.StringIO()):
                rc_pass_refresh = verifier.main([
                    "--results-dir", str(passing_dir),
                    "--baseline", baseline_path,
                    "--write-baseline", str(passing_candidate_path),
                    "--soft-threshold-pct", "20",
                    "--hard-threshold-pct", "30",
                    "--provenance-commit-sha", "abcdef0123456789abcdef0123456789abcdef01",
                    "--provenance-timestamp-utc", "2026-12-23T05:30:00Z",
                    "--provenance-device-profile", "pixel6Api34Atd",
                    "--provenance-gpu-mode", "swiftshader_indirect",
                    "--provenance-workflow", "Thermal Stability Baseline Refresh",
                    "--provenance-run-id", "51257371040",
                    "--no-fail-on-regression",
                    "--allow-ceiling-breach-candidate",
                ])
            self.assertEqual(rc_pass_refresh, 0)
            with contextlib.redirect_stdout(io.StringIO()), contextlib.redirect_stderr(io.StringIO()):
                rc_pass_val = verifier.main([
                    "--validate-baseline", str(passing_candidate_path),
                    "--require-run-provenance",
                    "--check-refresh-workflow", workflow_path,
                ])
            self.assertEqual(rc_pass_val, 0)

            # Using --allow-ceiling-breach-candidate without --write-baseline is rejected.
            with contextlib.redirect_stderr(io.StringIO()):
                with self.assertRaises(SystemExit) as ctx:
                    verifier.main([
                        "--results-dir", str(report_dir),
                        "--baseline", baseline_path,
                        "--allow-ceiling-breach-candidate",
                    ])
            self.assertNotEqual(ctx.exception.code, 0)

            # Structural errors (e.g. missing diagnostics snapshots) still fail even in refresh mode.
            no_diag_dir = root / "no_diag_reports"
            no_diag_dir.mkdir()
            (no_diag_dir / "thermal-stability-report-filament.json").write_text(
                json.dumps(breached_report), encoding="utf-8"
            )
            with contextlib.redirect_stdout(io.StringIO()), contextlib.redirect_stderr(io.StringIO()):
                rc_no_diag = verifier.main([
                    "--results-dir", str(no_diag_dir),
                    "--baseline", baseline_path,
                    "--write-baseline", str(root / "no_diag_candidate.json"),
                    "--no-fail-on-regression",
                    "--allow-ceiling-breach-candidate",
                ])
            self.assertEqual(rc_no_diag, 1)

    def _valid_live_soak_report(
        self,
        backend: str = "filament-vulkan",
        *,
        thermal_override_active: bool = False,
        include_headroom: bool = True,
        final_ema_ms: float = 15.2,
        max_ema_ms: float = 21.4,
        target_ms: float = 16.67,
        max_allowed_pacing_ratio: float = 2.00,
        oscillation_count: int = 2,
        max_allowed_oscillations: int = 12,
        passed: bool = True,
    ) -> dict:
        return {
            "schemaVersion": 1,
            "suiteName": "ThermalStabilityInstrumentationTest",
            "mode": "live_sensor_soak",
            "thermalOverrideActive": thermal_override_active,
            "backend": backend,
            "activeGraphicsApi": "VULKAN" if "vulkan" in backend else "OPENGL_ES",
            "deviceSdkInt": 34,
            "deviceTier": "HIGH_END",
            "executionProfile": "physical_device",
            "viewportWidthPx": 1080,
            "viewportHeightPx": 2400,
            "workloadContract": baseline_common.build_report_workload_contract("dense-pbr"),
            "workload": {
                "textureSizePx": 512,
                "primTexturesPerRegion": 32,
                "meshesPerRegion": 8,
                "extraAvatarsPerRegion": 6,
                "regionCount": 8,
            },
            "durationMs": 180500,
            "sampleCount": 180,
            "teleportsCompleted": 3,
            "cameraOrbitSteps": 180,
            "thermalTelemetry": {
                "initialThermalHeadroom": 0.22 if include_headroom else None,
                "finalThermalHeadroom": 0.68 if include_headroom else None,
                "minThermalHeadroom": 0.21 if include_headroom else None,
                "maxThermalHeadroom": 0.74 if include_headroom else None,
                "headroomDelta": 0.46 if include_headroom else None,
                "validHeadroomSampleCount": 180 if include_headroom else 0,
                "maxOsThermalStatus": 1,
                "observedThermalPressures": ["NONE", "ELEVATED"],
                "observedHeadroomTiers": ["NORMAL"],
                "sawPreferPowerEfficiencyTrue": False,
            },
            "framePacing": {
                "finalEmaFrameTimeMs": final_ema_ms,
                "maxEmaFrameTimeMs": max_ema_ms,
                "meanEmaFrameTimeMs": 14.8,
                "targetFrameTimeMs": target_ms,
                "finalPacingRatio": final_ema_ms / target_ms,
                "maxAllowedPacingRatio": max_allowed_pacing_ratio,
                "jankPercent": 1.2,
                "p95Ms": 19.5,
                "p99Ms": 24.0,
                "gpuSampleCount": 120,
            },
            "oscillationCount": oscillation_count,
            "maxAllowedOscillations": max_allowed_oscillations,
            "tierTransitions": ["FULL", "BALANCED", "FULL"],
            "diagnosticsArtifact": f"thermal-live-soak-diagnostics-{backend}.json",
            "passed": passed,
            "violations": [],
        }

    def test_optional_live_soak_report_is_validated_and_rendered(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            (root / "thermal-stability-report-filament.json").write_text(
                json.dumps(_valid_report("filament")), encoding="utf-8"
            )
            (root / "thermal-stability-diagnostics-filament-nominal.json").write_text(
                json.dumps(_valid_diagnostics_snapshot()), encoding="utf-8"
            )
            (root / "thermal-live-soak-report-filament-vulkan.json").write_text(
                json.dumps(self._valid_live_soak_report("filament-vulkan", include_headroom=True)),
                encoding="utf-8",
            )
            (root / "thermal-live-soak-diagnostics-filament-vulkan.json").write_text(
                json.dumps(_valid_diagnostics_snapshot()), encoding="utf-8"
            )

            summaries, diag_count, errors, warnings, comparison = verifier.verify_directory_with_baseline(str(root))
            self.assertEqual(errors, [])
            self.assertEqual(warnings, [])
            self.assertEqual(len(summaries), 1)
            self.assertEqual(diag_count, 1)
            self.assertEqual(len(comparison["liveSoakSummaries"]), 1)
            self.assertEqual(comparison["liveSoakDiagnosticsCount"], 1)
            self.assertTrue(comparison["liveSoakSummaries"][0]["passed"])

            md = verifier.render_markdown_summary(
                "Physical Lab Thermal",
                summaries,
                diag_count,
                errors,
                comparison=comparison,
            )
            self.assertIn("Live-sensor sustained soak reports validated: **1**", md)
            self.assertIn("### Live-Sensor Sustained Thermal Soak", md)
            self.assertIn("`filament-vulkan`", md)
            self.assertIn("1080x2400", md)
            self.assertIn("0.22 -> 0.68 (max 0.74)", md)

    def test_live_soak_report_with_unavailable_headroom_still_passes(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            (root / "thermal-stability-report-filament.json").write_text(
                json.dumps(_valid_report("filament")), encoding="utf-8"
            )
            (root / "thermal-stability-diagnostics-filament-nominal.json").write_text(
                json.dumps(_valid_diagnostics_snapshot()), encoding="utf-8"
            )
            (root / "thermal-live-soak-report-filament.json").write_text(
                json.dumps(self._valid_live_soak_report("filament", include_headroom=False)),
                encoding="utf-8",
            )

            summaries, diag_count, errors, _, comparison = verifier.verify_directory_with_baseline(str(root))
            self.assertEqual(errors, [])
            self.assertEqual(len(comparison["liveSoakSummaries"]), 1)
            md = verifier.render_markdown_summary(
                "Physical Lab Thermal",
                summaries,
                diag_count,
                errors,
                comparison=comparison,
            )
            self.assertIn("unavailable", md)

    def test_live_soak_report_rejects_active_override_and_pacing_or_oscillation_breach(self) -> None:
        bad_override = self._valid_live_soak_report(thermal_override_active=True)
        _, override_errors = verifier.validate_live_soak_report_payload(bad_override, "override.json")
        self.assertTrue(any("thermalOverrideActive must be False" in e for e in override_errors), override_errors)

        bad_pacing = self._valid_live_soak_report(
            final_ema_ms=42.0,
            max_ema_ms=45.0,
            target_ms=16.67,
            max_allowed_pacing_ratio=2.00,
            oscillation_count=20,
            max_allowed_oscillations=12,
            passed=False,
        )
        _, pacing_errors = verifier.validate_live_soak_report_payload(bad_pacing, "pacing.json")
        self.assertTrue(any("exceeds maxAllowedPacingRatio" in e for e in pacing_errors), pacing_errors)
        self.assertTrue(any("exceeds maxAllowedOscillations" in e for e in pacing_errors), pacing_errors)

        # In refresh candidate mode, soft breaches become warnings rather than hard errors.
        breach_warnings: list[str] = []
        _, candidate_errors = verifier.validate_live_soak_report_payload(
            bad_pacing,
            "pacing.json",
            allow_ceiling_breach_candidate=True,
            breach_warnings_out=breach_warnings,
        )
        self.assertEqual(candidate_errors, [])
        self.assertTrue(any("exceeds maxAllowedPacingRatio" in w for w in breach_warnings), breach_warnings)

    def test_require_hardware_soak_accepts_physical_and_rejects_emulator_swgl_or_512x512(self) -> None:
        def _hardware_report(**overrides: object) -> dict:
            rep = _valid_report("filament-vulkan")
            rep.update({
                "executionProfile": "physical_device",
                "soakClassification": "hardware_soak",
                "usedSoftwareGlFallback": False,
                "thermalOverrideActive": True,
                "viewportWidthPx": 1080,
                "viewportHeightPx": 2400,
                "enforceStrictHardwarePacingGate": True,
                "isSoftwareEmulator": False,
                "phaseSampleCount": 24,
                "phaseSampleIntervalMs": 500,
                "phaseSamplingWindowMs": 11500,
            })
            rep.update(overrides)
            return rep

        # 1. Valid physical hardware report passes and writes baseline candidate.
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            hw_dir = root / "hw"
            hw_dir.mkdir()
            (hw_dir / "thermal-stability-report-filament-vulkan.json").write_text(
                json.dumps(_hardware_report()), encoding="utf-8"
            )
            (hw_dir / "thermal-stability-diagnostics-filament-vulkan-nominal.json").write_text(
                json.dumps(_valid_diagnostics_snapshot()), encoding="utf-8"
            )
            out_baseline = root / "hw_baseline.json"
            with contextlib.redirect_stdout(io.StringIO()), contextlib.redirect_stderr(io.StringIO()):
                rc = verifier.main([
                    "--results-dir", str(hw_dir),
                    "--require-hardware-soak",
                    "--write-baseline", str(out_baseline),
                    "--provenance-commit-sha", "25c1f4ddf9ed6700557d7abf6aa10fec586e92cb",
                    "--provenance-timestamp-utc", "2026-12-26T00:00:00Z",
                    "--provenance-device-profile", "redfin-api34",
                    "--provenance-gpu-mode", "hardware_vulkan_gles",
                ])
            self.assertEqual(rc, 0)
            self.assertTrue(out_baseline.is_file())

            # 2. Emulator functional report fails and refuses to write baseline even with --allow-ceiling-breach-candidate.
            emu_dir = root / "emu"
            emu_dir.mkdir()
            (emu_dir / "thermal-stability-report-filament.json").write_text(
                json.dumps(_hardware_report(
                    soakClassification="emulator_functional",
                    isSoftwareEmulator=True,
                    enforceStrictHardwarePacingGate=False,
                    viewportWidthPx=512,
                    viewportHeightPx=512,
                    phaseSampleCount=12,
                    phaseSampleIntervalMs=350,
                    phaseSamplingWindowMs=3850,
                )),
                encoding="utf-8",
            )
            (emu_dir / "thermal-stability-diagnostics-filament-nominal.json").write_text(
                json.dumps(_valid_diagnostics_snapshot()), encoding="utf-8"
            )
            emu_out = root / "emu_baseline.json"
            emu_stderr = io.StringIO()
            with contextlib.redirect_stdout(io.StringIO()), contextlib.redirect_stderr(emu_stderr):
                rc_emu = verifier.main([
                    "--results-dir", str(emu_dir),
                    "--require-hardware-soak",
                    "--write-baseline", str(emu_out),
                    "--allow-ceiling-breach-candidate",
                ])
            self.assertEqual(rc_emu, 1)
            self.assertFalse(emu_out.exists())
            err_text = emu_stderr.getvalue()
            self.assertIn("soakClassification", err_text)
            self.assertIn("512x512", err_text)
            self.assertIn("phaseSampleCount", err_text)

            # 3. usedSoftwareGlFallback=True fails under --require-hardware-soak.
            _, sw_errors = verifier.validate_report_payload(
                _hardware_report(usedSoftwareGlFallback=True),
                "sw.json",
                require_hardware_soak=True,
            )
            self.assertTrue(any("usedSoftwareGlFallback=True" in e for e in sw_errors), sw_errors)

            # 4. 512x512 viewport fails under --require-hardware-soak even if classification is hardware_soak.
            _, vp_errors = verifier.validate_report_payload(
                _hardware_report(viewportWidthPx=512, viewportHeightPx=512),
                "vp.json",
                require_hardware_soak=True,
            )
            self.assertTrue(any("512x512" in e for e in vp_errors), vp_errors)

            # 5. Summary validation rejects missing soakClassification and missing usedSoftwareGlFallback.
            missing_summary = _hardware_report()
            missing_summary.pop("soakClassification", None)
            missing_summary.pop("usedSoftwareGlFallback", None)
            _, missing_summary_errors = verifier.validate_report_payload(
                missing_summary,
                "missing_summary.json",
                require_hardware_soak=True,
            )
            self.assertTrue(
                any("soakClassification" in e for e in missing_summary_errors),
                missing_summary_errors,
            )
            self.assertTrue(
                any("usedSoftwareGlFallback=None" in e for e in missing_summary_errors),
                missing_summary_errors,
            )

            # 6. Live soak validation accepts explicit physical hardware flags and rejects missing ones.
            valid_live = self._valid_live_soak_report("filament-vulkan")
            valid_live["soakClassification"] = "hardware_soak"
            valid_live["usedSoftwareGlFallback"] = False
            _, valid_live_errors = verifier.validate_live_soak_report_payload(
                valid_live,
                "live_ok.json",
                require_hardware_soak=True,
            )
            self.assertEqual(valid_live_errors, [])

            missing_live = self._valid_live_soak_report("filament-vulkan")
            missing_live.pop("soakClassification", None)
            missing_live.pop("usedSoftwareGlFallback", None)
            _, missing_live_errors = verifier.validate_live_soak_report_payload(
                missing_live,
                "live_missing.json",
                require_hardware_soak=True,
            )
            self.assertTrue(
                any("soakClassification" in e for e in missing_live_errors),
                missing_live_errors,
            )
            self.assertTrue(
                any("usedSoftwareGlFallback=None" in e for e in missing_live_errors),
                missing_live_errors,
            )

    def test_workload_contract_validation_for_reports_live_soak_and_baselines(self) -> None:
        # 1. Thermal stability report missing workloadContract fails.
        no_contract = _valid_report("filament")
        no_contract.pop("workloadContract", None)
        _, no_contract_errors = verifier.validate_report_payload(no_contract, "no_contract.json")
        self.assertTrue(any("workloadContract" in e for e in no_contract_errors), no_contract_errors)

        # 2. Thermal stability report with wrong tierId fails.
        wrong_tier = _valid_report("filament")
        wrong_tier["workloadContract"] = baseline_common.build_report_workload_contract("dense-pbr")
        _, wrong_tier_errors = verifier.validate_report_payload(wrong_tier, "wrong_tier.json")
        self.assertTrue(any("workloadContract.tierId" in e for e in wrong_tier_errors), wrong_tier_errors)

        # 3. Live soak report missing workloadContract or wrong tierFingerprint fails.
        live_no_contract = self._valid_live_soak_report("filament-vulkan")
        live_no_contract.pop("workloadContract", None)
        _, live_missing_errors = verifier.validate_live_soak_report_payload(
            live_no_contract, "live_no_contract.json"
        )
        self.assertTrue(any("workloadContract" in e for e in live_missing_errors), live_missing_errors)

        live_bad_fp = self._valid_live_soak_report("filament-vulkan")
        live_bad_fp["workloadContract"]["tierFingerprint"] = "f" * 64
        _, live_fp_errors = verifier.validate_live_soak_report_payload(live_bad_fp, "live_bad_fp.json")
        self.assertTrue(any("tierFingerprint" in e for e in live_fp_errors), live_fp_errors)

        # 4. Baseline validation enforces workloadContract and pendingCalibration.
        baseline_path = os.path.join(os.path.dirname(__file__), "thermal_stability_baseline.json")
        baseline_doc = verifier.load_baseline(baseline_path)
        assert baseline_doc is not None

        no_base_contract = json.loads(json.dumps(baseline_doc))
        no_base_contract.pop("workloadContract", None)
        with self.assertRaisesRegex(ValueError, "workloadContract"):
            verifier.validate_baseline_document(no_base_contract, "no_base_contract.json")

        canonical = baseline_common.load_canonical_workload_contract()
        stale_pending = json.loads(json.dumps(baseline_doc))
        stale_pending["workloadContract"]["manifestSha256"] = "0" * 64
        stale_pending["workloadContract"]["pendingCalibration"] = {
            "reason": "Stale target",
            "targetManifestSha256": "3" * 64,
            "targetTierFingerprints": {
                "teleport-churn": canonical["tierFingerprints"]["teleport-churn"],
                "dense-pbr": canonical["tierFingerprints"]["dense-pbr"],
                "region-crossing": canonical["tierFingerprints"]["region-crossing"],
            },
        }
        with self.assertRaisesRegex(ValueError, "is stale"):
            verifier.validate_baseline_document(stale_pending, "stale_pending.json")

        redundant_pending = json.loads(json.dumps(baseline_doc))
        redundant_pending["workloadContract"] = baseline_common.build_baseline_workload_contract(
            verifier.REQUIRED_BASELINE_WORKLOAD_TIERS
        )
        redundant_pending["workloadContract"]["pendingCalibration"] = {
            "reason": "Should be removed once refreshed",
            "targetManifestSha256": canonical["manifestSha256"],
            "targetTierFingerprints": {
                "teleport-churn": canonical["tierFingerprints"]["teleport-churn"],
                "dense-pbr": canonical["tierFingerprints"]["dense-pbr"],
                "region-crossing": canonical["tierFingerprints"]["region-crossing"],
            },
        }
        with self.assertRaisesRegex(ValueError, "stale 'pendingCalibration'"):
            verifier.validate_baseline_document(redundant_pending, "redundant_pending.json")

        # Omitting region-crossing without pendingCalibration fails closed.
        missing_region_crossing = json.loads(json.dumps(baseline_doc))
        missing_region_crossing["workloadContract"] = baseline_common.build_baseline_workload_contract(
            ("teleport-churn", "dense-pbr")
        )
        with self.assertRaisesRegex(ValueError, "missing required tier 'region-crossing'"):
            verifier.validate_baseline_document(missing_region_crossing, "missing_region_crossing.json")

        # build_baseline_document emits all three required tiers.
        filament_summary, filament_errors = verifier.validate_report_payload(
            _valid_report("filament"), "report-filament.json"
        )
        self.assertEqual(filament_errors, [])
        assert filament_summary is not None
        built_baseline = verifier.build_baseline_document(
            [filament_summary],
            existing_baseline=baseline_doc,
            provenance_commit_sha="5d3ebb93ee28b4521556ad9e51380f4435b723e6",
            provenance_timestamp_utc="2026-12-21T19:38:16Z",
        )
        self.assertEqual(
            set(built_baseline["workloadContract"]["tierFingerprints"].keys()),
            {"teleport-churn", "dense-pbr", "region-crossing"},
        )
        verifier.validate_baseline_document(built_baseline, "built_baseline.json")

        # Both committed thermal stability baselines pass validation while pendingCalibration is active.
        for committed_name in (
            "thermal_stability_baseline.json",
            "thermal_stability_baseline_physical.json",
        ):
            committed_path = os.path.join(os.path.dirname(__file__), committed_name)
            loaded = verifier.load_baseline(committed_path)
            self.assertIsNotNone(loaded)

    def test_texture_dimensions_validation_for_stability_and_live_soak_reports(self) -> None:
        # 1. Thermal stability report: optional when absent, valid when present.
        legacy_report = _valid_report("filament")
        legacy_report.pop("textureSizePx", None)
        legacy_report.pop("textureDimensionsPx", None)
        _, legacy_errors = verifier.validate_report_payload(legacy_report, "legacy.json")
        self.assertEqual(legacy_errors, [])

        constrained_report = _valid_report("filament")
        constrained_report["textureSizePx"] = 128
        constrained_report["textureDimensionsPx"] = [128]
        _, constrained_errors = verifier.validate_report_payload(constrained_report, "constrained.json")
        self.assertEqual(constrained_errors, [])

        canonical_report = _valid_report("filament")
        canonical_report["textureSizePx"] = 256
        canonical_report["textureDimensionsPx"] = [256, 512]
        _, canonical_errors = verifier.validate_report_payload(canonical_report, "canonical.json")
        self.assertEqual(canonical_errors, [])

        # 2. Thermal stability report: invalid list or missing textureSizePx membership fails.
        for bad_dims in ([], [0], [-128], [True], "256"):
            bad_report = _valid_report("filament")
            bad_report["textureSizePx"] = 256
            bad_report["textureDimensionsPx"] = bad_dims
            _, bad_errors = verifier.validate_report_payload(bad_report, "bad_dims.json")
            self.assertTrue(any("textureDimensionsPx" in e for e in bad_errors), bad_errors)

        mismatch_report = _valid_report("filament")
        mismatch_report["textureSizePx"] = 128
        mismatch_report["textureDimensionsPx"] = [256, 512]
        _, mismatch_errors = verifier.validate_report_payload(mismatch_report, "mismatch.json")
        self.assertTrue(any("must contain textureSizePx 128" in e for e in mismatch_errors), mismatch_errors)

        # 3. Hardware soak requires canonical tier dimensions when textureDimensionsPx is present.
        hw_report = _valid_report("filament-vulkan")
        hw_report.update({
            "executionProfile": "physical_device",
            "soakClassification": "hardware_soak",
            "usedSoftwareGlFallback": False,
            "thermalOverrideActive": True,
            "viewportWidthPx": 1080,
            "viewportHeightPx": 2400,
            "enforceStrictHardwarePacingGate": True,
            "isSoftwareEmulator": False,
            "phaseSampleCount": 24,
            "phaseSampleIntervalMs": 500,
            "phaseSamplingWindowMs": 11500,
            "textureSizePx": 256,
            "textureDimensionsPx": [256, 512],
        })
        _, hw_ok_errors = verifier.validate_report_payload(
            hw_report, "hw_ok.json", require_hardware_soak=True
        )
        self.assertEqual(hw_ok_errors, [])

        hw_capped = json.loads(json.dumps(hw_report))
        hw_capped["textureSizePx"] = 128
        hw_capped["textureDimensionsPx"] = [128]
        _, hw_capped_errors = verifier.validate_report_payload(
            hw_capped, "hw_capped.json", require_hardware_soak=True
        )
        self.assertTrue(
            any("expected textureDimensionsPx=[256, 512]" in e for e in hw_capped_errors),
            hw_capped_errors,
        )

        # 4. Live soak workload.textureDimensionsPx validation.
        live_ok = self._valid_live_soak_report("filament-vulkan")
        live_ok["soakClassification"] = "hardware_soak"
        live_ok["usedSoftwareGlFallback"] = False
        live_ok["workload"]["textureSizePx"] = 256
        live_ok["workload"]["textureDimensionsPx"] = [256, 512]
        _, live_ok_errors = verifier.validate_live_soak_report_payload(
            live_ok, "live_ok.json", require_hardware_soak=True
        )
        self.assertEqual(live_ok_errors, [])

        live_mismatch = json.loads(json.dumps(live_ok))
        live_mismatch["workload"]["textureSizePx"] = 128
        _, live_mismatch_errors = verifier.validate_live_soak_report_payload(
            live_mismatch, "live_mismatch.json"
        )
        self.assertTrue(
            any("must contain textureSizePx 128" in e for e in live_mismatch_errors),
            live_mismatch_errors,
        )

        live_hw_capped = json.loads(json.dumps(live_ok))
        live_hw_capped["workload"]["textureSizePx"] = 128
        live_hw_capped["workload"]["textureDimensionsPx"] = [128]
        _, live_hw_capped_errors = verifier.validate_live_soak_report_payload(
            live_hw_capped, "live_hw_capped.json", require_hardware_soak=True
        )
        self.assertTrue(
            any("expected textureDimensionsPx=[256, 512]" in e for e in live_hw_capped_errors),
            live_hw_capped_errors,
        )

    def test_region_crossing_thermal_report_discovered_and_validated(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            crossing_report = _valid_report("filament")
            crossing_report["workloadContract"] = baseline_common.build_report_workload_contract("region-crossing")
            with open(
                os.path.join(tmp, "thermal-stability-region-crossing-report-filament.json"),
                "w",
                encoding="utf-8",
            ) as fh:
                json.dump(crossing_report, fh)
            with open(
                os.path.join(tmp, "thermal-stability-region-crossing-diagnostics-filament-nominal.json"),
                "w",
                encoding="utf-8",
            ) as fh:
                json.dump(_valid_diagnostics_snapshot(), fh)
            summaries, diag_count, errors = verifier.verify_directory(tmp)
            self.assertEqual(errors, [])
            self.assertEqual(len(summaries), 1)
            self.assertEqual(summaries[0]["workloadTierId"], "region-crossing")
            self.assertEqual(summaries[0]["baselineKey"], "filament::region-crossing")
            self.assertEqual(diag_count, 1)

    def test_mixed_tier_directory_preserves_composite_keys_in_baseline_and_summary(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            teleport_report = _valid_report("filament", nominal_final_ema=12.5, nominal_max_ema=18.0)
            crossing_report = _valid_report("filament", nominal_final_ema=19.5, nominal_max_ema=26.0)
            crossing_report["workloadContract"] = baseline_common.build_report_workload_contract("region-crossing")

            with open(os.path.join(tmp, "thermal-stability-report-filament.json"), "w", encoding="utf-8") as fh:
                json.dump(teleport_report, fh)
            with open(
                os.path.join(tmp, "thermal-stability-region-crossing-report-filament.json"),
                "w",
                encoding="utf-8",
            ) as fh:
                json.dump(crossing_report, fh)
            with open(
                os.path.join(tmp, "thermal-stability-diagnostics-filament-nominal.json"),
                "w",
                encoding="utf-8",
            ) as fh:
                json.dump(_valid_diagnostics_snapshot(), fh)

            out_baseline = os.path.join(tmp, "candidate_baseline.json")
            summary_file = os.path.join(tmp, "summary.md")
            rc = verifier.main([
                "--results-dir",
                tmp,
                "--write-baseline",
                out_baseline,
                "--provenance-commit-sha",
                "a" * 40,
                "--provenance-timestamp-utc",
                "2026-12-30T00:00:00Z",
                "--summary-file",
                summary_file,
            ])
            self.assertEqual(rc, 0)

            generated = verifier.load_baseline(out_baseline)
            assert generated is not None
            self.assertEqual(sorted(generated["backends"].keys()), ["filament", "filament::region-crossing"])
            self.assertIn("region-crossing", generated["workloadContract"]["tierFingerprints"])
            self.assertAlmostEqual(
                generated["backends"]["filament"]["phases"]["nominal"]["finalEmaFrameTimeMs"],
                12.5,
                places=2,
            )
            self.assertAlmostEqual(
                generated["backends"]["filament::region-crossing"]["phases"]["nominal"]["finalEmaFrameTimeMs"],
                19.5,
                places=2,
            )

            summary_md = Path(summary_file).read_text(encoding="utf-8")
            self.assertIn("| `filament` |", summary_md)
            self.assertIn("| `filament::region-crossing` |", summary_md)

    def test_region_crossing_max_pacing_ratio_and_regression_isolation(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            teleport_report = _valid_report("filament", nominal_final_ema=12.5, nominal_max_ema=18.0)
            crossing_report = _valid_report("filament", nominal_final_ema=20.0, nominal_max_ema=26.0)
            crossing_report["workloadContract"] = baseline_common.build_report_workload_contract("region-crossing")
            # Override nominal phase pacing so crossing ratio (~1.44) exceeds teleport ceiling (1.10)
            # while staying below region-crossing ceiling (1.80).
            crossing_report["phases"][0] = _valid_phase(
                "nominal",
                "FULL",
                "NONE",
                0.25,
                "NORMAL",
                False,
                final_ema_ms=24.0,
                max_ema_ms=28.0,
                target_ms=16.67,
                max_allowed_pacing_ratio=1.80,
                jank_percent=2.0,
                p95_ms=26.0,
            )

            with open(os.path.join(tmp, "thermal-stability-report-filament.json"), "w", encoding="utf-8") as fh:
                json.dump(teleport_report, fh)
            with open(
                os.path.join(tmp, "thermal-stability-region-crossing-report-filament.json"),
                "w",
                encoding="utf-8",
            ) as fh:
                json.dump(crossing_report, fh)
            with open(
                os.path.join(tmp, "thermal-stability-diagnostics-filament-nominal.json"),
                "w",
                encoding="utf-8",
            ) as fh:
                json.dump(_valid_diagnostics_snapshot(), fh)

            summaries_initial, _, init_errors = verifier.verify_directory(tmp)
            self.assertEqual(init_errors, [])
            baseline = verifier.build_baseline_document(
                summaries_initial,
                provenance_commit_sha="b" * 40,
                provenance_timestamp_utc="2026-12-30T00:00:00Z",
            )
            baseline["backends"]["filament"]["phases"]["nominal"]["maxPacingRatio"] = 1.10
            baseline["backends"]["filament::region-crossing"]["phases"]["nominal"]["maxPacingRatio"] = 1.80

            # Both tiers pass against their respective ceilings and baselines.
            ok_summaries, _, ok_errors, ok_warnings, _ = verifier.verify_directory_with_baseline(
                tmp,
                baseline=baseline,
            )
            self.assertEqual(ok_errors, [])
            self.assertEqual(ok_warnings, [])
            self.assertTrue(all(s["passed"] for s in ok_summaries))

            # Regressing only region-crossing fails only filament::region-crossing, leaving filament passing.
            regressed_crossing = json.loads(json.dumps(crossing_report))
            regressed_crossing["phases"][0] = _valid_phase(
                "nominal",
                "FULL",
                "NONE",
                0.25,
                "NORMAL",
                False,
                final_ema_ms=42.0,
                max_ema_ms=48.0,
                target_ms=16.67,
                max_allowed_pacing_ratio=3.0,
                jank_percent=2.0,
                p95_ms=45.0,
            )
            with open(
                os.path.join(tmp, "thermal-stability-region-crossing-report-filament.json"),
                "w",
                encoding="utf-8",
            ) as fh:
                json.dump(regressed_crossing, fh)

            reg_summaries, _, reg_errors, _, _ = verifier.verify_directory_with_baseline(
                tmp,
                baseline=baseline,
            )
            self.assertTrue(any("filament::region-crossing" in err for err in reg_errors), reg_errors)
            self.assertFalse(any("in filament phase=" in err for err in reg_errors), reg_errors)
            by_key = {s["baselineKey"]: s for s in reg_summaries}
            self.assertTrue(by_key["filament"]["passed"])
            self.assertFalse(by_key["filament::region-crossing"]["passed"])

    def test_validate_baseline_rejects_blinding_noise_floor_and_handles_zero_jank_and_opt_out(self) -> None:
        baseline_path = os.path.join(os.path.dirname(__file__), "thermal_stability_baseline_physical.json")
        valid_doc = json.loads(Path(baseline_path).read_text(encoding="utf-8"))

        # Blinding minDeltaRelCap (>= softThresholdPct 15%) with oversized minDeltaAbs is rejected.
        blinding = json.loads(json.dumps(valid_doc))
        blinding["defaults"]["minDeltaRelCap"] = 0.20
        blinding["defaults"]["minDeltaAbs"]["jankPercent"] = 5.0
        with self.assertRaisesRegex(ValueError, "jankPercent.*blinding effective noise floor"):
            verifier.validate_baseline_document(blinding)

        # Explicit per-metric opt-out allows it.
        opted_out = json.loads(json.dumps(blinding))
        opted_out["defaults"]["allowUncappedNoiseFloorByMetric"] = {"jankPercent": True}
        verifier.validate_baseline_document(opted_out)

        # Zero jankPercent baseline is permitted even with positive minDeltaAbs.
        zero_jank = json.loads(json.dumps(valid_doc))
        zero_jank["backends"]["filament"]["phases"]["nominal"]["jankPercent"] = 0.0
        verifier.validate_baseline_document(zero_jank)

    def test_build_baseline_document_preserves_min_delta_rel_cap(self) -> None:
        baseline_path = os.path.join(os.path.dirname(__file__), "thermal_stability_baseline.json")
        existing = verifier.load_baseline(baseline_path)
        assert existing is not None
        existing["defaults"]["minDeltaRelCap"] = 0.07

        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            (root / "thermal-stability-report-filament.json").write_text(
                json.dumps(_valid_report("filament")),
                encoding="utf-8",
            )
            (root / "thermal-stability-diagnostics-filament-throttling.json").write_text(
                json.dumps(_valid_diagnostics_snapshot()),
                encoding="utf-8",
            )
            summaries, _, errors = verifier.verify_directory(str(root))
            self.assertEqual(errors, [])
            built = verifier.build_baseline_document(
                summaries,
                existing_baseline=existing,
                provenance_commit_sha="e" * 40,
                provenance_timestamp_utc="2026-12-30T00:00:00Z",
            )
            self.assertEqual(built["defaults"]["minDeltaRelCap"], 0.07)
            verifier.validate_baseline_document(built)

    def test_committed_physical_baseline_catches_synthetic_jank_and_p95_regressions(self) -> None:
        baseline_path = os.path.join(os.path.dirname(__file__), "thermal_stability_baseline_physical.json")
        baseline = verifier.load_baseline(baseline_path)
        assert baseline is not None

        fil_nom = baseline["backends"]["filament"]["phases"]["nominal"]
        gles_nom = baseline["backends"]["gles"]["phases"]["nominal"]
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            fil_report = _valid_report("filament")
            # Match baseline on all phases, then inject +49% jankPercent and +40% p95Ms on nominal.
            for idx, phase_name in enumerate(verifier.EXPECTED_PHASES):
                base_phase = baseline["backends"]["filament"]["phases"][phase_name]
                jank = base_phase["jankPercent"] * (1.49 if phase_name == "nominal" else 1.0)
                p95 = base_phase["p95Ms"] * (1.40 if phase_name == "nominal" else 1.0)
                fil_report["phases"][idx] = _valid_phase(
                    phase_name,
                    fil_report["phases"][idx]["budgetTier"],
                    fil_report["phases"][idx]["thermalPressure"],
                    fil_report["phases"][idx]["thermalHeadroom"],
                    fil_report["phases"][idx]["thermalHeadroomTier"],
                    fil_report["phases"][idx]["preferPowerEfficiency"],
                    final_ema_ms=base_phase["finalEmaFrameTimeMs"],
                    max_ema_ms=base_phase["maxEmaFrameTimeMs"],
                    target_ms=base_phase["finalEmaFrameTimeMs"] / base_phase["pacingRatio"],
                    max_allowed_pacing_ratio=base_phase["maxPacingRatio"],
                    jank_percent=jank,
                    p95_ms=p95,
                )
            gles_report = _valid_report("gles")
            for idx, phase_name in enumerate(verifier.EXPECTED_PHASES):
                base_phase = baseline["backends"]["gles"]["phases"][phase_name]
                gles_report["phases"][idx] = _valid_phase(
                    phase_name,
                    gles_report["phases"][idx]["budgetTier"],
                    gles_report["phases"][idx]["thermalPressure"],
                    gles_report["phases"][idx]["thermalHeadroom"],
                    gles_report["phases"][idx]["thermalHeadroomTier"],
                    gles_report["phases"][idx]["preferPowerEfficiency"],
                    final_ema_ms=base_phase["finalEmaFrameTimeMs"],
                    max_ema_ms=base_phase["maxEmaFrameTimeMs"],
                    target_ms=base_phase["finalEmaFrameTimeMs"] / base_phase["pacingRatio"],
                    max_allowed_pacing_ratio=base_phase["maxPacingRatio"],
                    jank_percent=base_phase["jankPercent"],
                    p95_ms=base_phase["p95Ms"],
                )
            (root / "thermal-stability-report-filament.json").write_text(json.dumps(fil_report), encoding="utf-8")
            (root / "thermal-stability-report-gles.json").write_text(json.dumps(gles_report), encoding="utf-8")
            (root / "thermal-stability-diagnostics-filament-throttling.json").write_text(
                json.dumps(_valid_diagnostics_snapshot()),
                encoding="utf-8",
            )
            _, _, errors, _, comparison = verifier.verify_directory_with_baseline(str(root), baseline=baseline)
            by_key = {row["key"]: row["status"] for row in comparison["rows"]}
            self.assertEqual(by_key["filament::nominal::jankPercent"], verifier.STATUS_FAIL)
            self.assertEqual(by_key["filament::nominal::p95Ms"], verifier.STATUS_FAIL)
            self.assertTrue(any("metric=jankPercent" in e for e in errors), errors)
            self.assertTrue(any("metric=p95Ms" in e for e in errors), errors)

    def test_phased_report_rejects_peak_pacing_jank_and_p95_budget_breaches(self) -> None:
        # Healthy finalEma (12.5ms, ratio=0.75x) but mid-phase peak EMA spike (50.0ms, peak=3.00x > 2.50x),
        # high jankPercent (32.0% > 25.0%), and high p95Ms (70.0ms > 55.0ms).
        breach_report = _valid_report(
            "filament",
            nominal_final_ema=12.5,
            nominal_max_ema=50.0,
            nominal_jank_percent=32.0,
            nominal_p95_ms=70.0,
        )
        _, errors = verifier.validate_report_payload(breach_report, "phased_breach.json")
        self.assertTrue(any("exceeds maxPeakPacingRatio 2.50" in e for e in errors), errors)
        self.assertTrue(any("exceeds maxJankPercent 25.00%" in e for e in errors), errors)
        self.assertTrue(any("exceeds maxP95FrameTimeMs 55.00ms" in e for e in errors), errors)

        # Software emulator profile allows wider peak/jank/p95 budgets (4.50x, 55%, 220ms)
        # while still rejecting breaches above emulator limits.
        emu_ok = _valid_report(
            "filament",
            nominal_final_ema=12.5,
            nominal_max_ema=60.0,  # 60.0 / 16.67 = 3.60x <= 4.50x
            nominal_jank_percent=35.0,
            nominal_p95_ms=150.0,
        )
        emu_ok["executionProfile"] = "software_emulator"
        emu_ok["isSoftwareEmulator"] = True
        _, emu_ok_errors = verifier.validate_report_payload(emu_ok, "emu_ok.json")
        self.assertEqual(emu_ok_errors, [])

        emu_breach = _valid_report(
            "filament",
            nominal_final_ema=12.5,
            nominal_max_ema=85.0,  # 85.0 / 16.67 = 5.10x > 4.50x
            nominal_jank_percent=65.0,
            nominal_p95_ms=260.0,
        )
        emu_breach["executionProfile"] = "software_emulator"
        emu_breach["isSoftwareEmulator"] = True
        _, emu_breach_errors = verifier.validate_report_payload(emu_breach, "emu_breach.json")
        self.assertTrue(any("exceeds maxPeakPacingRatio 4.50" in e for e in emu_breach_errors), emu_breach_errors)
        self.assertTrue(any("exceeds maxJankPercent 55.00%" in e for e in emu_breach_errors), emu_breach_errors)
        self.assertTrue(any("exceeds maxP95FrameTimeMs 220.00ms" in e for e in emu_breach_errors), emu_breach_errors)

    def test_live_soak_report_rejects_zero_teleports_peak_spike_jank_and_tail_latency(self) -> None:
        bad_live = self._valid_live_soak_report(
            final_ema_ms=15.2,
            max_ema_ms=48.0,  # 48.0 / 16.67 = 2.88x > 2.50x
            target_ms=16.67,
        )
        bad_live["teleportsCompleted"] = 0
        bad_live["framePacing"]["jankPercent"] = 30.0
        bad_live["framePacing"]["p95Ms"] = 65.0
        bad_live["framePacing"]["p99Ms"] = 95.0

        _, errors = verifier.validate_live_soak_report_payload(bad_live, "live_breach.json")
        self.assertTrue(any("teleportsCompleted 0 is below minimum 1" in e for e in errors), errors)
        self.assertTrue(any("peakPacingRatio" in e and "exceeds maxPeakPacingRatio 2.50" in e for e in errors), errors)
        self.assertTrue(any("jankPercent 30.00% exceeds maxJankPercent 25.00%" in e for e in errors), errors)
        self.assertTrue(any("p95Ms 65.00ms exceeds maxP95FrameTimeMs 55.00ms" in e for e in errors), errors)
        self.assertTrue(any("p99Ms 95.00ms exceeds maxP99FrameTimeMs 85.00ms" in e for e in errors), errors)

        # In refresh candidate mode, soft budget/teleport breaches downgrade to warnings.
        breach_warnings: list[str] = []
        _, candidate_errors = verifier.validate_live_soak_report_payload(
            bad_live,
            "live_breach.json",
            allow_ceiling_breach_candidate=True,
            breach_warnings_out=breach_warnings,
        )
        self.assertEqual(candidate_errors, [])
        self.assertTrue(any("teleportsCompleted 0" in w for w in breach_warnings), breach_warnings)
        self.assertTrue(any("peakPacingRatio" in w for w in breach_warnings), breach_warnings)

    def test_live_soak_baseline_regression_checks_against_physical_baseline(self) -> None:
        baseline_path = os.path.join(os.path.dirname(__file__), "thermal_stability_baseline_physical.json")
        baseline = verifier.load_baseline(baseline_path)
        assert baseline is not None

        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            # Include valid phased reports for both physical baseline backends.
            (root / "thermal-stability-report-filament.json").write_text(
                json.dumps(_valid_report("filament")), encoding="utf-8"
            )
            (root / "thermal-stability-report-gles.json").write_text(
                json.dumps(_valid_report("gles")), encoding="utf-8"
            )
            (root / "thermal-stability-diagnostics-filament-nominal.json").write_text(
                json.dumps(_valid_diagnostics_snapshot()), encoding="utf-8"
            )

            # 1) Healthy live soak report passes against physical baseline.
            healthy_live = self._valid_live_soak_report("filament-vulkan")
            (root / "thermal-live-soak-report-filament-vulkan.json").write_text(
                json.dumps(healthy_live), encoding="utf-8"
            )
            _, _, ok_errors, _, ok_comp = verifier.verify_directory_with_baseline(
                str(root),
                baseline=baseline,
            )
            self.assertEqual(ok_errors, [])
            self.assertTrue(ok_comp["liveSoakSummaries"][0]["passed"])
            ok_by_key = {row["key"]: row["status"] for row in ok_comp["rows"]}
            self.assertIn("filament-vulkan::live_soak::finalEmaFrameTimeMs", ok_by_key)

            # 2) Regressed live soak report (still under absolute caps: final=31ms/16.67=1.86x <= 2.0x,
            #    max=41ms/16.67=2.46x <= 2.5x, p95=48ms <= 55ms, jank=22% <= 25%) breaches physical
            #    baseline hardThresholdPct (+35% vs filament elevated baseline 22.0ms / 32.0ms / 15.0%).
            regressed_live = self._valid_live_soak_report(
                "filament-vulkan",
                final_ema_ms=31.0,
                max_ema_ms=41.0,
                target_ms=16.67,
            )
            regressed_live["framePacing"]["jankPercent"] = 22.0
            regressed_live["framePacing"]["p95Ms"] = 48.0
            (root / "thermal-live-soak-report-filament-vulkan.json").write_text(
                json.dumps(regressed_live), encoding="utf-8"
            )
            _, _, reg_errors, _, reg_comp = verifier.verify_directory_with_baseline(
                str(root),
                baseline=baseline,
            )
            self.assertTrue(
                any("Hard live-soak thermal pacing regression" in e and "metric=finalEmaFrameTimeMs" in e for e in reg_errors),
                reg_errors,
            )
            self.assertTrue(
                any("Hard live-soak thermal pacing regression" in e and "metric=p95Ms" in e for e in reg_errors),
                reg_errors,
            )
            self.assertFalse(reg_comp["liveSoakSummaries"][0]["passed"])


    def test_discovers_orchestrator_isolated_thermal_reports_and_diagnostics(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            fil_dir = root / "debugAndroidTest" / "pixel6Api34Atd" / "test_filament"
            gles_dir = root / "debugAndroidTest" / "pixel6Api34Atd" / "test_gles"
            fil_dir.mkdir(parents=True, exist_ok=True)
            gles_dir.mkdir(parents=True, exist_ok=True)
            (fil_dir / "thermal-stability-report-filament.json").write_text(
                json.dumps(_valid_report("filament")),
                encoding="utf-8",
            )
            (fil_dir / "thermal-stability-diagnostics-filament-throttling.json").write_text(
                json.dumps(_valid_diagnostics_snapshot()),
                encoding="utf-8",
            )
            (gles_dir / "thermal-stability-report-gles.json").write_text(
                json.dumps(_valid_report("gles")),
                encoding="utf-8",
            )
            (gles_dir / "thermal-stability-diagnostics-gles-throttling.json").write_text(
                json.dumps(_valid_diagnostics_snapshot()),
                encoding="utf-8",
            )
            summaries, diag_count, errors = verifier.verify_directory(str(root))
            self.assertEqual(errors, [])
            self.assertEqual(diag_count, 2)
            self.assertEqual(sorted(s["backend"] for s in summaries), ["filament", "gles"])

    @staticmethod
    def _valid_preset_coordination_report(
        *,
        step_down_hold_ms: int = verifier.EXPECTED_PRESET_STEP_DOWN_HOLD_MS,
        cooldown_hold_ms: int = verifier.EXPECTED_PRESET_COOLDOWN_HOLD_MS,
        oscillation_count: int = verifier.EXPECTED_PRESET_OSCILLATION_COUNT,
    ) -> dict:
        return {
            "stepDownHoldMs": step_down_hold_ms,
            "cooldownHoldMs": cooldown_hold_ms,
            "optInGatingVerified": True,
            "briefSpikeRejected": True,
            "balancedToStrictVerified": True,
            "strictToUltraVerified": True,
            "cooldownHoldVerified": True,
            "savedWifiPrefsPreserved": True,
            "presetTransitions": list(verifier.EXPECTED_PRESET_TRANSITIONS),
            "oscillationCount": oscillation_count,
        }

    def test_build_baseline_document_preserves_existing_live_soak_when_absent(self) -> None:
        existing_live_soak = {
            "finalEmaFrameTimeMs": 17.5,
            "maxEmaFrameTimeMs": 22.0,
            "pacingRatio": 1.05,
            "jankPercent": 3.5,
            "p95Ms": 24.0,
            "p99Ms": 30.0,
            "maxPacingRatio": 2.0,
            "maxPeakPacingRatio": 2.5,
            "maxJankPercent": 25.0,
            "maxP95FrameTimeMs": 55.0,
            "maxP99FrameTimeMs": 85.0,
        }
        existing_baseline = {
            "schemaVersion": 1,
            "warnThresholdPct": 15.0,
            "hardThresholdPct": 35.0,
            "backends": {
                "filament": {
                    "phases": {},
                    "liveSoak": existing_live_soak,
                }
            },
        }
        summary, errors = verifier.validate_report_payload(_valid_report("filament"), "filament.json")
        self.assertEqual(errors, [])
        assert summary is not None

        doc = verifier.build_baseline_document(
            [summary],
            existing_baseline=existing_baseline,
            provenance_commit_sha="a" * 40,
            provenance_run_id="123456789",
            provenance_workflow="thermal-stability",
        )
        self.assertEqual(doc["backends"]["filament"]["liveSoak"], existing_live_soak)
        with tempfile.TemporaryDirectory() as tmp:
            baseline_file = Path(tmp) / "baseline.json"
            baseline_file.write_text(json.dumps(doc), encoding="utf-8")
            loaded = verifier.load_baseline(str(baseline_file))
            assert loaded is not None
            self.assertEqual(loaded["backends"]["filament"]["liveSoak"], existing_live_soak)

    def test_require_hardware_soak_write_baseline_emits_and_loads_live_soak(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            for backend in ("filament", "gles"):
                report = _valid_report(backend)
                report["usedSoftwareGlFallback"] = False
                report["isSoftwareEmulator"] = False
                report["enforceStrictHardwarePacingGate"] = True
                report["executionProfile"] = "physical_hardware"
                report["soakClassification"] = verifier.HARDWARE_SOAK_CLASSIFICATION
                report["viewportWidthPx"] = 1080
                report["viewportHeightPx"] = 2400
                report["phaseSampleCount"] = verifier.HARDWARE_MIN_PHASE_SAMPLE_COUNT
                report["phaseSampleIntervalMs"] = verifier.HARDWARE_MIN_PHASE_SAMPLE_INTERVAL_MS
                report["phaseSamplingWindowMs"] = verifier.HARDWARE_MIN_PHASE_SAMPLING_WINDOW_MS
                (root / f"thermal-stability-report-{backend}.json").write_text(
                    json.dumps(report), encoding="utf-8"
                )
            (root / "thermal-stability-diagnostics-filament-nominal.json").write_text(
                json.dumps(_valid_diagnostics_snapshot()), encoding="utf-8"
            )

            fil_live = self._valid_live_soak_report(
                "filament-vulkan",
                final_ema_ms=16.2,
                max_ema_ms=21.4,
                target_ms=16.67,
            )
            fil_live["usedSoftwareGlFallback"] = False
            fil_live["isSoftwareEmulator"] = False
            fil_live["soakClassification"] = verifier.HARDWARE_SOAK_CLASSIFICATION
            fil_live["viewportWidthPx"] = 1080
            fil_live["viewportHeightPx"] = 2400
            fil_live["framePacing"]["jankPercent"] = 2.8
            fil_live["framePacing"]["p95Ms"] = 23.5
            fil_live["framePacing"]["p99Ms"] = 29.0
            (root / "thermal-live-soak-report-filament-vulkan.json").write_text(
                json.dumps(fil_live), encoding="utf-8"
            )

            gles_live = self._valid_live_soak_report(
                "gles",
                final_ema_ms=17.4,
                max_ema_ms=23.1,
                target_ms=16.67,
            )
            gles_live["usedSoftwareGlFallback"] = False
            gles_live["isSoftwareEmulator"] = False
            gles_live["soakClassification"] = verifier.HARDWARE_SOAK_CLASSIFICATION
            gles_live["viewportWidthPx"] = 1080
            gles_live["viewportHeightPx"] = 2400
            gles_live["framePacing"]["jankPercent"] = 4.1
            gles_live["framePacing"]["p95Ms"] = 25.0
            gles_live["framePacing"]["p99Ms"] = 31.5
            (root / "thermal-live-soak-report-gles.json").write_text(
                json.dumps(gles_live), encoding="utf-8"
            )

            out_baseline = root / "physical-baseline.json"
            stdout = io.StringIO()
            stderr = io.StringIO()
            with contextlib.redirect_stdout(stdout), contextlib.redirect_stderr(stderr):
                exit_code = verifier.main(
                    [
                        "--results-dir",
                        str(root),
                        "--require-hardware-soak",
                        "--write-baseline",
                        str(out_baseline),
                        "--provenance-commit-sha",
                        "b" * 40,
                        "--provenance-run-id",
                        "987654321",
                        "--provenance-workflow",
                        "physical-thermal-soak",
                    ]
                )
            self.assertEqual(exit_code, 0, stderr.getvalue())
            self.assertTrue(out_baseline.exists())

            loaded = verifier.load_baseline(str(out_baseline))
            assert loaded is not None
            self.assertIn("liveSoak", loaded["backends"]["filament"])
            self.assertIn("liveSoak", loaded["backends"]["gles"])
            self.assertAlmostEqual(
                loaded["backends"]["filament"]["liveSoak"]["finalEmaFrameTimeMs"], 16.2, places=2
            )
            self.assertAlmostEqual(
                loaded["backends"]["gles"]["liveSoak"]["finalEmaFrameTimeMs"], 17.4, places=2
            )

            # Subsequent comparison against the written baseline uses the calibrated liveSoak
            # entries rather than falling back to phases.elevated.
            _, _, verify_errors, _, comparison = verifier.verify_directory_with_baseline(
                str(root),
                baseline=loaded,
                require_hardware_soak=True,
            )
            self.assertEqual(verify_errors, [])
            live_rows = {
                row["key"]: row for row in comparison["rows"] if "::live_soak::" in row["key"]
            }
            self.assertAlmostEqual(
                live_rows["filament-vulkan::live_soak::finalEmaFrameTimeMs"]["baseline"],
                16.2,
                places=2,
            )
            self.assertAlmostEqual(
                live_rows["gles::live_soak::finalEmaFrameTimeMs"]["baseline"],
                17.4,
                places=2,
            )

    def test_preset_coordination_bridge_and_soak_reports_discovered_and_validated(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            (root / "thermal-stability-report-filament.json").write_text(
                json.dumps(_valid_report("filament")), encoding="utf-8"
            )
            (root / "thermal-stability-diagnostics-filament-nominal.json").write_text(
                json.dumps(_valid_diagnostics_snapshot()), encoding="utf-8"
            )
            (root / "thermal-preset-coordination-bridge-report.json").write_text(
                json.dumps(self._valid_preset_coordination_report()), encoding="utf-8"
            )
            (root / "thermal-preset-coordination-soak-report.json").write_text(
                json.dumps(self._valid_preset_coordination_report()), encoding="utf-8"
            )

            summaries, diag_count, errors, warnings, comparison = verifier.verify_directory_with_baseline(
                str(root),
                baseline=None,
            )
            self.assertEqual(errors, [])
            self.assertEqual(warnings, [])
            self.assertEqual(diag_count, 1)
            self.assertEqual(len(summaries), 1)
            self.assertEqual(len(comparison["presetCoordinationSummaries"]), 2)
            md = verifier.render_markdown_summary(
                "Thermal Stability",
                summaries,
                diag_count,
                errors,
                warnings=warnings,
                comparison=comparison,
            )
            self.assertIn("- Preset-coordination reports validated: **2**", md)

            # Corrupt bridge report: wrong hold times, failed boolean flag, wrong oscillation, bad transitions.
            bad_bridge = self._valid_preset_coordination_report(
                step_down_hold_ms=5_000,
                cooldown_hold_ms=10_000,
                oscillation_count=0,
            )
            bad_bridge["strictToUltraVerified"] = False
            bad_bridge["presetTransitions"] = ["BALANCED", "ULTRA"]
            (root / "thermal-preset-coordination-bridge-report.json").write_text(
                json.dumps(bad_bridge), encoding="utf-8"
            )
            _, _, bad_errors, _, _ = verifier.verify_directory_with_baseline(
                str(root),
                baseline=None,
            )
            self.assertTrue(any("stepDownHoldMs 5000" in e for e in bad_errors), bad_errors)
            self.assertTrue(any("cooldownHoldMs 10000" in e for e in bad_errors), bad_errors)
            self.assertTrue(any("strictToUltraVerified is False" in e for e in bad_errors), bad_errors)
            self.assertTrue(any("oscillationCount 0" in e for e in bad_errors), bad_errors)
            self.assertTrue(any("presetTransitions ['BALANCED', 'ULTRA']" in e for e in bad_errors), bad_errors)

            # Malformed JSON in soak report also fails validation cleanly.
            (root / "thermal-preset-coordination-bridge-report.json").write_text(
                json.dumps(self._valid_preset_coordination_report()), encoding="utf-8"
            )
            (root / "thermal-preset-coordination-soak-report.json").write_text(
                "{not-json", encoding="utf-8"
            )
            _, _, json_errors, _, _ = verifier.verify_directory_with_baseline(
                str(root),
                baseline=None,
            )
            self.assertTrue(
                any("failed to parse preset coordination JSON" in e for e in json_errors),
                json_errors,
            )

    def test_embedded_thermal_preset_coordination_validation_in_report(self) -> None:
        report = _valid_report("filament")
        report["thermalPresetCoordination"] = self._valid_preset_coordination_report()
        _, ok_errors = verifier.validate_report_payload(report, "report.json")
        self.assertEqual(ok_errors, [])

        bad_report = _valid_report("filament")
        bad_coord = self._valid_preset_coordination_report()
        bad_coord["savedWifiPrefsPreserved"] = False
        bad_report["thermalPresetCoordination"] = bad_coord
        _, bad_errors = verifier.validate_report_payload(bad_report, "report.json")
        self.assertTrue(
            any("savedWifiPrefsPreserved is False" in e for e in bad_errors),
            bad_errors,
        )

    def test_compare_live_soak_against_baseline_fail_on_new_rejects_unbaselined_entries(self) -> None:
        baseline_path = os.path.join(os.path.dirname(__file__), "thermal_stability_baseline_physical.json")
        baseline = verifier.load_baseline(baseline_path)
        assert baseline is not None

        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            (root / "thermal-stability-report-filament.json").write_text(
                json.dumps(_valid_report("filament")), encoding="utf-8"
            )
            (root / "thermal-stability-report-gles.json").write_text(
                json.dumps(_valid_report("gles")), encoding="utf-8"
            )
            (root / "thermal-stability-diagnostics-filament-nominal.json").write_text(
                json.dumps(_valid_diagnostics_snapshot()), encoding="utf-8"
            )
            (root / "thermal-live-soak-report-filament-vulkan.json").write_text(
                json.dumps(self._valid_live_soak_report("filament-vulkan")), encoding="utf-8"
            )

            # With fail_on_new=True, missing liveSoak entries fail rather than falling back to phases.elevated.
            _, _, strict_errors, _, strict_comp = verifier.verify_directory_with_baseline(
                str(root),
                baseline=baseline,
                fail_on_new=True,
            )
            self.assertTrue(
                any("Unbaselined live-soak thermal stability metric filament-vulkan::live_soak::finalEmaFrameTimeMs" in e for e in strict_errors),
                strict_errors,
            )
            self.assertFalse(strict_comp["liveSoakSummaries"][0]["passed"])
            live_rows = {row["key"]: row for row in strict_comp["rows"] if "::live_soak::" in row["key"]}
            self.assertEqual(live_rows["filament-vulkan::live_soak::finalEmaFrameTimeMs"]["status"], verifier.STATUS_FAIL)

            # Partial liveSoak block missing p95Ms also fails under fail_on_new=True.
            partial_baseline = json.loads(json.dumps(baseline))
            partial_baseline["backends"]["filament"]["liveSoak"] = {
                "finalEmaFrameTimeMs": 16.5,
                "maxEmaFrameTimeMs": 22.0,
                "pacingRatio": 0.99,
                "jankPercent": 2.0,
            }
            _, _, partial_errors, _, partial_comp = verifier.verify_directory_with_baseline(
                str(root),
                baseline=partial_baseline,
                fail_on_new=True,
            )
            self.assertTrue(
                any("filament-vulkan::live_soak::p95Ms" in e for e in partial_errors),
                partial_errors,
            )
            self.assertFalse(partial_comp["liveSoakSummaries"][0]["passed"])

            # Complete liveSoak block passes under fail_on_new=True.
            calibrated_baseline = json.loads(json.dumps(partial_baseline))
            calibrated_baseline["backends"]["filament"]["liveSoak"]["p95Ms"] = 24.0
            _, _, ok_errors, _, ok_comp = verifier.verify_directory_with_baseline(
                str(root),
                baseline=calibrated_baseline,
                fail_on_new=True,
            )
            self.assertEqual(ok_errors, [])
            self.assertTrue(ok_comp["liveSoakSummaries"][0]["passed"])

    def test_allow_ceiling_breach_candidate_writes_candidate_under_require_hardware_soak(self) -> None:
        baseline_path = os.path.join(os.path.dirname(__file__), "thermal_stability_baseline_physical.json")
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            report_dir = root / "reports"
            report_dir.mkdir()
            for backend in ("filament", "gles"):
                report = _valid_report(backend)
                report["usedSoftwareGlFallback"] = False
                report["isSoftwareEmulator"] = False
                report["enforceStrictHardwarePacingGate"] = True
                report["executionProfile"] = "physical_hardware"
                report["soakClassification"] = verifier.HARDWARE_SOAK_CLASSIFICATION
                report["viewportWidthPx"] = 1080
                report["viewportHeightPx"] = 2400
                report["phaseSampleCount"] = verifier.HARDWARE_MIN_PHASE_SAMPLE_COUNT
                report["phaseSampleIntervalMs"] = verifier.HARDWARE_MIN_PHASE_SAMPLE_INTERVAL_MS
                report["phaseSamplingWindowMs"] = verifier.HARDWARE_MIN_PHASE_SAMPLING_WINDOW_MS
                if backend == "filament":
                    report["passed"] = False
                    report["phases"][0]["pacingBudgetPassed"] = False
                    report["phases"][0]["finalEmaFrameTimeMs"] = 36.0
                    report["phases"][0]["emaFrameTimeMs"] = 36.0
                    report["phases"][0]["maxEmaFrameTimeMs"] = 42.0
                    report["phases"][0]["pacingRatio"] = 36.0 / 16.67
                    report["violations"] = ["[filament] Phase nominal exceeded pacing budget"]
                (report_dir / f"thermal-stability-report-{backend}.json").write_text(
                    json.dumps(report), encoding="utf-8"
                )
            (report_dir / "thermal-stability-diagnostics-filament-nominal.json").write_text(
                json.dumps(_valid_diagnostics_snapshot()), encoding="utf-8"
            )
            breached_live = self._valid_live_soak_report(
                "filament-vulkan",
                final_ema_ms=40.0,
                max_ema_ms=52.0,
                target_ms=16.67,
            )
            breached_live["passed"] = False
            breached_live["usedSoftwareGlFallback"] = False
            breached_live["isSoftwareEmulator"] = False
            breached_live["soakClassification"] = verifier.HARDWARE_SOAK_CLASSIFICATION
            breached_live["viewportWidthPx"] = 1080
            breached_live["viewportHeightPx"] = 2400
            breached_live["violations"] = ["[filament-vulkan] Live soak exceeded pacing ceiling"]
            (report_dir / "thermal-live-soak-report-filament-vulkan.json").write_text(
                json.dumps(breached_live), encoding="utf-8"
            )

            # Without --allow-ceiling-breach-candidate, --require-hardware-soak refuses candidate output.
            strict_candidate = root / "strict_candidate.json"
            strict_err = io.StringIO()
            with contextlib.redirect_stdout(io.StringIO()), contextlib.redirect_stderr(strict_err):
                rc_strict = verifier.main([
                    "--results-dir", str(report_dir),
                    "--baseline", baseline_path,
                    "--require-hardware-soak",
                    "--write-baseline", str(strict_candidate),
                    "--no-fail-on-regression",
                    "--provenance-commit-sha", "a" * 40,
                    "--provenance-timestamp-utc", "2026-12-26T22:00:00Z",
                    "--provenance-device-profile", "panther-api34",
                    "--provenance-gpu-mode", "hardware_vulkan_gles",
                    "--provenance-workflow", "Physical Device Lab (Vulkan & OpenGL ES)",
                    "--provenance-run-id", "123456789",
                ])
            self.assertEqual(rc_strict, 1)
            self.assertFalse(strict_candidate.exists())
            self.assertIn("::error::", strict_err.getvalue())

            # With --allow-ceiling-breach-candidate, hardware-valid reports with only ceiling breaches
            # emit candidate JSON and warning annotations.
            candidate_path = root / "hardware_candidate.json"
            refresh_err = io.StringIO()
            with contextlib.redirect_stdout(io.StringIO()), contextlib.redirect_stderr(refresh_err):
                rc_refresh = verifier.main([
                    "--results-dir", str(report_dir),
                    "--baseline", baseline_path,
                    "--require-hardware-soak",
                    "--write-baseline", str(candidate_path),
                    "--soft-threshold-pct", "15",
                    "--hard-threshold-pct", "35",
                    "--provenance-commit-sha", "a" * 40,
                    "--provenance-timestamp-utc", "2026-12-26T22:00:00Z",
                    "--provenance-device-profile", "panther-api34",
                    "--provenance-gpu-mode", "hardware_vulkan_gles",
                    "--provenance-workflow", "Physical Device Lab (Vulkan & OpenGL ES)",
                    "--provenance-run-id", "123456789",
                    "--no-fail-on-regression",
                    "--allow-ceiling-breach-candidate",
                ])
            self.assertEqual(rc_refresh, 0, refresh_err.getvalue())
            self.assertTrue(candidate_path.is_file())
            self.assertIn("::warning::", refresh_err.getvalue())
            self.assertNotIn("::error::", refresh_err.getvalue())
            candidate_doc = json.loads(candidate_path.read_text(encoding="utf-8"))
            self.assertIn("liveSoak", candidate_doc["backends"]["filament"])
            self.assertAlmostEqual(candidate_doc["backends"]["filament"]["liveSoak"]["finalEmaFrameTimeMs"], 40.0, places=2)

            # Hardware fidelity errors still block candidate output even with --allow-ceiling-breach-candidate.
            swgl_report = json.loads((report_dir / "thermal-stability-report-gles.json").read_text(encoding="utf-8"))
            swgl_report["usedSoftwareGlFallback"] = True
            (report_dir / "thermal-stability-report-gles.json").write_text(
                json.dumps(swgl_report), encoding="utf-8"
            )
            blocked_candidate = root / "blocked_candidate.json"
            blocked_err = io.StringIO()
            with contextlib.redirect_stdout(io.StringIO()), contextlib.redirect_stderr(blocked_err):
                rc_blocked = verifier.main([
                    "--results-dir", str(report_dir),
                    "--baseline", baseline_path,
                    "--require-hardware-soak",
                    "--write-baseline", str(blocked_candidate),
                    "--no-fail-on-regression",
                    "--allow-ceiling-breach-candidate",
                    "--provenance-commit-sha", "a" * 40,
                    "--provenance-timestamp-utc", "2026-12-26T22:00:00Z",
                    "--provenance-device-profile", "panther-api34",
                    "--provenance-gpu-mode", "hardware_vulkan_gles",
                    "--provenance-workflow", "Physical Device Lab (Vulkan & OpenGL ES)",
                    "--provenance-run-id", "123456789",
                ])
            self.assertEqual(rc_blocked, 1)
            self.assertFalse(blocked_candidate.exists())
            self.assertIn("::error::", blocked_err.getvalue())

    def test_fail_on_new_honors_bounded_pending_calibration_for_region_crossing(self) -> None:
        baseline_path = os.path.join(os.path.dirname(__file__), "thermal_stability_baseline.json")
        committed_baseline = verifier.load_baseline(baseline_path)
        assert committed_baseline is not None

        def _make_thermal_dir(root: Path, *, include_extra_backend: bool = False) -> None:
            for backend in ("filament", "gles"):
                std_rep = _valid_report(backend)
                (root / f"thermal-stability-report-{backend}.json").write_text(
                    json.dumps(std_rep), encoding="utf-8"
                )
                (root / f"thermal-stability-diagnostics-{backend}-nominal.json").write_text(
                    json.dumps(_valid_diagnostics_snapshot()), encoding="utf-8"
                )
                rc_rep = _valid_report(backend)
                rc_rep["suiteName"] = "ThermalStabilityRegionCrossingInstrumentationTest"
                rc_rep["workloadContract"] = baseline_common.build_report_workload_contract("region-crossing")
                (root / f"thermal-stability-region-crossing-report-{backend}.json").write_text(
                    json.dumps(rc_rep), encoding="utf-8"
                )
                (root / f"thermal-stability-region-crossing-diagnostics-{backend}-nominal.json").write_text(
                    json.dumps(_valid_diagnostics_snapshot()), encoding="utf-8"
                )
            if include_extra_backend:
                extra_rep = _valid_report("vulkan")
                (root / "thermal-stability-report-vulkan.json").write_text(
                    json.dumps(extra_rep), encoding="utf-8"
                )

        # 1. Valid synthetic filament + gles standard + region-crossing reports exit 0 with ::warning annotations.
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            _make_thermal_dir(root)
            stdout_buf = io.StringIO()
            stderr_buf = io.StringIO()
            with contextlib.redirect_stdout(stdout_buf), contextlib.redirect_stderr(stderr_buf):
                rc = verifier.main([
                    "--results-dir", str(root),
                    "--baseline", baseline_path,
                    "--fail-on-new",
                    "--strict-pending-calibration",
                    "--max-pending-calibration-age-days", "14",
                ])
            self.assertEqual(rc, 0, stdout_buf.getvalue() + stderr_buf.getvalue())
            self.assertIn("::warning::Unbaselined thermal stability metric filament::region-crossing", stderr_buf.getvalue())
            self.assertIn("::warning::Unbaselined thermal stability metric gles::region-crossing", stderr_buf.getvalue())
            self.assertNotIn("::error::", stderr_buf.getvalue())

            # 2. Expired expiresAtUtc fails closed with exit status 1.
            expired_doc = json.loads(json.dumps(committed_baseline))
            expired_doc["workloadContract"]["pendingCalibration"]["expiresAtUtc"] = "2026-12-25T00:00:00Z"
            expired_path = root / "expired_baseline.json"
            expired_path.write_text(json.dumps(expired_doc), encoding="utf-8")
            exp_stderr = io.StringIO()
            with contextlib.redirect_stdout(io.StringIO()), contextlib.redirect_stderr(exp_stderr):
                rc_exp = verifier.main([
                    "--results-dir", str(root),
                    "--baseline", str(expired_path),
                    "--fail-on-new",
                    "--strict-pending-calibration",
                    "--max-pending-calibration-age-days", "14",
                ])
            self.assertEqual(rc_exp, 1)
            self.assertIn("expired", exp_stderr.getvalue())

            # 3. Exceeding max-pending-calibration-age-days fails closed.
            _, _, stale_errors, _, _ = verifier.verify_directory_with_baseline(
                str(root),
                baseline=committed_baseline,
                fail_on_new=True,
                strict_pending_calibration=True,
                max_pending_calibration_age_days=14.0,
                now_utc=datetime(2027, 2, 1, 0, 0, 0, tzinfo=timezone.utc),
            )
            self.assertTrue(
                any("strict pendingCalibration enforcement" in e for e in stale_errors),
                stale_errors,
            )

            # 4. Removing pendingCalibration causes unbaselined region-crossing metrics to fail closed.
            canonical_doc = json.loads(json.dumps(committed_baseline))
            canonical_doc["workloadContract"] = baseline_common.build_baseline_workload_contract(
                verifier.REQUIRED_BASELINE_WORKLOAD_TIERS
            )
            no_pending_path = root / "no_pending_baseline.json"
            no_pending_path.write_text(json.dumps(canonical_doc), encoding="utf-8")
            no_pend_stderr = io.StringIO()
            with contextlib.redirect_stdout(io.StringIO()), contextlib.redirect_stderr(no_pend_stderr):
                rc_no_pend = verifier.main([
                    "--results-dir", str(root),
                    "--baseline", str(no_pending_path),
                    "--fail-on-new",
                    "--strict-pending-calibration",
                    "--max-pending-calibration-age-days", "14",
                ])
            self.assertEqual(rc_no_pend, 1)
            self.assertIn("::error::Unbaselined thermal stability metric filament::region-crossing", no_pend_stderr.getvalue())

            # 5. Unbaselined metric for a calibrated tier (teleport-churn) fails closed.
            _make_thermal_dir(root, include_extra_backend=True)
            extra_stderr = io.StringIO()
            with contextlib.redirect_stdout(io.StringIO()), contextlib.redirect_stderr(extra_stderr):
                rc_extra = verifier.main([
                    "--results-dir", str(root),
                    "--baseline", baseline_path,
                    "--fail-on-new",
                    "--strict-pending-calibration",
                    "--max-pending-calibration-age-days", "14",
                ])
            self.assertEqual(rc_extra, 1)
            self.assertIn("::error::Unbaselined thermal stability metric vulkan::nominal::finalEmaFrameTimeMs", extra_stderr.getvalue())

            # 6. Hard regressions and missing baseline metrics are never downgraded while pendingCalibration is active.
            summaries, _, _, _, _ = verifier.verify_directory_with_baseline(
                str(root),
                baseline=None,
            )
            summaries = [s for s in summaries if s["backend"] in ("filament", "gles")]
            for s in summaries:
                if s["backend"] == "filament" and s["workloadTierId"] == "teleport-churn":
                    s["phases"]["nominal"]["finalEmaFrameTimeMs"] = 999.0
                if s["backend"] == "gles" and s["workloadTierId"] == "teleport-churn":
                    s["phases"]["nominal"].pop("p95Ms", None)
            comp_reg = verifier.compare_against_baseline(
                summaries,
                committed_baseline,
                fail_on_new=True,
                strict_pending_calibration=True,
                max_pending_calibration_age_days=14.0,
                now_utc=datetime(2027, 1, 5, 0, 0, 0, tzinfo=timezone.utc),
            )
            self.assertTrue(comp_reg["regressionFailures"], comp_reg)
            self.assertTrue(comp_reg["missingFailures"], comp_reg)

if __name__ == "__main__":
    unittest.main()
