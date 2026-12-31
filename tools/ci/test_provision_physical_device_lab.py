#!/usr/bin/env python3
"""Unit tests for tools/ci/provision_physical_device_lab.sh."""

from __future__ import annotations

import json
import os
import stat
import subprocess
import tempfile
import unittest
from pathlib import Path

REPO_ROOT = Path(__file__).resolve().parents[2]
PROVISION_SCRIPT = REPO_ROOT / "tools/ci/provision_physical_device_lab.sh"

REQUIRED_APIS = [
    "iam.googleapis.com",
    "iamcredentials.googleapis.com",
    "testing.googleapis.com",
    "toolresults.googleapis.com",
    "storage.googleapis.com",
]


class ProvisionPhysicalDeviceLabTest(unittest.TestCase):
    def _write_executable(self, path: Path, content: str) -> None:
        path.write_text(content, encoding="utf-8")
        path.chmod(path.stat().st_mode | stat.S_IXUSR | stat.S_IXGRP | stat.S_IXOTH)

    def _make_stub_bins(self, state_dir: Path, initial_state: dict) -> Path:
        state_file = state_dir / "state.json"
        state_file.write_text(json.dumps(initial_state, indent=2), encoding="utf-8")
        bin_dir = state_dir / "bin"
        bin_dir.mkdir(parents=True, exist_ok=True)

        gcloud_stub = f"""#!/usr/bin/env python3
import json, sys
from pathlib import Path

state_path = Path({str(state_file)!r})
log_path = Path({str(state_dir / "gcloud_calls.jsonl")!r})
args = sys.argv[1:]
with log_path.open("a", encoding="utf-8") as fh:
    fh.write(json.dumps(args) + "\\n")

state = json.loads(state_path.read_text(encoding="utf-8"))

def save():
    state_path.write_text(json.dumps(state, indent=2), encoding="utf-8")

def flag_val(prefix):
    for a in args:
        if a.startswith(prefix + "="):
            return a.split("=", 1)[1]
    return None

if args[:2] == ["projects", "describe"]:
    print(state["project_number"])
    sys.exit(0)

if args[:2] == ["services", "enable"]:
    apis = [a for a in args[2:] if not a.startswith("--")]
    for api in apis:
        if api not in state["enabled_apis"]:
            state["enabled_apis"].append(api)
    save()
    sys.exit(0)

if args[:2] == ["services", "list"]:
    for api in state["enabled_apis"]:
        print(api)
    sys.exit(0)

if args[:3] == ["storage", "buckets", "describe"]:
    bucket = args[3].removeprefix("gs://")
    info = state["buckets"].get(bucket)
    if not info:
        sys.exit(1)
    if "--format=json" in args:
        print(json.dumps(info))
    sys.exit(0)

if args[:3] == ["storage", "buckets", "create"]:
    bucket = args[3].removeprefix("gs://")
    state["buckets"][bucket] = {{
        "name": bucket,
        "uniform_bucket_level_access": "--uniform-bucket-level-access" in args,
        "lifecycle_config": {{}},
        "iam": {{"bindings": []}},
    }}
    save()
    sys.exit(0)

if args[:3] == ["storage", "buckets", "update"]:
    bucket = args[3].removeprefix("gs://")
    info = state["buckets"][bucket]
    if "--uniform-bucket-level-access" in args:
        info["uniform_bucket_level_access"] = True
    lc_file = flag_val("--lifecycle-file")
    if lc_file:
        lc_doc = json.loads(Path(lc_file).read_text(encoding="utf-8"))
        info["lifecycle_config"] = lc_doc.get("lifecycle", {{}})
    save()
    sys.exit(0)

if args[:3] == ["storage", "buckets", "add-iam-policy-binding"]:
    bucket = args[3].removeprefix("gs://")
    member = flag_val("--member")
    role = flag_val("--role")
    bindings = state["buckets"][bucket]["iam"]["bindings"]
    for b in bindings:
        if b["role"] == role:
            if member not in b["members"]:
                b["members"].append(member)
            break
    else:
        bindings.append({{"role": role, "members": [member]}})
    save()
    sys.exit(0)

if args[:3] == ["storage", "buckets", "get-iam-policy"]:
    bucket = args[3].removeprefix("gs://")
    info = state["buckets"].get(bucket)
    if not info:
        sys.exit(1)
    print(json.dumps(info["iam"]))
    sys.exit(0)

if args[:3] == ["iam", "service-accounts", "describe"]:
    sa = args[3]
    if sa not in state["service_accounts"]:
        sys.exit(1)
    sys.exit(0)

if args[:3] == ["iam", "service-accounts", "create"]:
    sa_name = args[3]
    project = flag_val("--project")
    sa_email = f"{{sa_name}}@{{project}}.iam.gserviceaccount.com"
    state["service_accounts"][sa_email] = {{"iam": {{"bindings": []}}}}
    save()
    sys.exit(0)

if args[:2] == ["projects", "add-iam-policy-binding"]:
    member = flag_val("--member")
    role = flag_val("--role")
    bindings = state["project_iam"]["bindings"]
    for b in bindings:
        if b["role"] == role:
            if member not in b["members"]:
                b["members"].append(member)
            break
    else:
        bindings.append({{"role": role, "members": [member]}})
    save()
    sys.exit(0)

if args[:2] == ["projects", "get-iam-policy"]:
    print(json.dumps(state["project_iam"]))
    sys.exit(0)

if args[:3] == ["iam", "service-accounts", "add-iam-policy-binding"]:
    sa = args[3]
    member = flag_val("--member")
    role = flag_val("--role")
    bindings = state["service_accounts"][sa]["iam"]["bindings"]
    for b in bindings:
        if b["role"] == role:
            if member not in b["members"]:
                b["members"].append(member)
            break
    else:
        bindings.append({{"role": role, "members": [member]}})
    save()
    sys.exit(0)

if args[:3] == ["iam", "service-accounts", "get-iam-policy"]:
    sa = args[3]
    info = state["service_accounts"].get(sa)
    if not info:
        sys.exit(1)
    print(json.dumps(info["iam"]))
    sys.exit(0)

if args[:3] == ["iam", "workload-identity-pools", "describe"]:
    pool = args[3]
    if pool not in state["wif_pools"]:
        sys.exit(1)
    sys.exit(0)

if args[:3] == ["iam", "workload-identity-pools", "create"]:
    pool = args[3]
    state["wif_pools"][pool] = {{}}
    save()
    sys.exit(0)

if args[:4] == ["iam", "workload-identity-pools", "providers", "describe"]:
    provider = args[4]
    pool = flag_val("--workload-identity-pool")
    info = state["wif_providers"].get(f"{{pool}}/{{provider}}")
    if not info:
        sys.exit(1)
    if "--format=value(name)" in args or "--format" in args and "value(name)" in args:
        print(info["name"])
    elif "--format=json" in args:
        print(json.dumps(info))
    sys.exit(0)

if args[:4] in (
    ["iam", "workload-identity-pools", "providers", "create-oidc"],
    ["iam", "workload-identity-pools", "providers", "update-oidc"],
):
    provider = args[4]
    pool = flag_val("--workload-identity-pool")
    project_num = state["project_number"]
    state["wif_providers"][f"{{pool}}/{{provider}}"] = {{
        "name": f"projects/{{project_num}}/locations/global/workloadIdentityPools/{{pool}}/providers/{{provider}}",
        "state": "ACTIVE",
        "oidc": {{"issuerUri": flag_val("--issuer-uri")}},
        "attributeMapping": flag_val("--attribute-mapping"),
        "attributeCondition": flag_val("--attribute-condition"),
    }}
    save()
    sys.exit(0)

print(f"Unhandled gcloud invocation: {{args}}", file=sys.stderr)
sys.exit(1)
"""

        gh_stub = f"""#!/usr/bin/env python3
import json, sys
from pathlib import Path

state_path = Path({str(state_file)!r})
log_path = Path({str(state_dir / "gh_calls.jsonl")!r})
args = sys.argv[1:]
stdin_data = (
    sys.stdin.read()
    if args[:2] == ["secret", "set"] and not sys.stdin.isatty()
    else ""
)
with log_path.open("a", encoding="utf-8") as fh:
    fh.write(json.dumps({{"args": args, "stdin_len": len(stdin_data)}}) + "\\n")

state = json.loads(state_path.read_text(encoding="utf-8"))

def save():
    state_path.write_text(json.dumps(state, indent=2), encoding="utf-8")

if args[:2] == ["secret", "set"]:
    name = args[2]
    state["gh_secrets"][name] = stdin_data
    save()
    sys.exit(0)

if args[:2] == ["variable", "set"]:
    name = args[2]
    body_idx = args.index("--body")
    state["gh_variables"][name] = args[body_idx + 1]
    save()
    sys.exit(0)

if args[0] == "api":
    method = "GET"
    endpoint = ""
    input_file = None
    fields = {{}}
    i = 1
    while i < len(args):
        a = args[i]
        if a in ("--method", "-X"):
            method = args[i + 1].upper()
            i += 2
        elif a == "-H":
            i += 2
        elif a == "--input":
            input_file = args[i + 1]
            i += 2
        elif a in ("-F", "-f"):
            k, v = args[i + 1].split("=", 1)
            fields[k] = v
            i += 2
        elif not a.startswith("-"):
            endpoint = a
            i += 1
        else:
            i += 1

    if endpoint.endswith("/environments/physical-device-lab/secrets") and method == "GET":
        print(json.dumps({{"secrets": [{{"name": k}} for k in sorted(state["gh_secrets"].keys())]}}))
        sys.exit(0)

    if endpoint.endswith("/environments/physical-device-lab/variables") and method == "GET":
        print(json.dumps({{"variables": [{{"name": k, "value": v}} for k, v in sorted(state["gh_variables"].items())]}}))
        sys.exit(0)

    if endpoint.endswith("/environments/physical-device-lab") and method == "PUT":
        payload = json.loads(Path(input_file).read_text(encoding="utf-8"))
        state["gh_env"] = {{
            "name": "physical-device-lab",
            "deployment_branch_policy": payload["deployment_branch_policy"],
        }}
        save()
        print(json.dumps(state["gh_env"]))
        sys.exit(0)

    if endpoint.endswith("/environments/physical-device-lab") and method == "GET":
        print(json.dumps(state["gh_env"]))
        sys.exit(0)

    if endpoint.endswith("/environments/physical-device-lab/deployment-branch-policies") and method == "GET":
        print(json.dumps({{"total_count": len(state["gh_branch_policies"]), "branch_policies": state["gh_branch_policies"]}}))
        sys.exit(0)

    if endpoint.endswith("/environments/physical-device-lab/deployment-branch-policies") and method == "POST":
        next_id = max([p["id"] for p in state["gh_branch_policies"]], default=100) + 1
        state["gh_branch_policies"].append({{"id": next_id, "name": fields["name"], "type": fields.get("type", "branch")}})
        save()
        print(json.dumps(state["gh_branch_policies"][-1]))
        sys.exit(0)

    if "/environments/physical-device-lab/deployment-branch-policies/" in endpoint and method == "DELETE":
        pid = int(endpoint.rsplit("/", 1)[1])
        state["gh_branch_policies"] = [p for p in state["gh_branch_policies"] if p["id"] != pid]
        save()
        sys.exit(0)

print(f"Unhandled gh invocation: {{args}}", file=sys.stderr)
sys.exit(1)
"""

        self._write_executable(bin_dir / "gcloud", gcloud_stub)
        self._write_executable(bin_dir / "gh", gh_stub)
        return bin_dir

    def _empty_state(self) -> dict:
        return {
            "project_number": "123456789012",
            "enabled_apis": [],
            "buckets": {},
            "service_accounts": {},
            "project_iam": {"bindings": []},
            "wif_pools": {},
            "wif_providers": {},
            "gh_secrets": {},
            "gh_variables": {},
            "gh_env": {"name": "physical-device-lab", "deployment_branch_policy": None},
            "gh_branch_policies": [],
        }

    def _run_script(self, args: list[str], bin_dir: Path | None = None) -> subprocess.CompletedProcess[str]:
        env = dict(os.environ)
        env.pop("GCP_PROJECT_ID", None)
        if bin_dir is not None:
            env["PATH"] = f"{bin_dir}:{env.get('PATH', '/usr/bin:/bin')}"
        return subprocess.run(
            [str(PROVISION_SCRIPT), *args],
            env=env,
            stdin=subprocess.DEVNULL,
            capture_output=True,
            text=True,
            check=False,
        )

    def test_dry_run_without_project_succeeds_offline_and_prints_plan(self) -> None:
        proc = self._run_script(["--dry-run"])
        self.assertEqual(proc.returncode, 0, msg=f"stderr={proc.stderr}")
        self.assertIn("Physical Device Lab Provisioning Dry-Run", proc.stdout)
        for api in REQUIRED_APIS:
            self.assertIn(api, proc.stdout)
        self.assertIn("--uniform-bucket-level-access", proc.stdout)
        self.assertIn("30-day", proc.stdout)
        self.assertIn("roles/cloudtestservice.testAdmin", proc.stdout)
        self.assertIn("roles/serviceusage.serviceUsageConsumer", proc.stdout)
        self.assertIn("roles/storage.objectAdmin", proc.stdout)
        self.assertIn(
            "assertion.repository == 'Kaleaon/Linkpoint-Android' && assertion.ref == 'refs/heads/main' && assertion.environment == 'physical-device-lab'",
            proc.stdout,
        )
        self.assertIn("--environments-only --environment \"physical-device-lab\"", proc.stdout)
        self.assertIn("gh secret set GCP_WORKLOAD_IDENTITY_PROVIDER", proc.stdout)
        self.assertIn("gh secret set GCP_SERVICE_ACCOUNT", proc.stdout)
        self.assertIn("gh variable set GCP_PROJECT_ID", proc.stdout)
        self.assertIn("gh variable set FTL_RESULTS_BUCKET", proc.stdout)
        self.assertIn("No GCP or GitHub state was modified.", proc.stdout)

    def test_apply_and_verify_are_idempotent_and_never_print_secrets(self) -> None:
        with tempfile.TemporaryDirectory() as tmp_dir:
            state_dir = Path(tmp_dir)
            bin_dir = self._make_stub_bins(state_dir, self._empty_state())

            # First apply provisions everything from scratch.
            proc1 = self._run_script(["--project", "linkpoint-ftl-prod"], bin_dir=bin_dir)
            self.assertEqual(proc1.returncode, 0, msg=f"stdout={proc1.stdout}\nstderr={proc1.stderr}")

            state = json.loads((state_dir / "state.json").read_text(encoding="utf-8"))
            self.assertEqual(sorted(state["enabled_apis"]), sorted(REQUIRED_APIS))
            expected_bucket = "linkpoint-ftl-results-123456789012"
            self.assertIn(expected_bucket, state["buckets"])
            self.assertTrue(state["buckets"][expected_bucket]["uniform_bucket_level_access"])
            self.assertEqual(
                state["buckets"][expected_bucket]["lifecycle_config"]["rule"][0]["condition"]["age"],
                30,
            )

            expected_provider = (
                "projects/123456789012/locations/global/workloadIdentityPools/"
                "github-actions-pool/providers/github-actions-oidc"
            )
            expected_sa = "github-ftl-lab@linkpoint-ftl-prod.iam.gserviceaccount.com"
            self.assertEqual(state["gh_secrets"]["GCP_WORKLOAD_IDENTITY_PROVIDER"], expected_provider)
            self.assertEqual(state["gh_secrets"]["GCP_SERVICE_ACCOUNT"], expected_sa)
            self.assertEqual(state["gh_variables"]["GCP_PROJECT_ID"], "linkpoint-ftl-prod")
            self.assertEqual(state["gh_variables"]["FTL_RESULTS_BUCKET"], expected_bucket)

            # Secret values must never be printed to stdout/stderr.
            combined_out = proc1.stdout + proc1.stderr
            self.assertNotIn(expected_provider, combined_out)
            self.assertNotIn(expected_sa, combined_out)

            # Second apply is idempotent (updates existing resources cleanly).
            proc2 = self._run_script(["--project", "linkpoint-ftl-prod"], bin_dir=bin_dir)
            self.assertEqual(proc2.returncode, 0, msg=f"stdout={proc2.stdout}\nstderr={proc2.stderr}")

            # Verify mode passes against provisioned state.
            verify_proc = self._run_script(["--project", "linkpoint-ftl-prod", "--verify"], bin_dir=bin_dir)
            self.assertEqual(verify_proc.returncode, 0, msg=f"stdout={verify_proc.stdout}\nstderr={verify_proc.stderr}")
            self.assertIn("Physical Device Lab verification passed.", verify_proc.stdout)
            self.assertNotIn(expected_provider, verify_proc.stdout + verify_proc.stderr)
            self.assertNotIn(expected_sa, verify_proc.stdout + verify_proc.stderr)

    def test_verify_detects_missing_api_relaxed_oidc_and_missing_secret(self) -> None:
        with tempfile.TemporaryDirectory() as tmp_dir:
            state_dir = Path(tmp_dir)
            bin_dir = self._make_stub_bins(state_dir, self._empty_state())
            proc = self._run_script(["--project", "linkpoint-ftl-prod"], bin_dir=bin_dir)
            self.assertEqual(proc.returncode, 0, msg=proc.stderr)

            # Introduce drift: drop an API, relax OIDC condition, and drop a secret.
            state_path = state_dir / "state.json"
            state = json.loads(state_path.read_text(encoding="utf-8"))
            state["enabled_apis"].remove("toolresults.googleapis.com")
            state["wif_providers"]["github-actions-pool/github-actions-oidc"]["attributeCondition"] = (
                "assertion.repository == 'Kaleaon/Linkpoint-Android'"
            )
            del state["gh_secrets"]["GCP_SERVICE_ACCOUNT"]
            state_path.write_text(json.dumps(state, indent=2), encoding="utf-8")

            verify_proc = self._run_script(["--project", "linkpoint-ftl-prod", "--verify"], bin_dir=bin_dir)
            self.assertNotEqual(verify_proc.returncode, 0)
            self.assertIn("toolresults.googleapis.com", verify_proc.stderr)
            self.assertIn("attributeCondition mismatch", verify_proc.stderr)
            self.assertIn("GCP_SERVICE_ACCOUNT", verify_proc.stderr)

    def test_argument_validation(self) -> None:
        self.assertEqual(self._run_script([]).returncode, 2)
        self.assertEqual(self._run_script(["--verify"]).returncode, 2)
        self.assertEqual(self._run_script(["--dry-run", "--verify"]).returncode, 2)
        self.assertEqual(
            self._run_script(["--dry-run", "--bucket", "gs://my-bucket"]).returncode,
            2,
        )
        self.assertEqual(
            self._run_script(["--dry-run", "--repo", "invalid-repo"]).returncode,
            2,
        )


if __name__ == "__main__":
    unittest.main()
