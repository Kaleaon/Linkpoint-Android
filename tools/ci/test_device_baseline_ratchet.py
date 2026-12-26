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
                ):
                    cfg.write_text(json.dumps({k: enabled if k == key else False for k in KEYS}))
                    baseline.write_text(json.dumps(metadata))
                    result = subprocess.run(
                        [sys.executable, str(SCRIPT), str(cfg), str(baseline), key],
                        capture_output=True, text=True, check=True,
                    )
                    self.assertEqual(result.stdout.strip(), expected)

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


if __name__ == "__main__":
    unittest.main()
