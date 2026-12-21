#!/usr/bin/env python3
"""Unit tests for tools/ci/verify_thermal_stability_report.py."""

from __future__ import annotations

import json
import tempfile
import unittest
from pathlib import Path

import verify_thermal_stability_report as verifier


def _valid_phase(
    phase: str,
    budget_tier: str,
    pressure: str,
    headroom: float | None,
    headroom_tier: str,
    prefer_power_efficiency: bool,
) -> dict:
    return {
        "phase": phase,
        "budgetTier": budget_tier,
        "emaFrameTimeMs": 16.2,
        "targetFrameTimeMs": 16.67,
        "thermalPressure": pressure,
        "thermalHeadroom": headroom,
        "thermalHeadroomTier": headroom_tier,
        "effectiveBatterySaver": False,
        "androidGameMode": "STANDARD",
        "preferPowerEfficiency": prefer_power_efficiency,
        "gpuOverloaded": False,
        "diagnosticsArtifact": f"thermal-stability-diagnostics-filament-{phase}.json",
        "sampledBudgetTiers": [budget_tier, budget_tier, budget_tier],
    }


def _valid_report(backend: str = "filament", oscillation_count: int = 3) -> dict:
    return {
        "schemaVersion": 1,
        "suiteName": "ThermalStabilityInstrumentationTest",
        "backend": backend,
        "deviceSdkInt": 34,
        "phases": [
            _valid_phase("nominal", "FULL", "NONE", 0.25, "NORMAL", False),
            _valid_phase("elevated", "BALANCED", "ELEVATED", 0.82, "PRE_THROTTLE", True),
            _valid_phase("throttling", "CONSERVE", "THROTTLING", 0.96, "THROTTLED", True),
            _valid_phase("recovery", "FULL", "NONE", 0.20, "NORMAL", False),
        ],
        "oscillationCount": oscillation_count,
        "maxAllowedOscillations": 8,
        "governorRamp": {
            "tierTransitions": ["FULL", "BALANCED", "CONSERVE", "BALANCED", "FULL"],
            "oscillationCount": 4,
            "sawFullToBalanced": True,
            "sawBalancedToConserve": True,
            "sawConserveToBalanced": True,
            "sawBalancedToFull": True,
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

            summaries, diag_count, errors = verifier.verify_directory(str(root))
            self.assertEqual(errors, [])
            self.assertEqual(len(summaries), 2)
            self.assertEqual(diag_count, 1)
            self.assertTrue(all(s["passed"] for s in summaries))

            md = verifier.render_markdown_summary("Thermal Report", summaries, diag_count, errors)
            self.assertIn("`filament`", md)
            self.assertIn("`gles`", md)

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


if __name__ == "__main__":
    unittest.main()
