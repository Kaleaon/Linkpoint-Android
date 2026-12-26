# Chat tail scan benchmark: partial calibration evidence (2026-12-25)

This is the historical evidence for the **four new rows only** in
[baseline commit 4fa05603](https://github.com/Kaleaon/Linkpoint-Android/commit/4fa0560335d2c2ef8b7f114121e7955758b8caf7).
It is not a full baseline refresh or authorization to promote one.

## Measurement source

- Source: `942cfccfdea1b995e740dee11b0b95d50d552c95` (main).
- [Benchmark Record run 51791635922](https://github.com/Kaleaon/Linkpoint-Android/actions/runs/51791635922), attempt 1, completed successfully on 2026-12-25.
- [Artifact 17850519042](https://github.com/Kaleaon/Linkpoint-Android/actions/runs/51791635922/artifacts/17850519042),
  `benchmark-reports-1`; ZIP SHA-256:
  `b7f725154b4ce363d8afc6f3f117be14fbc260d9d272a77439f4303dc8344545`.
- Member: `ChatTailScanDeltaBenchmarkTest.json`; reported timestamp
  `2026-12-25T13:34:38.090636855Z` and source SHA as above.
- The recorded workflow uses JDK 21 on ubuntu-latest, strict dependency
  verification and the focused `:app:benchmarkTest` task. It is a JVM
  microbenchmark, not a physical-device test.

All four rows use 30 samples, milliseconds, lower-is-better.
The median and spread data below are exactly the artifact values (trailing
zeroes may be omitted in JSON).

| Key (suite prefix: `ChatTailScanDeltaBenchmarkTest::`) | Median | p05 | p95 |
| --- | ---: | ---: | ---: |
| `group4000_legacy` | 58.088080 | 51.239659 | 129.998167 |
| `group4000_tail` | 0.948780 | 0.918036 | 3.411221 |
| `local1000_legacy` | 11.053069 | 6.546299 | 22.009547 |
| `local1000_tail` | 0.237697 | 0.162695 | 0.507175 |

## Aggregate provenance limitation

The parent baseline snapshot at `f4a66a98f78ca9614210b57cf1d51ecbf96353e0`
has 178 rows. The new snapshot at `4fa0560335d2c2ef8b7f114121e7955758b8caf7`
has 182 rows. All original 178 rows and all defaults are unchanged.
The inherited aggregate commit metadata still records
`2e87466d4e4798b04ab2d55a32a4a21a8f35f57d` (2026-12-23);
it does **not** describe the four new rows. The aggregate digest changed
from `5f4cc7f313777e0a7b8805d020f04deb98e46c78da98d3676cb60fee6b322982`
to `6f3e29cf5a05dc856ba2b53add8fb4149a4078b71a0144ab06a2cb22f2810464`.
A digest checks integrity, not measurement provenance.

Do not replace the aggregate root commit/workflow/runId with this focused
run's identifiers; doing so would misattribute the 178 inherited rows.
The full [Benchmark Baseline Refresh run 51785693423](https://github.com/Kaleaon/Linkpoint-Android/actions/runs/51785693423)
did not complete successfully. Keep existing review, spread, and full-refresh
requirements. Replace the aggregate only with a complete independently
verified candidate via the usual reviewed workflow.

## Reproduce the historical evidence check

With the original artifact ZIP downloaded as `benchmark-reports-1.zip`
and both historical commits available in the repository, run from the
repository root:

```bash
python3 - benchmark-reports-1.zip <<'PY'
import hashlib
import json
import pathlib
import subprocess
import sys
import zipfile

sys.path.insert(0, "tools/ci")
from report_benchmarks import compute_benchmarks_digest

old_ref = "f4a66a98f78ca9614210b57cf1d51ecbf96353e0"
new_ref = "4fa0560335d2c2ef8b7f114121e7955758b8caf7"
source = "942cfccfdea1b995e740dee11b0b95d50d552c95"
def baseline(ref):
    return json.loads(subprocess.check_output(
        ["git", "show", f"{ref}:tools/ci/benchmark_baseline.json"]))
old, new = baseline(old_ref), baseline(new_ref)
assert len(old["benchmarks"]) == 178 and len(new["benchmarks"]) == 182
assert old["defaults"] == new["defaults"]
assert all(new["benchmarks"][k] == v for k, v in old["benchmarks"].items())
for doc in (old, new):
    assert compute_benchmarks_digest(doc["benchmarks"]) == doc["commit"]["benchmarksSha256"]
assert {k: v for k, v in old["commit"].items() if k != "benchmarksSha256"} == {
    k: v for k, v in new["commit"].items() if k != "benchmarksSha256"
}

archive = pathlib.Path(sys.argv[1])
assert hashlib.sha256(archive.read_bytes()).hexdigest() == (
    "b7f725154b4ce363d8afc6f3f117be14fbc260d9d272a77439f4303dc8344545")
with zipfile.ZipFile(archive) as zf:
    raw = json.loads(zf.read("ChatTailScanDeltaBenchmarkTest.json"))
assert raw["commit"]["sha"] == source
expected = {f"ChatTailScanDeltaBenchmarkTest::{metric}" for metric in (
    "group4000_legacy", "group4000_tail", "local1000_legacy", "local1000_tail")}
assert set(new["benchmarks"]) - set(old["benchmarks"]) == expected
cases = raw["cases"]
assert len(cases) == 4
assert {f'{c["suite"]}::{c["metric"]}' for c in cases} == expected
for c in cases:
    assert c["commit"]["sha"] == source
    assert c["sampleCount"] == 30 and c["p95"] / c["median"] <= 4
    key = f'{c["suite"]}::{c["metric"]}'
    assert new["benchmarks"][key] == {
        field: c[field] for field in (
            "suite", "metric", "unit", "direction", "sampleCount", "median", "p05", "p95")}
print("Verified four exact measured rows; 178 inherited rows and defaults unchanged.")
PY
```

The historical snapshots are intentional: subsequent legitimate full
refreshes may update the live baseline and must not be constrained to these
specific numbers. This evidence note neither changes the live benchmark
schema nor relaxes its validation.
