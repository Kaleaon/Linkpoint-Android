#!/usr/bin/env python3
"""Unit tests for tools/ci/apply_main_ruleset.sh."""

from __future__ import annotations

import json
import os
import stat
import subprocess
import tempfile
import unittest
from pathlib import Path

REPO_ROOT = Path(__file__).resolve().parents[2]
APPLY_SCRIPT = REPO_ROOT / "tools/ci/apply_main_ruleset.sh"
RULESET_FILE = REPO_ROOT / ".github/rulesets/main-protection.json"
SHARED_RULESET_FILE = REPO_ROOT / ".github/rulesets/shared-branches-protection.json"


class ApplyMainRulesetTest(unittest.TestCase):
    def _make_fake_gh(self, state_dir: Path) -> Path:
        bin_dir = state_dir / "bin"
        bin_dir.mkdir(parents=True, exist_ok=True)
        gh_path = bin_dir / "gh"
        gh_path.write_text(
            f"""#!/usr/bin/env python3
import json, sys
from pathlib import Path

state = Path({str(state_dir)!r})
args = sys.argv[1:]
method = "GET"
endpoint = ""
input_file = None
fields = {{}}

i = 0
while i < len(args):
    arg = args[i]
    if arg == "api":
        i += 1
    elif arg in ("--method", "-X"):
        method = args[i + 1].upper()
        i += 2
    elif arg == "-H":
        i += 2
    elif arg == "--input":
        input_file = args[i + 1]
        i += 2
    elif arg in ("-F", "-f"):
        k, v = args[i + 1].split("=", 1)
        fields[k] = True if v == "true" else (False if v == "false" else v)
        i += 2
    elif not arg.startswith("-"):
        endpoint = arg
        i += 1
    else:
        i += 1

log_file = state / "calls.jsonl"
with log_file.open("a", encoding="utf-8") as fh:
    fh.write(json.dumps({{"method": method, "endpoint": endpoint, "fields": fields}}) + "\\n")

rulesets_path = state / "live_rulesets.json"
repo_path = state / "live_repo.json"
rulesets = json.loads(rulesets_path.read_text(encoding="utf-8")) if rulesets_path.exists() else []

if endpoint.endswith("/rulesets") and method == "GET":
    print(json.dumps([{{"id": rs["id"], "name": rs["name"], "target": rs["target"]}} for rs in rulesets]))
elif "/rulesets/" in endpoint and method == "GET":
    rid = int(endpoint.rsplit("/", 1)[1])
    match = next(r for r in rulesets if r["id"] == rid)
    print(json.dumps(match))
elif endpoint.endswith("/rulesets") and method == "POST":
    rs = json.loads(Path(input_file).read_text(encoding="utf-8"))
    rs["id"] = max((r["id"] for r in rulesets), default=41) + 1
    rulesets.append(rs)
    rulesets_path.write_text(json.dumps(rulesets), encoding="utf-8")
    print(json.dumps(rs))
elif "/rulesets/" in endpoint and method == "PUT":
    rid = int(endpoint.rsplit("/", 1)[1])
    rs = json.loads(Path(input_file).read_text(encoding="utf-8"))
    rs["id"] = rid
    for idx, existing in enumerate(rulesets):
        if existing["id"] == rid:
            rulesets[idx] = rs
            break
    rulesets_path.write_text(json.dumps(rulesets), encoding="utf-8")
    print(json.dumps(rs))
elif endpoint.startswith("/repos/") and endpoint.count("/") == 3 and method == "GET":
    print(repo_path.read_text(encoding="utf-8"))
elif endpoint.startswith("/repos/") and endpoint.count("/") == 3 and method == "PATCH":
    repo = json.loads(repo_path.read_text(encoding="utf-8"))
    repo.update(fields)
    repo_path.write_text(json.dumps(repo), encoding="utf-8")
    print(json.dumps(repo))
else:
    sys.stderr.write(f"unexpected gh call: {{method}} {{endpoint}}\\n")
    sys.exit(1)
""",
            encoding="utf-8",
        )
        gh_path.chmod(gh_path.stat().st_mode | stat.S_IXUSR)
        return bin_dir

    def _run_apply(self, *args: str, bin_dir: Path | None = None) -> subprocess.CompletedProcess[str]:
        env = dict(os.environ)
        if bin_dir is not None:
            env["PATH"] = f"{bin_dir}:{env.get('PATH', '')}"
        return subprocess.run(
            [str(APPLY_SCRIPT), *args],
            cwd=REPO_ROOT,
            env=env,
            capture_output=True,
            text=True,
            check=False,
        )

    def test_dry_run_succeeds_and_prints_merge_queue_payload(self) -> None:
        result = self._run_apply("--dry-run")
        self.assertEqual(result.returncode, 0, msg=result.stderr)
        self.assertIn('"type": "merge_queue"', result.stdout)
        self.assertIn('"grouping_strategy": "ALLGREEN"', result.stdout)
        self.assertIn("delete_branch_on_merge=true", result.stdout)

    def test_apply_creates_ruleset_and_enables_delete_branch_on_merge(self) -> None:
        state_dir = Path(self.enterContext(tempfile.TemporaryDirectory()))
        (state_dir / "live_repo.json").write_text(json.dumps({"delete_branch_on_merge": False}), encoding="utf-8")
        bin_dir = self._make_fake_gh(state_dir)

        result = self._run_apply("--repo", "Kaleaon/Linkpoint-Android", bin_dir=bin_dir)
        self.assertEqual(result.returncode, 0, msg=f"stdout:\n{result.stdout}\nstderr:\n{result.stderr}")
        self.assertIn("Verified active ruleset #42", result.stdout)
        self.assertIn("Verified active ruleset #43", result.stdout)
        self.assertIn("Verified delete_branch_on_merge=true", result.stdout)

        live_repo = json.loads((state_dir / "live_repo.json").read_text(encoding="utf-8"))
        self.assertTrue(live_repo["delete_branch_on_merge"])

    def test_verify_fails_when_merge_queue_missing_or_delete_branch_disabled(self) -> None:
        state_dir = Path(self.enterContext(tempfile.TemporaryDirectory()))
        bin_dir = self._make_fake_gh(state_dir)

        ruleset = json.loads(RULESET_FILE.read_text(encoding="utf-8"))
        ruleset["id"] = 42
        shared_ruleset = json.loads(SHARED_RULESET_FILE.read_text(encoding="utf-8"))
        shared_ruleset["id"] = 43

        ruleset_no_mq = dict(ruleset)
        ruleset_no_mq["rules"] = [r for r in ruleset["rules"] if r.get("type") != "merge_queue"]
        (state_dir / "live_rulesets.json").write_text(
            json.dumps([ruleset_no_mq, shared_ruleset]), encoding="utf-8"
        )
        (state_dir / "live_repo.json").write_text(json.dumps({"delete_branch_on_merge": True}), encoding="utf-8")

        res_no_mq = self._run_apply("--verify", bin_dir=bin_dir)
        self.assertNotEqual(res_no_mq.returncode, 0)
        self.assertIn("missing rule type merge_queue", res_no_mq.stderr)

        (state_dir / "live_rulesets.json").write_text(
            json.dumps([ruleset, shared_ruleset]), encoding="utf-8"
        )
        (state_dir / "live_repo.json").write_text(json.dumps({"delete_branch_on_merge": False}), encoding="utf-8")

        res_no_del = self._run_apply("--verify", bin_dir=bin_dir)
        self.assertNotEqual(res_no_del.returncode, 0)
        self.assertIn("delete_branch_on_merge=false", res_no_del.stderr)


if __name__ == "__main__":
    unittest.main()
