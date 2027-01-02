#!/usr/bin/env python3
"""Behavioral simulation tests for .github/workflows/publish.yml workflow scripts."""

from __future__ import annotations

import hashlib
import json
import os
from pathlib import Path
import re
import shlex
import stat
import struct
import subprocess
import tempfile
import unittest
import zipfile

REPO_ROOT = Path(__file__).resolve().parents[2]
PUBLISH_YML = REPO_ROOT / ".github" / "workflows" / "publish.yml"
DEFAULT_RELEASE_CERT_SHA256 = "a" * 64

FAKE_APKSIGNER_SCRIPT = """#!/usr/bin/env python3
import json
import os
from pathlib import Path
import sys

args = sys.argv[1:]
apk_arg = args[-1] if args else ""
apk_name = Path(apk_arg).name

cert_map_raw = os.environ.get("FAKE_APKSIGNER_MAP", "").strip()
cert_sha = os.environ.get("FAKE_APKSIGNER_CERT_SHA256", "")
cert_dn = os.environ.get("FAKE_APKSIGNER_DN", "CN=Linkpoint Release, O=Linkpoint")
if cert_map_raw:
    cert_map = json.loads(cert_map_raw)
    if apk_name in cert_map:
        entry = cert_map[apk_name]
        if isinstance(entry, dict):
            cert_sha = entry.get("sha256", cert_sha)
            cert_dn = entry.get("dn", cert_dn)
        else:
            cert_sha = str(entry)

print(f"Signer #1 certificate DN: {cert_dn}")
if cert_sha:
    print(f"Signer #1 certificate SHA-256 digest: {cert_sha}")
"""

FAKE_GH_SCRIPT = """#!/usr/bin/env python3
import hashlib
import json
import os
from pathlib import Path
import subprocess
import sys
from urllib.parse import parse_qs, urlsplit

state_path = Path(os.environ["FAKE_GH_STATE"])
state = json.loads(state_path.read_text(encoding="utf-8"))
args = sys.argv[1:]
state.setdefault("log", []).append(args)


def save() -> None:
    state_path.write_text(json.dumps(state, indent=2), encoding="utf-8")


def emit_json(payload_text: str, jq_expr: str | None) -> None:
    if jq_expr is not None:
        proc = subprocess.run(
            ["jq", "-r", jq_expr],
            input=payload_text,
            text=True,
            capture_output=True,
            check=False,
        )
        if proc.returncode != 0:
            sys.stderr.write(proc.stderr)
            sys.exit(proc.returncode)
        sys.stdout.write(proc.stdout)
    else:
        print(payload_text)


if len(args) >= 2 and args[0] == "api":
    paginate = False
    slurp = False
    jq_expr = None
    endpoint = None
    i = 1
    while i < len(args):
        arg = args[i]
        if arg == "--paginate":
            paginate = True
        elif arg == "--slurp":
            slurp = True
        elif arg == "--jq" and i + 1 < len(args):
            jq_expr = args[i + 1]
            i += 1
        elif arg.startswith("--jq="):
            jq_expr = arg.split("=", 1)[1]
        elif not arg.startswith("-") and endpoint is None:
            endpoint = arg
        i += 1

    if endpoint is None:
        save()
        sys.stderr.write(f"Missing api endpoint: {args}\\n")
        sys.exit(1)

    parsed = urlsplit(endpoint)
    path = parsed.path
    query = parse_qs(parsed.query)

    if path.startswith("repos/") and path.endswith("/releases"):
        raw_per_page = query.get("per_page", ["30"])[0]
        try:
            per_page = int(raw_per_page)
        except ValueError:
            per_page = 30
        per_page = max(1, min(per_page, 100))

        releases_list = []
        for tag, rel in state.get("releases", {}).items():
            releases_list.append({
                "tag_name": tag,
                "draft": bool(rel.get("isDraft", False)),
                "assets": rel.get("assets", []),
            })

        save()
        if paginate:
            pages = [
                releases_list[idx:idx + per_page]
                for idx in range(0, len(releases_list), per_page)
            ]
            if not pages:
                pages = [[]]
            if slurp:
                payload_text = json.dumps(pages)
            else:
                payload_text = "\\n".join(json.dumps(page) for page in pages)
        else:
            payload_text = json.dumps(releases_list[:per_page])

        emit_json(payload_text, jq_expr)
        sys.exit(0)

    if path.startswith("repos/") and path.endswith("/commits"):
        raw_per_page = query.get("per_page", ["30"])[0]
        try:
            per_page = int(raw_per_page)
        except ValueError:
            per_page = 30
        per_page = max(1, min(per_page, 100))

        sha_param = query.get("sha", [None])[0]
        raw_history = state.get("commit_history")
        if raw_history is None:
            history = [{"sha": sha_param}] if sha_param else []
        else:
            history = [
                item if isinstance(item, dict) else {"sha": str(item)}
                for item in raw_history
            ]
        save()
        emit_json(json.dumps(history[:per_page]), jq_expr)
        sys.exit(0)

    if path.startswith("repos/") and "/commits/" in path:
        ref = path.split("/commits/", 1)[1]
        commits = state.get("commits", {})
        if ref not in commits:
            save()
            sys.stderr.write(f"commit not found: {ref}\\n")
            sys.exit(1)
        commit_val = commits[ref]
        payload = commit_val if isinstance(commit_val, dict) else {"sha": commit_val}
        save()
        emit_json(json.dumps(payload), jq_expr)
        sys.exit(0)

    if path.startswith("repos/") and "/compare/" in path:
        spec = path.split("/compare/", 1)[1]
        compares = state.get("compare", {})
        if spec not in compares:
            save()
            sys.stderr.write(f"compare not found: {spec}\\n")
            sys.exit(1)
        save()
        emit_json(json.dumps(compares[spec]), jq_expr)
        sys.exit(0)

    if path.startswith("repos/") and "/actions/workflows/" in path and path.endswith("/runs"):
        workflow_id = path.split("/actions/workflows/", 1)[1][:-len("/runs")]
        raw_per_page = query.get("per_page", ["30"])[0]
        try:
            per_page = int(raw_per_page)
        except ValueError:
            per_page = 30
        per_page = max(1, min(per_page, 100))

        head_sha_filter = query.get("head_sha", [None])[0]
        if workflow_id == "ci.yml" and head_sha_filter is not None:
            remaining_failures = int(state.get("fail_next_ci_head_sha_queries", 0))
            if remaining_failures > 0:
                state["fail_next_ci_head_sha_queries"] = remaining_failures - 1
                save()
                sys.stderr.write("simulated ci runs query failure\\n")
                sys.exit(1)
        branch_filter = query.get("branch", [None])[0]
        status_filter = query.get("status", [None])[0]
        runs = list(state.get("workflow_runs", {}).get(workflow_id, []))
        if head_sha_filter is not None:
            runs = [
                run for run in runs
                if "head_sha" not in run or run.get("head_sha") == head_sha_filter
            ]
        if branch_filter is not None:
            runs = [
                run for run in runs
                if "head_branch" not in run or run.get("head_branch") == branch_filter
            ]
        if status_filter is not None:
            runs = [
                run for run in runs
                if run.get("status") == status_filter or run.get("conclusion") == status_filter
            ]

        payload = {
            "total_count": len(runs),
            "workflow_runs": runs[:per_page],
        }
        save()
        emit_json(json.dumps(payload), jq_expr)
        sys.exit(0)

    if path.startswith("repos/") and "/actions/runs/" in path and path.endswith("/jobs"):
        run_id = path.split("/actions/runs/", 1)[1][:-len("/jobs")]
        raw_per_page = query.get("per_page", ["30"])[0]
        try:
            per_page = int(raw_per_page)
        except ValueError:
            per_page = 30
        per_page = max(1, min(per_page, 100))

        run_jobs_map = state.get("run_jobs", {})
        if run_id in run_jobs_map:
            jobs_list = list(run_jobs_map[run_id])
        else:
            # Default completed green ci.yml runs in legacy fixtures to having passed verify / Verify Gate
            # unless the test explicitly specifies run_jobs for that run_id.
            jobs_list = []
            for candidate in state.get("workflow_runs", {}).get("ci.yml", []):
                if (
                    str(candidate.get("id")) == run_id
                    and candidate.get("status") == "completed"
                    and candidate.get("conclusion") == "success"
                ):
                    jobs_list = [
                        {
                            "name": "verify / Verify Gate",
                            "status": "completed",
                            "conclusion": "success",
                        }
                    ]
                    break
        save()
        if paginate:
            pages = [
                {"total_count": len(jobs_list), "jobs": jobs_list[idx:idx + per_page]}
                for idx in range(0, len(jobs_list), per_page)
            ]
            if not pages:
                pages = [{"total_count": 0, "jobs": []}]
            if slurp:
                payload_text = json.dumps(pages)
            else:
                payload_text = "\\n".join(json.dumps(page) for page in pages)
        else:
            payload_text = json.dumps({"total_count": len(jobs_list), "jobs": jobs_list[:per_page]})
        emit_json(payload_text, jq_expr)
        sys.exit(0)

    if path.startswith("repos/") and "/actions/runs/" in path:
        run_id = path.split("/actions/runs/", 1)[1]
        runs_by_id = state.get("runs_by_id", {})
        run_obj = runs_by_id.get(run_id)
        if run_obj is None:
            for wf_runs in state.get("workflow_runs", {}).values():
                for candidate in wf_runs:
                    if str(candidate.get("id")) == run_id:
                        run_obj = candidate
                        break
                if run_obj is not None:
                    break
        if run_obj is None:
            save()
            sys.stderr.write(f"run not found: {run_id}\\n")
            sys.exit(1)
        save()
        emit_json(json.dumps(run_obj), jq_expr)
        sys.exit(0)

    save()
    sys.stderr.write(f"Unsupported api endpoint: {endpoint}\\n")
    sys.exit(1)

if len(args) >= 3 and args[0] == "release":
    sub = args[1]
    tag = args[2]
    releases = state.setdefault("releases", {})

    if sub == "view":
        if tag not in releases:
            save()
            sys.stderr.write(f"release not found: {tag}\\n")
            sys.exit(1)
        rel = releases[tag]
        out = {
            "isDraft": bool(rel.get("isDraft", False)),
            "assets": rel.get("assets", []),
        }
        save()
        print(json.dumps(out))
        sys.exit(0)

    if sub == "create":
        if state.get("fail_create_403"):
            save()
            sys.stderr.write(
                "HTTP 403: Resource not accessible by integration "
                "(https://api.github.com/repos/Kaleaon/Linkpoint-Android/releases)\\n"
            )
            sys.exit(1)
        if tag in releases:
            save()
            sys.stderr.write(f"release already exists: {tag}\\n")
            sys.exit(1)
        is_draft = "--draft" in args
        is_latest = any(a == "--latest=true" for a in args)
        title = ""
        if "--title" in args:
            title = args[args.index("--title") + 1]
        releases[tag] = {
            "isDraft": is_draft,
            "isLatest": is_latest,
            "title": title,
            "assets": [],
        }
        if not is_draft and is_latest:
            state["latest_tag"] = tag
        save()
        sys.exit(0)

    if sub == "edit":
        if state.get("fail_edit_403"):
            save()
            sys.stderr.write(
                "HTTP 403: Resource not accessible by integration "
                "(https://api.github.com/repos/Kaleaon/Linkpoint-Android/releases/1)\\n"
            )
            sys.exit(1)
        if tag not in releases:
            save()
            sys.stderr.write(f"release not found: {tag}\\n")
            sys.exit(1)
        rel = releases[tag]
        if "--title" in args:
            rel["title"] = args[args.index("--title") + 1]
        if "--draft=false" in args:
            rel["isDraft"] = False
        elif "--draft=true" in args:
            rel["isDraft"] = True
        for a in args:
            if a == "--latest=true":
                rel["isLatest"] = True
                if not rel["isDraft"]:
                    state["latest_tag"] = tag
            elif a == "--latest=false":
                rel["isLatest"] = False
        save()
        sys.exit(0)

    if sub == "upload":
        if tag not in releases:
            save()
            sys.stderr.write(f"release not found: {tag}\\n")
            sys.exit(1)
        remaining_failures = int(state.get("fail_next_uploads", 0))
        if remaining_failures > 0:
            state["fail_next_uploads"] = remaining_failures - 1
            save()
            sys.stderr.write("simulated transient upload timeout\\n")
            sys.exit(1)
        rel = releases[tag]
        clobber = "--clobber" in args
        file_args = [a for a in args[3:] if not a.startswith("-")]
        by_name = {a["name"]: a for a in rel.get("assets", [])}
        for file_path in file_args:
            p = Path(file_path)
            name = p.name
            if name in by_name and not clobber:
                save()
                sys.stderr.write(f"asset already exists without --clobber: {name}\\n")
                sys.exit(1)
            digest_mode = state.get("upload_digest_mode", "sha256")
            if digest_mode == "null":
                digest = None
            elif digest_mode == "corrupt":
                digest = "sha256:" + ("0" * 64)
            else:
                digest = "sha256:" + hashlib.sha256(p.read_bytes()).hexdigest()
            by_name[name] = {"name": name, "size": p.stat().st_size, "digest": digest}
        rel["assets"] = list(by_name.values())
        save()
        sys.exit(0)

save()
sys.stderr.write(f"Unsupported gh invocation: {args}\\n")
sys.exit(1)
"""


def _load_publish_job_steps(job_name: str) -> dict[str, str]:
    ruby_script = (
        'require "yaml"; require "json"; '
        'wf = YAML.safe_load(File.read(ARGV[0], encoding: "UTF-8"), permitted_classes: [Symbol], aliases: true); '
        'steps = wf.fetch("jobs").fetch(ARGV[1]).fetch("steps"); '
        'out = {}; '
        'steps.each { |s| out[s["id"] || s["name"]] = s["run"] if s.is_a?(Hash) && s["run"] }; '
        'puts JSON.generate(out)'
    )
    proc = subprocess.run(
        ["ruby", "-e", ruby_script, str(PUBLISH_YML), job_name],
        capture_output=True,
        text=True,
        check=True,
    )
    return json.loads(proc.stdout)


def _load_all_publish_run_steps() -> dict[str, dict[str, str]]:
    ruby_script = (
        'require "yaml"; require "json"; '
        'wf = YAML.safe_load(File.read(ARGV[0], encoding: "UTF-8"), permitted_classes: [Symbol], aliases: true); '
        'out = {}; '
        'wf.fetch("jobs").each do |job_name, job| '
        '  next unless job.is_a?(Hash) && job["steps"].is_a?(Array); '
        '  job_steps = {}; '
        '  job["steps"].each { |s| job_steps[s["id"] || s["name"]] = s["run"] if s.is_a?(Hash) && s["run"] }; '
        '  out[job_name] = job_steps unless job_steps.empty?; '
        'end; '
        'puts JSON.generate(out)'
    )
    proc = subprocess.run(
        ["ruby", "-e", ruby_script, str(PUBLISH_YML)],
        capture_output=True,
        text=True,
        check=True,
    )
    return json.loads(proc.stdout)


def _load_publish_release_steps() -> dict[str, str]:
    return _load_publish_job_steps("release")


def _parse_github_output(path: Path) -> dict[str, str]:
    outputs: dict[str, str] = {}
    lines = path.read_text(encoding="utf-8").splitlines()
    i = 0
    while i < len(lines):
        line = lines[i]
        if "<<EOF" in line:
            key = line.split("<<EOF", 1)[0]
            val_lines: list[str] = []
            i += 1
            while i < len(lines) and lines[i] != "EOF":
                val_lines.append(lines[i])
                i += 1
            outputs[key] = "\n".join(val_lines)
        elif "=" in line:
            key, val = line.split("=", 1)
            outputs[key] = val
        i += 1
    return outputs


class PublishWorkflowSimulationTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls) -> None:
        super().setUpClass()
        cls._scripts = _load_publish_release_steps()
        cls._check_changes_scripts = _load_publish_job_steps("check-changes")
        cls._verify_scripts = _load_publish_job_steps("verify")
        cls._build_scripts = _load_publish_job_steps("build")
        cls._build_wear_scripts = _load_publish_job_steps("build-wear")

    def _setup_workspace(
        self,
        *,
        run_number: int,
        initial_state: dict,
        include_native_symbols: bool = False,
        include_wear_apk: bool = True,
    ) -> tuple[Path, Path, dict[str, str]]:
        workdir = Path(self.enterContext(tempfile.TemporaryDirectory()))
        bin_dir = workdir / "bin"
        bin_dir.mkdir()
        gh_bin = bin_dir / "gh"
        gh_bin.write_text(FAKE_GH_SCRIPT, encoding="utf-8")
        gh_bin.chmod(gh_bin.stat().st_mode | stat.S_IXUSR)

        apksigner_bin = bin_dir / "apksigner"
        apksigner_bin.write_text(FAKE_APKSIGNER_SCRIPT, encoding="utf-8")
        apksigner_bin.chmod(apksigner_bin.stat().st_mode | stat.S_IXUSR)

        state_file = workdir / "gh_state.json"
        state_file.write_text(json.dumps(initial_state, indent=2), encoding="utf-8")

        assets_dir = workdir / "release-assets"
        assets_dir.mkdir()
        n = run_number - 102
        version_name = f"2.{n // 1000}.{n % 1000}"
        apk_name = f"Linkpoint-{version_name}.apk"
        apk_bytes = b"PK\x03\x04fake-signed-release-apk-bytes"
        (assets_dir / apk_name).write_bytes(apk_bytes)
        apk_sha = hashlib.sha256(apk_bytes).hexdigest()
        (assets_dir / f"{apk_name}.sha256").write_text(f"{apk_sha}  {apk_name}\n", encoding="utf-8")

        if include_wear_apk:
            wear_apk_name = f"Linkpoint-Wear-{version_name}.apk"
            wear_apk_bytes = b"PK\x03\x04fake-signed-wear-release-apk-bytes"
            (assets_dir / wear_apk_name).write_bytes(wear_apk_bytes)
            wear_apk_sha = hashlib.sha256(wear_apk_bytes).hexdigest()
            (assets_dir / f"{wear_apk_name}.sha256").write_text(
                f"{wear_apk_sha}  {wear_apk_name}\n",
                encoding="utf-8",
            )

        if include_native_symbols:
            sym_name = f"Linkpoint-{version_name}-native-symbols.zip"
            sym_bytes = b"PK\x03\x04fake-native-debug-symbols-zip"
            (assets_dir / sym_name).write_bytes(sym_bytes)
            sym_sha = hashlib.sha256(sym_bytes).hexdigest()
            (assets_dir / f"{sym_name}.sha256").write_text(f"{sym_sha}  {sym_name}\n", encoding="utf-8")

        (workdir / "release-body.md").write_text("Test release notes\n", encoding="utf-8")

        base_env = os.environ.copy()
        base_env.update({
            "PATH": f"{bin_dir}:{os.environ['PATH']}",
            "FAKE_GH_STATE": str(state_file),
            "GH_TOKEN": "fake-token",
            "GH_REPO": "Kaleaon/Linkpoint-Android",
            "REPO": "Kaleaon/Linkpoint-Android",
            "GITHUB_REPOSITORY": "Kaleaon/Linkpoint-Android",
            "RUN_NUMBER": str(run_number),
            "COMMIT_SHA": "0123456789abcdef0123456789abcdef01234567",
            "UPLOAD_RETRY_BASE_SECONDS": "0",
            "INSTRUMENTATION_OVERRIDE": "false",
            "APKSIGNER_BIN": str(apksigner_bin),
            "RELEASE_SIGNING_CERT_SHA256": DEFAULT_RELEASE_CERT_SHA256,
            "FAKE_APKSIGNER_CERT_SHA256": DEFAULT_RELEASE_CERT_SHA256,
        })
        return workdir, state_file, base_env

    def _run_step(
        self,
        step_key: str,
        workdir: Path,
        env: dict[str, str],
        *,
        job: str = "release",
    ) -> tuple[subprocess.CompletedProcess[str], dict[str, str]]:
        scripts_by_job = {
            "release": self._scripts,
            "check-changes": self._check_changes_scripts,
            "verify": self._verify_scripts,
            "build": self._build_scripts,
            "build-wear": self._build_wear_scripts,
        }
        scripts = scripts_by_job[job]
        out_file = workdir / f"github_output_{job}_{step_key.replace(' ', '_')}.txt"
        out_file.write_text("", encoding="utf-8")
        summary_file = workdir / f"github_summary_{job}_{step_key.replace(' ', '_')}.md"
        summary_file.write_text("", encoding="utf-8")
        step_env = env.copy()
        step_env["GITHUB_OUTPUT"] = str(out_file)
        step_env.setdefault("GITHUB_STEP_SUMMARY", str(summary_file))
        proc = subprocess.run(
            ["bash", "-c", scripts[step_key]],
            cwd=workdir,
            env=step_env,
            capture_output=True,
            text=True,
            check=False,
        )
        return proc, _parse_github_output(out_file)

    def _run_metadata(self, workdir: Path, env: dict[str, str]) -> dict[str, str]:
        proc, outputs = self._run_step("metadata", workdir, env)
        self.assertEqual(proc.returncode, 0, msg=f"metadata failed:\n{proc.stdout}\n{proc.stderr}")
        return outputs

    def test_display_version_rolls_2_0_999_to_2_1_0(self) -> None:
        # Joe, Dec 19, 2026: n = run - 102; display 2.(n/1000).(n%1000),
        # so n=999 -> 2.0.999 and n=1000 -> 2.1.0, never 2.0.1000.
        # Tags stay v2.0.0.<run> and versionCode stays 1000 + run.
        for run_number, expected_name in ((1101, "2.0.999"), (1102, "2.1.0")):
            with self.subTest(run_number=run_number):
                workdir, _state_file, env = self._setup_workspace(
                    run_number=run_number,
                    initial_state={"releases": {}, "latest_tag": None, "commits": {}},
                )
                metadata = self._run_metadata(workdir, env)
                self.assertEqual(metadata["version_name"], expected_name)
                self.assertEqual(metadata["version_code"], str(1000 + run_number))
                self.assertEqual(metadata["wear_version_code"], str(100000000 + 1000 + run_number))
                self.assertNotEqual(metadata["version_code"], metadata["wear_version_code"])
                self.assertLessEqual(int(metadata["wear_version_code"]), 2100000000)
                self.assertEqual(metadata["apk_filename"], f"Linkpoint-{expected_name}.apk")

    def test_phone_and_wear_version_codes_are_distinct_and_bounded(self) -> None:
        run_number = 412
        workdir, _state_file, base_env = self._setup_workspace(
            run_number=run_number,
            initial_state={"releases": {}, "latest_tag": None, "commits": {}},
        )
        phone_proc, phone_out = self._run_step("version", workdir, base_env, job="build")
        self.assertEqual(phone_proc.returncode, 0, msg=f"{phone_proc.stdout}\n{phone_proc.stderr}")
        wear_proc, wear_out = self._run_step("version", workdir, base_env, job="build-wear")
        self.assertEqual(wear_proc.returncode, 0, msg=f"{wear_proc.stdout}\n{wear_proc.stderr}")

        self.assertEqual(phone_out["code"], str(1000 + run_number))
        self.assertEqual(wear_out["phone_code"], str(1000 + run_number))
        self.assertEqual(wear_out["wear_code"], str(100000000 + 1000 + run_number))
        self.assertNotEqual(phone_out["code"], wear_out["wear_code"])
        self.assertLessEqual(int(phone_out["code"]), 2100000000)
        self.assertLessEqual(int(wear_out["wear_code"]), 2100000000)
        self.assertEqual(phone_out["name"], wear_out["name"])

        # Exceeding Google Play's 2100000000 versionCode limit must fail fast in both
        # build-wear version computation and release metadata derivation.
        overflow_run = 2000000000
        overflow_env = base_env.copy()
        overflow_env["RUN_NUMBER"] = str(overflow_run)
        overflow_wear_proc, _ = self._run_step("version", workdir, overflow_env, job="build-wear")
        self.assertNotEqual(overflow_wear_proc.returncode, 0)
        self.assertIn("2100000000", overflow_wear_proc.stderr)

        overflow_workdir, _state_file, overflow_release_env = self._setup_workspace(
            run_number=overflow_run,
            initial_state={"releases": {}, "latest_tag": None, "commits": {}},
        )
        overflow_meta_proc, _ = self._run_step("metadata", overflow_workdir, overflow_release_env)
        self.assertNotEqual(overflow_meta_proc.returncode, 0)
        self.assertIn("2100000000", overflow_meta_proc.stderr)

    def test_wear_apk_verification_rejects_duplicate_phone_version_code(self) -> None:
        run_number = 412
        phone_code = 1000 + run_number
        wear_code = 100000000 + 1000 + run_number
        n = run_number - 102
        version_name = f"2.{n // 1000}.{n % 1000}"

        def run_wear_apk_check(reported_code: int, expected_wear_code: int) -> subprocess.CompletedProcess[str]:
            workdir, env = self._setup_build_verify_workspace()
            env.update({
                "VERSION_NAME": version_name,
                "EXPECTED_WEAR_VERSION_CODE": str(expected_wear_code),
                "PHONE_VERSION_CODE": str(phone_code),
                "FAKE_WEAR_VERSION_CODE": str(reported_code),
            })
            proc, _ = self._run_step("wear-apk", workdir, env, job="build-wear")
            return proc

        ok_proc = run_wear_apk_check(reported_code=wear_code, expected_wear_code=wear_code)
        self.assertEqual(ok_proc.returncode, 0, msg=f"{ok_proc.stdout}\n{ok_proc.stderr}")

        # Even if EXPECTED_WEAR_VERSION_CODE were mistakenly equal to PHONE_VERSION_CODE,
        # the distinctness guardrail must fail.
        dup_proc = run_wear_apk_check(reported_code=phone_code, expected_wear_code=phone_code)
        self.assertNotEqual(dup_proc.returncode, 0)
        self.assertIn("must differ from phone versionCode", dup_proc.stderr)

        # If the APK reports the phone code instead of the expected Wear code, fail fast.
        mismatch_proc = run_wear_apk_check(reported_code=phone_code, expected_wear_code=wear_code)
        self.assertNotEqual(mismatch_proc.returncode, 0)
        self.assertIn("versionCode mismatch", mismatch_proc.stderr)

    def _env_with_metadata(self, base_env: dict[str, str], metadata: dict[str, str], run_number: int) -> dict[str, str]:
        env = base_env.copy()
        env.update({
            "RELEASE_TAG": f"v2.0.0.{run_number}",
            "RELEASE_TITLE": f"Linkpoint {metadata['version_name']}",
            "VERSION_CODE": metadata["version_code"],
            "WEAR_VERSION_CODE": metadata["wear_version_code"],
            "APK_FILENAME": metadata["apk_filename"],
            "SHA256_FILENAME": metadata["sha256_filename"],
            "APK_SHA256": metadata["apk_sha256"],
            "WEAR_APK_FILENAME": metadata["wear_apk_filename"],
            "WEAR_SHA256_FILENAME": metadata["wear_sha256_filename"],
            "WEAR_APK_SHA256": metadata["wear_apk_sha256"],
            "HAS_NATIVE_SYMBOLS": metadata["has_native_symbols"],
            "NATIVE_SYMBOLS_FILENAME": metadata["native_symbols_filename"],
            "NATIVE_SYMBOLS_SHA256_FILENAME": metadata["native_symbols_sha256_filename"],
            "NATIVE_SYMBOLS_SHA256": metadata["native_symbols_sha256"],
        })
        return env

    def test_normal_publish_creates_draft_uploads_and_promotes_with_native_symbols(self) -> None:
        run_number = 200
        initial_state = {
            "latest_tag": "v2.0.0.199",
            "releases": {
                "v2.0.0.199": {"isDraft": False, "isLatest": True, "assets": []},
            },
        }
        workdir, state_file, base_env = self._setup_workspace(
            run_number=run_number,
            initial_state=initial_state,
            include_native_symbols=True,
        )
        metadata = self._run_metadata(workdir, base_env)
        env = self._env_with_metadata(base_env, metadata, run_number)

        guard_proc, guard_out = self._run_step("release-guard", workdir, env)
        self.assertEqual(guard_proc.returncode, 0, msg=guard_proc.stderr)
        self.assertEqual(guard_out["should_publish"], "true")
        self.assertEqual(guard_out["is_latest"], "true")
        self.assertEqual(guard_out["release_state"], "missing")

        env["IS_LATEST"] = guard_out["is_latest"]
        env["RELEASE_STATE"] = guard_out["release_state"]
        pub_proc, _ = self._run_step("Publish GitHub Release", workdir, env)
        self.assertEqual(pub_proc.returncode, 0, msg=f"{pub_proc.stdout}\n{pub_proc.stderr}")

        state = json.loads(state_file.read_text(encoding="utf-8"))
        rel = state["releases"]["v2.0.0.200"]
        self.assertFalse(rel["isDraft"])
        self.assertTrue(rel["isLatest"])
        self.assertEqual(state["latest_tag"], "v2.0.0.200")
        self.assertEqual(
            {a["name"] for a in rel["assets"]},
            {
                "Linkpoint-2.0.98.apk",
                "Linkpoint-2.0.98.apk.sha256",
                "Linkpoint-Wear-2.0.98.apk",
                "Linkpoint-Wear-2.0.98.apk.sha256",
                "Linkpoint-2.0.98-native-symbols.zip",
                "Linkpoint-2.0.98-native-symbols.zip.sha256",
            },
        )
        # Phone APK must be uploaded before the Wear OS APK so older phone updaters match phone first.
        upload_cmds = [cmd for cmd in state["log"] if cmd[:2] == ["release", "upload"]]
        self.assertEqual(len(upload_cmds), 1)
        uploaded_names = [Path(arg).name for arg in upload_cmds[0][3:] if not arg.startswith("-")]
        self.assertLess(
            uploaded_names.index("Linkpoint-2.0.98.apk"),
            uploaded_names.index("Linkpoint-Wear-2.0.98.apk"),
        )

        # Rerun after complete published release skips cleanly with exit 0.
        rerun_proc, rerun_out = self._run_step("release-guard", workdir, env)
        self.assertEqual(rerun_proc.returncode, 0, msg=rerun_proc.stderr)
        self.assertEqual(rerun_out["should_publish"], "false")
        self.assertEqual(rerun_out["release_state"], "published")

    def test_upload_failure_leaves_draft_without_changing_latest_and_recovers_on_rerun(self) -> None:
        run_number = 205
        initial_state = {
            "latest_tag": "v2.0.0.204",
            "fail_next_uploads": 3,
            "releases": {
                "v2.0.0.204": {"isDraft": False, "isLatest": True, "assets": []},
            },
        }
        workdir, state_file, base_env = self._setup_workspace(
            run_number=run_number,
            initial_state=initial_state,
            include_native_symbols=False,
        )
        metadata = self._run_metadata(workdir, base_env)
        env = self._env_with_metadata(base_env, metadata, run_number)

        guard_proc, guard_out = self._run_step("release-guard", workdir, env)
        self.assertEqual(guard_proc.returncode, 0, msg=guard_proc.stderr)
        self.assertEqual(guard_out["release_state"], "missing")

        env["IS_LATEST"] = guard_out["is_latest"]
        env["RELEASE_STATE"] = guard_out["release_state"]
        pub_proc, _ = self._run_step("Publish GitHub Release", workdir, env)
        self.assertNotEqual(pub_proc.returncode, 0)
        self.assertIn("Failed to upload release assets", pub_proc.stderr)

        # After failure: release is still a draft and /releases/latest is untouched.
        state = json.loads(state_file.read_text(encoding="utf-8"))
        self.assertTrue(state["releases"]["v2.0.0.205"]["isDraft"])
        self.assertEqual(state["latest_tag"], "v2.0.0.204")

        # Rerun: release-guard detects draft and resumes; Publish edits draft, uploads, promotes.
        rerun_guard_proc, rerun_guard_out = self._run_step("release-guard", workdir, env)
        self.assertEqual(rerun_guard_proc.returncode, 0, msg=rerun_guard_proc.stderr)
        self.assertEqual(rerun_guard_out["should_publish"], "true")
        self.assertEqual(rerun_guard_out["is_latest"], "true")
        self.assertEqual(rerun_guard_out["release_state"], "draft")

        env["IS_LATEST"] = rerun_guard_out["is_latest"]
        env["RELEASE_STATE"] = rerun_guard_out["release_state"]
        rerun_pub_proc, _ = self._run_step("Publish GitHub Release", workdir, env)
        self.assertEqual(rerun_pub_proc.returncode, 0, msg=f"{rerun_pub_proc.stdout}\n{rerun_pub_proc.stderr}")

        final_state = json.loads(state_file.read_text(encoding="utf-8"))
        self.assertFalse(final_state["releases"]["v2.0.0.205"]["isDraft"])
        self.assertTrue(final_state["releases"]["v2.0.0.205"]["isLatest"])
        self.assertEqual(final_state["latest_tag"], "v2.0.0.205")
        self.assertEqual(
            {a["name"] for a in final_state["releases"]["v2.0.0.205"]["assets"]},
            {
                "Linkpoint-2.0.103.apk",
                "Linkpoint-2.0.103.apk.sha256",
                "Linkpoint-Wear-2.0.103.apk",
                "Linkpoint-Wear-2.0.103.apk.sha256",
            },
        )

    def test_partial_published_release_is_repaired_instead_of_skipped(self) -> None:
        run_number = 210
        initial_state = {
            "latest_tag": "v2.0.0.209",
            "releases": {
                "v2.0.0.209": {"isDraft": False, "isLatest": True, "assets": []},
                # Published release missing its .sha256 asset (and wrong APK size).
                "v2.0.0.210": {
                    "isDraft": False,
                    "isLatest": False,
                    "assets": [{"name": "Linkpoint-2.0.108.apk", "size": 1}],
                },
            },
        }
        workdir, state_file, base_env = self._setup_workspace(
            run_number=run_number,
            initial_state=initial_state,
            include_native_symbols=False,
        )
        metadata = self._run_metadata(workdir, base_env)
        env = self._env_with_metadata(base_env, metadata, run_number)

        guard_proc, guard_out = self._run_step("release-guard", workdir, env)
        self.assertEqual(guard_proc.returncode, 0, msg=guard_proc.stderr)
        self.assertEqual(guard_out["should_publish"], "true")
        self.assertEqual(guard_out["is_latest"], "true")
        self.assertEqual(guard_out["release_state"], "partial_published")

        env["IS_LATEST"] = guard_out["is_latest"]
        env["RELEASE_STATE"] = guard_out["release_state"]
        pub_proc, _ = self._run_step("Publish GitHub Release", workdir, env)
        self.assertEqual(pub_proc.returncode, 0, msg=f"{pub_proc.stdout}\n{pub_proc.stderr}")

        state = json.loads(state_file.read_text(encoding="utf-8"))
        self.assertFalse(state["releases"]["v2.0.0.210"]["isDraft"])
        self.assertTrue(state["releases"]["v2.0.0.210"]["isLatest"])
        self.assertEqual(state["latest_tag"], "v2.0.0.210")
        self.assertEqual(
            {a["name"] for a in state["releases"]["v2.0.0.210"]["assets"]},
            {
                "Linkpoint-2.0.108.apk",
                "Linkpoint-2.0.108.apk.sha256",
                "Linkpoint-Wear-2.0.108.apk",
                "Linkpoint-Wear-2.0.108.apk.sha256",
            },
        )

    def test_is_latest_ignores_higher_drafts_and_respects_higher_published(self) -> None:
        run_number = 215
        # Higher draft v2.0.0.220 should be ignored when computing is_latest.
        initial_state = {
            "latest_tag": "v2.0.0.214",
            "releases": {
                "v2.0.0.214": {"isDraft": False, "isLatest": True, "assets": []},
                "v2.0.0.220": {"isDraft": True, "isLatest": False, "assets": []},
            },
        }
        workdir, _, base_env = self._setup_workspace(
            run_number=run_number,
            initial_state=initial_state,
        )
        metadata = self._run_metadata(workdir, base_env)
        env = self._env_with_metadata(base_env, metadata, run_number)

        guard_proc, guard_out = self._run_step("release-guard", workdir, env)
        self.assertEqual(guard_proc.returncode, 0, msg=guard_proc.stderr)
        self.assertEqual(guard_out["is_latest"], "true")

        # Higher published v2.0.0.220 should force is_latest=false.
        initial_state2 = {
            "latest_tag": "v2.0.0.220",
            "releases": {
                "v2.0.0.220": {"isDraft": False, "isLatest": True, "assets": []},
            },
        }
        workdir2, _, base_env2 = self._setup_workspace(
            run_number=run_number,
            initial_state=initial_state2,
        )
        metadata2 = self._run_metadata(workdir2, base_env2)
        env2 = self._env_with_metadata(base_env2, metadata2, run_number)

        guard_proc2, guard_out2 = self._run_step("release-guard", workdir2, env2)
        self.assertEqual(guard_proc2.returncode, 0, msg=guard_proc2.stderr)
        self.assertEqual(guard_out2["is_latest"], "false")

    def test_release_guard_paginates_past_first_100_releases(self) -> None:
        # Place 100 drafts on page 1 and the highest published release on page 2.
        releases: dict[str, dict] = {
            f"v2.0.0.{i}": {"isDraft": True, "isLatest": False, "assets": []}
            for i in range(500, 600)
        }
        releases["v2.0.0.120"] = {"isDraft": False, "isLatest": False, "assets": []}
        releases["v2.0.0.350"] = {"isDraft": False, "isLatest": True, "assets": []}

        # Current run 300 is older than page-2 published release v2.0.0.350 -> is_latest=false.
        workdir, _, base_env = self._setup_workspace(
            run_number=300,
            initial_state={"latest_tag": "v2.0.0.350", "releases": releases},
        )
        metadata = self._run_metadata(workdir, base_env)
        env = self._env_with_metadata(base_env, metadata, 300)
        guard_proc, guard_out = self._run_step("release-guard", workdir, env)
        self.assertEqual(guard_proc.returncode, 0, msg=guard_proc.stderr)
        self.assertEqual(guard_out["should_publish"], "true")
        self.assertEqual(guard_out["is_latest"], "false")
        self.assertIn("latest published tag: v2.0.0.350, latest run: 350", guard_proc.stdout)

        # Current run 360 is newer than page-2 published release v2.0.0.350 -> is_latest=true.
        workdir2, _, base_env2 = self._setup_workspace(
            run_number=360,
            initial_state={"latest_tag": "v2.0.0.350", "releases": releases},
        )
        metadata2 = self._run_metadata(workdir2, base_env2)
        env2 = self._env_with_metadata(base_env2, metadata2, 360)
        guard_proc2, guard_out2 = self._run_step("release-guard", workdir2, env2)
        self.assertEqual(guard_proc2.returncode, 0, msg=guard_proc2.stderr)
        self.assertEqual(guard_out2["should_publish"], "true")
        self.assertEqual(guard_out2["is_latest"], "true")
        self.assertIn("latest published tag: v2.0.0.350, latest run: 350", guard_proc2.stdout)

    def test_check_changes_paginates_past_first_100_releases(self) -> None:
        # Page 1 has 100 older releases; page 2 has the newest published release v2.0.0.250.
        releases: dict[str, dict] = {
            f"v2.0.0.{i}": {"isDraft": False, "isLatest": False, "assets": []}
            for i in range(1, 101)
        }
        releases["v2.0.0.250"] = {"isDraft": False, "isLatest": True, "assets": []}
        head_sha = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
        prev_sha = "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb"

        # Same commit as page-2 v2.0.0.250 -> should_publish=false.
        workdir, _, base_env = self._setup_workspace(
            run_number=251,
            initial_state={
                "releases": releases,
                "commits": {"v2.0.0.250": head_sha},
            },
        )
        env = base_env.copy()
        env.update({"EVENT_NAME": "schedule", "HEAD_SHA": head_sha})
        proc, out = self._run_step("check", workdir, env, job="check-changes")
        self.assertEqual(proc.returncode, 0, msg=f"{proc.stdout}\n{proc.stderr}")
        self.assertEqual(out["should_publish"], "false")
        self.assertIn("Latest release tag: v2.0.0.250", proc.stdout)

        # Non-docs change since page-2 v2.0.0.250 with green ci.yml run -> should_publish=true.
        workdir2, _, base_env2 = self._setup_workspace(
            run_number=251,
            initial_state={
                "releases": releases,
                "commits": {"v2.0.0.250": prev_sha},
                "commit_history": [head_sha, prev_sha],
                "compare": {
                    f"{prev_sha}...{head_sha}": {
                        "status": "ahead",
                        "files": [{"filename": "app/src/main/kotlin/App.kt"}],
                    }
                },
                "workflow_runs": {
                    "ci.yml": [
                        {
                            "id": 9001,
                            "head_sha": head_sha,
                            "head_branch": "main",
                            "event": "push",
                            "status": "completed",
                            "conclusion": "success",
                            "created_at": "2026-12-23T01:00:00Z",
                        },
                    ],
                },
            },
        )
        env2 = base_env2.copy()
        env2.update({"EVENT_NAME": "schedule", "HEAD_SHA": head_sha})
        proc2, out2 = self._run_step("check", workdir2, env2, job="check-changes")
        self.assertEqual(proc2.returncode, 0, msg=f"{proc2.stdout}\n{proc2.stderr}")
        self.assertEqual(out2["should_publish"], "true")
        self.assertEqual(out2["target_sha"], head_sha)
        self.assertEqual(out2["verification_mode"], "ci-run")
        self.assertEqual(out2["ci_run_id"], "9001")
        self.assertIn("Latest release tag: v2.0.0.250", proc2.stdout)

    def test_zero_releases_handles_empty_slurped_pages(self) -> None:
        head_sha = "cccccccccccccccccccccccccccccccccccccccc"
        workdir, _, base_env = self._setup_workspace(
            run_number=105,
            initial_state={
                "releases": {},
                "commit_history": [head_sha],
                "workflow_runs": {
                    "ci.yml": [
                        {
                            "id": 9002,
                            "head_sha": head_sha,
                            "head_branch": "main",
                            "event": "push",
                            "status": "completed",
                            "conclusion": "success",
                            "created_at": "2026-12-23T01:00:00Z",
                        },
                    ],
                },
            },
        )
        check_env = base_env.copy()
        check_env.update({
            "EVENT_NAME": "schedule",
            "HEAD_SHA": head_sha,
        })
        check_proc, check_out = self._run_step("check", workdir, check_env, job="check-changes")
        self.assertEqual(check_proc.returncode, 0, msg=f"{check_proc.stdout}\n{check_proc.stderr}")
        self.assertEqual(check_out["should_publish"], "true")
        self.assertEqual(check_out["target_sha"], head_sha)
        self.assertEqual(check_out["verification_mode"], "ci-run")
        self.assertEqual(check_out["ci_run_id"], "9002")

        metadata = self._run_metadata(workdir, base_env)
        guard_env = self._env_with_metadata(base_env, metadata, 105)
        guard_proc, guard_out = self._run_step("release-guard", workdir, guard_env)
        self.assertEqual(guard_proc.returncode, 0, msg=f"{guard_proc.stdout}\n{guard_proc.stderr}")
        self.assertEqual(guard_out["should_publish"], "true")
        self.assertEqual(guard_out["is_latest"], "true")

    def _run_check_changes_with_workflow_runs(
        self,
        *,
        event_name: str = "schedule",
        workflow_runs: dict[str, list[dict]] | None = None,
        current_run_id: str = "999999",
        commit_history: list[str] | None = None,
        extra_compare: dict[str, dict] | None = None,
        extra_state: dict | None = None,
        override_instrumentation_failure: str = "false",
        extra_env: dict[str, str] | None = None,
    ) -> tuple[subprocess.CompletedProcess[str], dict[str, str], str]:
        head_sha = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
        prev_sha = "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb"
        compare_map = {
            f"{prev_sha}...{head_sha}": {
                "status": "ahead",
                "files": [{"filename": "app/src/main/kotlin/App.kt"}],
            }
        }
        if extra_compare:
            compare_map.update(extra_compare)
        workdir, _, base_env = self._setup_workspace(
            run_number=711,
            initial_state={
                "releases": {
                    "v2.0.0.696": {"isDraft": False, "isLatest": True, "assets": []},
                },
                "commits": {"v2.0.0.696": prev_sha},
                "commit_history": commit_history if commit_history is not None else [head_sha, prev_sha],
                "compare": compare_map,
                "workflow_runs": workflow_runs or {},
                **(extra_state or {}),
            },
        )
        summary_file = workdir / "check_summary.md"
        summary_file.write_text("", encoding="utf-8")
        env = base_env.copy()
        env.update({
            "EVENT_NAME": event_name,
            "HEAD_SHA": head_sha,
            "CURRENT_RUN_ID": current_run_id,
            "OVERRIDE_INSTRUMENTATION_FAILURE": override_instrumentation_failure,
            "GITHUB_STEP_SUMMARY": str(summary_file),
        })
        if extra_env:
            env.update(extra_env)
        proc, out = self._run_step("check", workdir, env, job="check-changes")
        return proc, out, summary_file.read_text(encoding="utf-8")

    def test_check_changes_fails_loud_when_ci_failed(self) -> None:
        head_sha = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
        proc, out, summary = self._run_check_changes_with_workflow_runs(
            workflow_runs={
                "ci.yml": [
                    {
                        "id": 1001,
                        "head_sha": head_sha,
                        "head_branch": "main",
                        "event": "push",
                        "status": "completed",
                        "conclusion": "failure",
                        "created_at": "2026-12-23T01:00:00Z",
                    },
                ],
            },
        )
        self.assertNotEqual(proc.returncode, 0, msg=f"{proc.stdout}\n{proc.stderr}")
        self.assertEqual(out, {})
        self.assertIn("Blocked (failed)", summary)
        self.assertIn("v2.0.0.696", summary)
        self.assertIn(head_sha, summary)
        self.assertIn("1001", summary)

    def test_check_changes_rejects_stale_green_run_after_newer_failure(self) -> None:
        head_sha = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
        proc, out, summary = self._run_check_changes_with_workflow_runs(
            workflow_runs={
                "ci.yml": [
                    {"id": 1002, "head_sha": head_sha, "head_branch": "main", "event": "push",
                     "status": "completed", "conclusion": "failure", "created_at": "2026-12-23T02:00:00Z"},
                    {"id": 1001, "head_sha": head_sha, "head_branch": "main", "event": "push",
                     "status": "completed", "conclusion": "success", "created_at": "2026-12-23T01:00:00Z"},
                ],
            },
        )
        self.assertNotEqual(proc.returncode, 0, msg=f"{proc.stdout}\n{proc.stderr}")
        self.assertEqual(out, {})
        self.assertIn("Blocked (failed)", summary)
        self.assertIn("1002", summary)

    def test_check_changes_active_run_after_green_defers_without_verify_full(self) -> None:
        head_sha = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
        proc, out, summary = self._run_check_changes_with_workflow_runs(
            workflow_runs={
                "ci.yml": [
                    {"id": 1002, "head_sha": head_sha, "head_branch": "main", "event": "push",
                     "status": "in_progress", "conclusion": None, "created_at": "2026-12-23T02:00:00Z"},
                    {"id": 1001, "head_sha": head_sha, "head_branch": "main", "event": "push",
                     "status": "completed", "conclusion": "success", "created_at": "2026-12-23T01:00:00Z"},
                ],
            },
        )
        self.assertEqual(proc.returncode, 0, msg=f"{proc.stdout}\n{proc.stderr}")
        self.assertEqual(out["should_publish"], "false")
        self.assertEqual(out["verification_mode"], "none")
        self.assertEqual(out["ci_run_id"], "")
        self.assertIn("Deferred (awaiting green Verify Gate)", summary)
        self.assertIn("::warning title=Publish deferred (awaiting green Verify Gate)::", proc.stdout)

    def test_check_changes_fails_closed_when_head_ci_query_fails(self) -> None:
        head_sha = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
        proc, out, _summary = self._run_check_changes_with_workflow_runs(
            workflow_runs={
                "ci.yml": [
                    {"id": 1001, "head_sha": head_sha, "head_branch": "main", "event": "push",
                     "status": "completed", "conclusion": "success", "created_at": "2026-12-23T01:00:00Z"},
                ],
            },
            extra_state={"fail_next_ci_head_sha_queries": 1},
        )
        self.assertNotEqual(proc.returncode, 0, msg=f"{proc.stdout}\n{proc.stderr}")
        self.assertEqual(out, {})

    def test_check_changes_defers_cleanly_on_schedule_when_ci_is_active_cancelled_or_missing(self) -> None:
        head_sha = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
        cases = (
            (
                "queued",
                [{"id": 1002, "head_sha": head_sha, "head_branch": "main", "event": "push", "status": "queued", "conclusion": None, "created_at": "2026-12-23T02:00:00Z"}],
            ),
            (
                "in_progress",
                [{"id": 1003, "head_sha": head_sha, "head_branch": "main", "event": "push", "status": "in_progress", "conclusion": None, "created_at": "2026-12-23T02:00:00Z"}],
            ),
            (
                "cancelled",
                [{"id": 1004, "head_sha": head_sha, "head_branch": "main", "event": "push", "status": "completed", "conclusion": "cancelled", "created_at": "2026-12-23T02:00:00Z"}],
            ),
            ("missing", []),
        )
        for label, ci_runs in cases:
            with self.subTest(case=label):
                proc, out, summary = self._run_check_changes_with_workflow_runs(
                    workflow_runs={"ci.yml": ci_runs},
                )
                self.assertEqual(proc.returncode, 0, msg=f"{proc.stdout}\n{proc.stderr}")
                self.assertEqual(out["should_publish"], "false")
                self.assertEqual(out["target_sha"], "")
                self.assertEqual(out["verification_mode"], "none")
                self.assertEqual(out["ci_run_id"], "")
                self.assertIn("Deferred (awaiting green Verify Gate)", summary)
                self.assertIn("::warning title=Publish deferred (awaiting green Verify Gate)::", proc.stdout)
                self.assertIn("v2.0.0.696", summary)
                self.assertIn(head_sha, summary)

    def test_check_changes_scheduled_fallback_blocks_when_prior_publish_failed_or_active(self) -> None:
        head_sha = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
        for label, prior_run in (
            (
                "failed_prior_publish",
                {
                    "id": 2101,
                    "head_sha": head_sha,
                    "status": "completed",
                    "conclusion": "failure",
                    "created_at": "2026-12-23T01:30:00Z",
                },
            ),
            (
                "active_prior_publish",
                {
                    "id": 2102,
                    "head_sha": head_sha,
                    "status": "in_progress",
                    "conclusion": None,
                    "created_at": "2026-12-23T01:30:00Z",
                },
            ),
        ):
            with self.subTest(case=label):
                proc, out, summary = self._run_check_changes_with_workflow_runs(
                    workflow_runs={
                        "ci.yml": [
                            {
                                "id": 1104,
                                "head_sha": head_sha,
                                "head_branch": "main",
                                "event": "push",
                                "status": "completed",
                                "conclusion": "cancelled",
                                "created_at": "2026-12-23T01:00:00Z",
                            },
                        ],
                        "publish.yml": [prior_run],
                    },
                    current_run_id="2999",
                )
                self.assertNotEqual(proc.returncode, 0, msg=f"{proc.stdout}\n{proc.stderr}")
                self.assertEqual(out, {})
                self.assertIn("Blocked (failed)", summary)
                self.assertIn(str(prior_run["id"]), summary)

    def test_check_changes_head_sha_query_ignores_cancelled_runs_on_other_commits(self) -> None:
        head_sha = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
        cancelled_runs = [
            {
                "id": 5000 + idx,
                "head_sha": f"{idx:040x}",
                "head_branch": "main",
                "event": "push",
                "status": "completed",
                "conclusion": "cancelled",
                "created_at": f"2026-12-24T01:{idx // 60:02d}:{idx % 60:02d}Z",
            }
            for idx in range(1, 121)
        ]
        head_green_run = {
            "id": 4999,
            "head_sha": head_sha,
            "head_branch": "main",
            "event": "push",
            "status": "completed",
            "conclusion": "success",
            "created_at": "2026-12-23T01:00:00Z",
        }
        proc, out, summary = self._run_check_changes_with_workflow_runs(
            workflow_runs={"ci.yml": cancelled_runs + [head_green_run]},
        )
        self.assertEqual(proc.returncode, 0, msg=f"{proc.stdout}\n{proc.stderr}")
        self.assertEqual(out["should_publish"], "true")
        self.assertEqual(out["target_sha"], head_sha)
        self.assertEqual(out["verification_mode"], "ci-run")
        self.assertEqual(out["ci_run_id"], "4999")
        self.assertIn("Proceeding (promoting main HEAD)", summary)
        self.assertIn(head_sha, summary)
        self.assertIn("4999", summary)

    def test_check_changes_ignores_non_ancestor_green_commit_and_defers_cleanly(self) -> None:
        head_sha = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
        diverged_sha = "3333333333333333333333333333333333333333"
        proc, out, summary = self._run_check_changes_with_workflow_runs(
            extra_compare={
                f"{diverged_sha}...{head_sha}": {"status": "diverged", "files": []},
            },
            workflow_runs={
                "ci.yml": [
                    {
                        "id": 1070,
                        "head_sha": diverged_sha,
                        "head_branch": "main",
                        "event": "push",
                        "status": "completed",
                        "conclusion": "success",
                        "created_at": "2026-12-23T01:00:00Z",
                    },
                ],
            },
        )
        self.assertEqual(proc.returncode, 0, msg=f"{proc.stdout}\n{proc.stderr}")
        self.assertEqual(out["should_publish"], "false")
        self.assertEqual(out["target_sha"], "")
        self.assertEqual(out["verification_mode"], "none")
        self.assertEqual(out["ci_run_id"], "")
        self.assertIn("Deferred (awaiting green Verify Gate)", summary)

    def test_check_changes_fails_loud_when_prior_publish_failed_or_active(self) -> None:
        head_sha = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
        for label, prior_run in (
            (
                "failed_prior_publish",
                {
                    "id": 2001,
                    "head_sha": head_sha,
                    "status": "completed",
                    "conclusion": "failure",
                    "created_at": "2026-12-23T01:30:00Z",
                },
            ),
            (
                "active_prior_publish",
                {
                    "id": 2002,
                    "head_sha": head_sha,
                    "status": "in_progress",
                    "conclusion": None,
                    "created_at": "2026-12-23T01:30:00Z",
                },
            ),
        ):
            with self.subTest(case=label):
                proc, out, summary = self._run_check_changes_with_workflow_runs(
                    workflow_runs={
                        "ci.yml": [
                            {
                                "id": 1003,
                                "head_sha": head_sha,
                                "head_branch": "main",
                                "event": "push",
                                "status": "completed",
                                "conclusion": "success",
                                "created_at": "2026-12-23T01:00:00Z",
                            },
                        ],
                        "publish.yml": [prior_run],
                    },
                    current_run_id="2999",
                )
                self.assertNotEqual(proc.returncode, 0, msg=f"{proc.stdout}\n{proc.stderr}")
                self.assertEqual(out, {})
                self.assertIn("Blocked (failed)", summary)
                self.assertIn(str(prior_run["id"]), summary)
                self.assertIn("1003", summary)

    def test_check_changes_never_promotes_older_verified_commit_when_head_unverified_or_failed(self) -> None:
        head_sha = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
        verified_sha = "1111111111111111111111111111111111111111"
        prev_sha = "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb"
        # When HEAD is in_progress (no failed CI), ignore older green ancestor and fall back to reusable-verify on HEAD.
        proc, out, summary = self._run_check_changes_with_workflow_runs(
            commit_history=[head_sha, verified_sha, prev_sha],
            extra_compare={
                f"{verified_sha}...{head_sha}": {"status": "ahead", "files": []},
                f"{prev_sha}...{verified_sha}": {
                    "status": "ahead",
                    "files": [{"filename": "core/src/main/kotlin/World.kt"}],
                },
            },
            workflow_runs={
                "ci.yml": [
                    {
                        "id": 1050,
                        "head_sha": verified_sha,
                        "head_branch": "main",
                        "event": "push",
                        "status": "completed",
                        "conclusion": "success",
                        "created_at": "2026-12-23T01:00:00Z",
                    },
                    {
                        "id": 1051,
                        "head_sha": head_sha,
                        "head_branch": "main",
                        "event": "push",
                        "status": "in_progress",
                        "conclusion": None,
                        "created_at": "2026-12-23T02:00:00Z",
                    },
                ],
            },
        )
        self.assertEqual(proc.returncode, 0, msg=f"{proc.stdout}\n{proc.stderr}")
        self.assertEqual(out["should_publish"], "false")
        self.assertEqual(out["target_sha"], "")
        self.assertEqual(out["verification_mode"], "none")
        self.assertEqual(out["ci_run_id"], "")
        self.assertIn("Deferred (awaiting green Verify Gate)", summary)
        self.assertIn(head_sha, summary)

        # When HEAD has a completed failed ci.yml run, fail loud even if an older ancestor was green.
        proc_fail, out_fail, summary_fail = self._run_check_changes_with_workflow_runs(
            commit_history=[head_sha, verified_sha, prev_sha],
            extra_compare={
                f"{verified_sha}...{head_sha}": {"status": "ahead", "files": []},
                f"{prev_sha}...{verified_sha}": {
                    "status": "ahead",
                    "files": [{"filename": "core/src/main/kotlin/World.kt"}],
                },
            },
            workflow_runs={
                "ci.yml": [
                    {
                        "id": 1050,
                        "head_sha": verified_sha,
                        "head_branch": "main",
                        "event": "push",
                        "status": "completed",
                        "conclusion": "success",
                        "created_at": "2026-12-23T01:00:00Z",
                    },
                    {
                        "id": 1052,
                        "head_sha": head_sha,
                        "head_branch": "main",
                        "event": "push",
                        "status": "completed",
                        "conclusion": "failure",
                        "created_at": "2026-12-23T02:00:00Z",
                    },
                ],
            },
        )
        self.assertNotEqual(proc_fail.returncode, 0, msg=f"{proc_fail.stdout}\n{proc_fail.stderr}")
        self.assertEqual(out_fail, {})
        self.assertIn("Blocked (failed)", summary_fail)
        self.assertIn("1052", summary_fail)

    def test_check_changes_fails_loud_when_older_green_commit_is_docs_only(self) -> None:
        head_sha = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
        docs_sha = "2222222222222222222222222222222222222222"
        prev_sha = "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb"
        proc, out, summary = self._run_check_changes_with_workflow_runs(
            commit_history=[head_sha, docs_sha, prev_sha],
            extra_compare={
                f"{docs_sha}...{head_sha}": {"status": "ahead", "files": []},
                f"{prev_sha}...{docs_sha}": {
                    "status": "ahead",
                    "files": [{"filename": "docs/AUTO-PUBLISH.md"}],
                },
            },
            workflow_runs={
                "ci.yml": [
                    {
                        "id": 1060,
                        "head_sha": docs_sha,
                        "head_branch": "main",
                        "event": "push",
                        "status": "completed",
                        "conclusion": "success",
                        "created_at": "2026-12-23T01:00:00Z",
                    },
                    {
                        "id": 1061,
                        "head_sha": head_sha,
                        "head_branch": "main",
                        "event": "push",
                        "status": "completed",
                        "conclusion": "failure",
                        "created_at": "2026-12-23T02:00:00Z",
                    },
                ],
            },
        )
        self.assertNotEqual(proc.returncode, 0, msg=f"{proc.stdout}\n{proc.stderr}")
        self.assertEqual(out, {})
        self.assertIn("Blocked (failed)", summary)
        self.assertIn("1061", summary)

    def test_check_changes_exits_zero_for_docs_only_identical_and_behind_noops(self) -> None:
        head_sha = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
        prev_sha = "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb"
        cases = (
            ("docs_only", {"status": "ahead", "files": [{"filename": "docs/README.md"}, {"filename": "README.md"}]}),
            ("identical", {"status": "identical", "files": []}),
            ("behind", {"status": "behind", "files": []}),
        )
        for label, compare_payload in cases:
            with self.subTest(case=label):
                workdir, _, base_env = self._setup_workspace(
                    run_number=712,
                    initial_state={
                        "releases": {
                            "v2.0.0.696": {"isDraft": False, "isLatest": True, "assets": []},
                        },
                        "commits": {"v2.0.0.696": prev_sha},
                        "compare": {f"{prev_sha}...{head_sha}": compare_payload},
                    },
                )
                summary_file = workdir / "noop_summary.md"
                summary_file.write_text("", encoding="utf-8")
                env = base_env.copy()
                env.update({
                    "EVENT_NAME": "schedule",
                    "HEAD_SHA": head_sha,
                    "GITHUB_STEP_SUMMARY": str(summary_file),
                })
                proc, out = self._run_step("check", workdir, env, job="check-changes")
                self.assertEqual(proc.returncode, 0, msg=f"{proc.stdout}\n{proc.stderr}")
                self.assertEqual(out["should_publish"], "false")
                self.assertEqual(out["target_sha"], "")
                summary = summary_file.read_text(encoding="utf-8")
                self.assertIn("Skipped (no-op)", summary)
                self.assertIn("v2.0.0.696", summary)

    def test_check_changes_proceeds_on_newer_passing_ci_and_ignores_cancelled(self) -> None:
        head_sha = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
        other_sha = "dddddddddddddddddddddddddddddddddddddddd"
        proc, out, summary = self._run_check_changes_with_workflow_runs(
            workflow_runs={
                "ci.yml": [
                    {
                        "id": 1010,
                        "head_sha": head_sha,
                        "head_branch": "main",
                        "event": "push",
                        "status": "completed",
                        "conclusion": "failure",
                        "created_at": "2026-12-23T01:00:00Z",
                    },
                    {
                        "id": 1011,
                        "head_sha": head_sha,
                        "head_branch": "main",
                        "event": "push",
                        "status": "completed",
                        "conclusion": "success",
                        "created_at": "2026-12-23T02:00:00Z",
                    },
                    {
                        "id": 1012,
                        "head_sha": head_sha,
                        "head_branch": "main",
                        "event": "push",
                        "status": "completed",
                        "conclusion": "cancelled",
                        "created_at": "2026-12-23T03:00:00Z",
                    },
                    {
                        "id": 1013,
                        "head_sha": other_sha,
                        "head_branch": "main",
                        "event": "push",
                        "status": "completed",
                        "conclusion": "failure",
                        "created_at": "2026-12-23T04:00:00Z",
                    },
                ],
                "publish.yml": [
                    {
                        "id": 2010,
                        "head_sha": head_sha,
                        "status": "completed",
                        "conclusion": "cancelled",
                        "created_at": "2026-12-23T02:30:00Z",
                    },
                ],
            },
            current_run_id="2999",
        )
        self.assertEqual(proc.returncode, 0, msg=f"{proc.stdout}\n{proc.stderr}")
        self.assertEqual(out["should_publish"], "true")
        self.assertEqual(out["target_sha"], head_sha)
        self.assertEqual(out["verification_mode"], "ci-run")
        self.assertEqual(out["ci_run_id"], "1011")
        self.assertIn("1011", summary)

    def test_check_changes_ignores_current_run_id_in_publish_runs(self) -> None:
        head_sha = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
        proc, out, _summary = self._run_check_changes_with_workflow_runs(
            workflow_runs={
                "ci.yml": [
                    {
                        "id": 1020,
                        "head_sha": head_sha,
                        "head_branch": "main",
                        "event": "push",
                        "status": "completed",
                        "conclusion": "success",
                        "created_at": "2026-12-23T01:00:00Z",
                    },
                ],
                "publish.yml": [
                    {
                        "id": 51264105577,
                        "head_sha": head_sha,
                        "status": "in_progress",
                        "conclusion": None,
                        "created_at": "2026-12-23T02:00:00Z",
                    },
                ],
            },
            current_run_id="51264105577",
        )
        self.assertEqual(proc.returncode, 0, msg=f"{proc.stdout}\n{proc.stderr}")
        self.assertEqual(out["should_publish"], "true")
        self.assertEqual(out["target_sha"], head_sha)
        self.assertEqual(out["verification_mode"], "ci-run")
        self.assertEqual(out["ci_run_id"], "1020")

    def test_check_changes_workflow_dispatch_overrides_failed_runs(self) -> None:
        head_sha = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
        proc, out, summary = self._run_check_changes_with_workflow_runs(
            event_name="workflow_dispatch",
            workflow_runs={
                "ci.yml": [
                    {
                        "id": 1030,
                        "head_sha": head_sha,
                        "head_branch": "main",
                        "event": "push",
                        "status": "completed",
                        "conclusion": "failure",
                        "created_at": "2026-12-23T01:00:00Z",
                    },
                ],
                "publish.yml": [
                    {
                        "id": 2030,
                        "head_sha": head_sha,
                        "status": "completed",
                        "conclusion": "failure",
                        "created_at": "2026-12-23T01:30:00Z",
                    },
                ],
            },
            current_run_id="2999",
        )
        self.assertEqual(proc.returncode, 0, msg=f"{proc.stdout}\n{proc.stderr}")
        self.assertEqual(out["should_publish"], "true")
        self.assertEqual(out["target_sha"], head_sha)
        self.assertEqual(out["verification_mode"], "reusable-verify")
        self.assertEqual(out["ci_run_id"], "")
        self.assertIn("Proceeding (manual dispatch)", summary)

    def test_check_changes_workflow_dispatch_uses_ci_run_when_green_and_reusable_verify_on_override(self) -> None:
        head_sha = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
        green_ci = {
            "ci.yml": [
                {
                    "id": 1040,
                    "head_sha": head_sha,
                    "head_branch": "main",
                    "event": "push",
                    "status": "completed",
                    "conclusion": "success",
                    "created_at": "2026-12-23T01:00:00Z",
                },
            ],
        }
        proc_green, out_green, _ = self._run_check_changes_with_workflow_runs(
            event_name="workflow_dispatch",
            workflow_runs=green_ci,
            override_instrumentation_failure="false",
        )
        self.assertEqual(proc_green.returncode, 0, msg=f"{proc_green.stdout}\n{proc_green.stderr}")
        self.assertEqual(out_green["should_publish"], "true")
        self.assertEqual(out_green["target_sha"], head_sha)
        self.assertEqual(out_green["verification_mode"], "ci-run")
        self.assertEqual(out_green["ci_run_id"], "1040")

        proc_override, out_override, _ = self._run_check_changes_with_workflow_runs(
            event_name="workflow_dispatch",
            workflow_runs=green_ci,
            override_instrumentation_failure="true",
        )
        self.assertEqual(proc_override.returncode, 0, msg=f"{proc_override.stdout}\n{proc_override.stderr}")
        self.assertEqual(out_override["should_publish"], "true")
        self.assertEqual(out_override["target_sha"], head_sha)
        self.assertEqual(out_override["verification_mode"], "reusable-verify")
        self.assertEqual(out_override["ci_run_id"], "")

    def test_check_changes_defers_on_active_scheduled_ci_and_ignores_guardrails_only_push(self) -> None:
        head_sha = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
        # An active scheduled ci.yml run for HEAD_SHA defers cleanly without duplicating verify.
        proc_defer, out_defer, summary_defer = self._run_check_changes_with_workflow_runs(
            workflow_runs={
                "ci.yml": [
                    {
                        "id": 1050,
                        "head_sha": head_sha,
                        "head_branch": "main",
                        "event": "schedule",
                        "status": "in_progress",
                        "conclusion": None,
                        "created_at": "2026-12-23T02:00:00Z",
                    },
                ],
            },
        )
        self.assertEqual(proc_defer.returncode, 0, msg=f"{proc_defer.stdout}\n{proc_defer.stderr}")
        self.assertEqual(out_defer["should_publish"], "false")
        self.assertIn("Deferred (ci.yml active)", summary_defer)
        self.assertIn("1050", summary_defer)

        # A completed green push run that only ran Main Static Guardrails (no verify / Verify Gate)
        # must not be promoted as verification_mode=ci-run and must defer cleanly without verify-full.
        proc_guardrails, out_guardrails, summary_guardrails = self._run_check_changes_with_workflow_runs(
            workflow_runs={
                "ci.yml": [
                    {
                        "id": 1051,
                        "head_sha": head_sha,
                        "head_branch": "main",
                        "event": "push",
                        "status": "completed",
                        "conclusion": "success",
                        "created_at": "2026-12-23T02:05:00Z",
                    },
                ],
            },
            extra_state={
                "run_jobs": {
                    "1051": [
                        {
                            "name": "Main Static Guardrails",
                            "status": "completed",
                            "conclusion": "success",
                        }
                    ]
                }
            },
        )
        self.assertEqual(
            proc_guardrails.returncode,
            0,
            msg=f"{proc_guardrails.stdout}\n{proc_guardrails.stderr}",
        )
        self.assertEqual(out_guardrails["should_publish"], "false")
        self.assertEqual(out_guardrails["verification_mode"], "none")
        self.assertEqual(out_guardrails["ci_run_id"], "")
        self.assertIn("Deferred (awaiting green Verify Gate)", summary_guardrails)

    def test_publish_workflow_run_trigger_and_verify_full_dispatch_contract(self) -> None:
        ruby_script = (
            'require "yaml"; require "json"; '
            'wf = YAML.safe_load(File.read(ARGV[0], encoding: "UTF-8"), permitted_classes: [Symbol], aliases: true); '
            'puts JSON.generate(wf)'
        )
        proc = subprocess.run(
            ["ruby", "-e", ruby_script, str(PUBLISH_YML)],
            capture_output=True,
            text=True,
            check=True,
        )
        wf = json.loads(proc.stdout)
        on_cfg = wf.get("on") or wf.get("true") or {}
        wf_run = on_cfg.get("workflow_run") or {}
        self.assertEqual(wf_run.get("workflows"), ["CI"])
        self.assertEqual(wf_run.get("types"), ["completed"])
        self.assertEqual(wf_run.get("branches"), ["main"])
        self.assertIn("schedule", on_cfg)
        self.assertIn("workflow_dispatch", on_cfg)

        check_changes_if = str((wf["jobs"]["check-changes"]).get("if") or "")
        self.assertIn("github.event_name != 'workflow_run'", check_changes_if)
        self.assertIn("github.event.workflow_run.conclusion == 'success'", check_changes_if)
        self.assertIn("github.event.workflow_run.head_branch == 'main'", check_changes_if)
        self.assertIn("github.event.workflow_run.event != 'pull_request'", check_changes_if)
        self.assertIn("github.event.workflow_run.event != 'push'", check_changes_if)

        verify_full_if = str((wf["jobs"]["verify-full"]).get("if") or "")
        self.assertIn("github.event_name == 'workflow_dispatch'", verify_full_if)
        self.assertIn("needs.check-changes.outputs.verification_mode == 'reusable-verify'", verify_full_if)

    def test_check_changes_workflow_run_promotes_green_verify_gate_and_enforces_slsa_parity(self) -> None:
        head_sha = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
        older_sha = "1111111111111111111111111111111111111111"
        ci_runs = {
            "ci.yml": [
                {
                    "id": 7701,
                    "head_sha": head_sha,
                    "head_branch": "main",
                    "event": "schedule",
                    "status": "completed",
                    "conclusion": "success",
                    "created_at": "2026-12-23T02:00:00Z",
                },
            ],
        }
        # Happy path: completed green CI run on main with Verify Gate=success and head_sha == github.sha.
        proc_ok, out_ok, summary_ok = self._run_check_changes_with_workflow_runs(
            event_name="workflow_run",
            workflow_runs=ci_runs,
            extra_env={
                "TRIGGER_CI_RUN_ID": "7701",
                "TRIGGER_CI_HEAD_SHA": head_sha,
                "TRIGGER_CI_HEAD_BRANCH": "main",
                "TRIGGER_CI_EVENT": "schedule",
                "TRIGGER_CI_CONCLUSION": "success",
            },
        )
        self.assertEqual(proc_ok.returncode, 0, msg=f"{proc_ok.stdout}\n{proc_ok.stderr}")
        self.assertEqual(out_ok["should_publish"], "true")
        self.assertEqual(out_ok["target_sha"], head_sha)
        self.assertEqual(out_ok["verification_mode"], "ci-run")
        self.assertEqual(out_ok["ci_run_id"], "7701")
        self.assertIn("Proceeding (workflow_run promotion)", summary_ok)

        # SLSA parity: if main advanced past the triggering CI commit, defer cleanly instead of mismatching github.sha.
        proc_adv, out_adv, summary_adv = self._run_check_changes_with_workflow_runs(
            event_name="workflow_run",
            workflow_runs=ci_runs,
            extra_env={
                "TRIGGER_CI_RUN_ID": "7701",
                "TRIGGER_CI_HEAD_SHA": older_sha,
                "TRIGGER_CI_HEAD_BRANCH": "main",
                "TRIGGER_CI_EVENT": "schedule",
                "TRIGGER_CI_CONCLUSION": "success",
            },
        )
        self.assertEqual(proc_adv.returncode, 0, msg=f"{proc_adv.stdout}\n{proc_adv.stderr}")
        self.assertEqual(out_adv["should_publish"], "false")
        self.assertEqual(out_adv["target_sha"], "")
        self.assertEqual(out_adv["verification_mode"], "none")
        self.assertIn("Deferred (main advanced)", summary_adv)

        # Guardrails-only or skipped scheduled CI run without verify / Verify Gate must skip cleanly.
        proc_nogate, out_nogate, summary_nogate = self._run_check_changes_with_workflow_runs(
            event_name="workflow_run",
            workflow_runs=ci_runs,
            extra_state={
                "run_jobs": {
                    "7701": [
                        {
                            "name": "Check Scheduled Main Verification",
                            "status": "completed",
                            "conclusion": "success",
                        }
                    ]
                }
            },
            extra_env={
                "TRIGGER_CI_RUN_ID": "7701",
                "TRIGGER_CI_HEAD_SHA": head_sha,
                "TRIGGER_CI_HEAD_BRANCH": "main",
                "TRIGGER_CI_EVENT": "schedule",
                "TRIGGER_CI_CONCLUSION": "success",
            },
        )
        self.assertEqual(proc_nogate.returncode, 0, msg=f"{proc_nogate.stdout}\n{proc_nogate.stderr}")
        self.assertEqual(out_nogate["should_publish"], "false")
        self.assertIn("Skipped (no Verify Gate)", summary_nogate)

        # Non-success conclusion, non-main branch, or push/pull_request event skips cleanly.
        for label, overrides, expected_summary in (
            ("failed_conclusion", {"TRIGGER_CI_CONCLUSION": "failure"}, "Skipped (workflow_run not green)"),
            ("wrong_branch", {"TRIGGER_CI_HEAD_BRANCH": "feature"}, "Skipped (ineligible workflow_run)"),
            ("push_event", {"TRIGGER_CI_EVENT": "push"}, "Skipped (ineligible workflow_run)"),
            ("pr_event", {"TRIGGER_CI_EVENT": "pull_request"}, "Skipped (ineligible workflow_run)"),
        ):
            with self.subTest(case=label):
                trigger_env = {
                    "TRIGGER_CI_RUN_ID": "7701",
                    "TRIGGER_CI_HEAD_SHA": head_sha,
                    "TRIGGER_CI_HEAD_BRANCH": "main",
                    "TRIGGER_CI_EVENT": "schedule",
                    "TRIGGER_CI_CONCLUSION": "success",
                    **overrides,
                }
                proc_skip, out_skip, summary_skip = self._run_check_changes_with_workflow_runs(
                    event_name="workflow_run",
                    workflow_runs=ci_runs,
                    extra_env=trigger_env,
                )
                self.assertEqual(proc_skip.returncode, 0, msg=f"{proc_skip.stdout}\n{proc_skip.stderr}")
                self.assertEqual(out_skip["should_publish"], "false")
                self.assertIn(expected_summary, summary_skip)

        # Docs-only diff since latest release skips cleanly on workflow_run.
        prev_sha = "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb"
        proc_docs, out_docs, summary_docs = self._run_check_changes_with_workflow_runs(
            event_name="workflow_run",
            workflow_runs=ci_runs,
            extra_compare={
                f"{prev_sha}...{head_sha}": {
                    "status": "ahead",
                    "files": [{"filename": "docs/AUTO-PUBLISH.md"}],
                }
            },
            extra_env={
                "TRIGGER_CI_RUN_ID": "7701",
                "TRIGGER_CI_HEAD_SHA": head_sha,
                "TRIGGER_CI_HEAD_BRANCH": "main",
                "TRIGGER_CI_EVENT": "schedule",
                "TRIGGER_CI_CONCLUSION": "success",
            },
        )
        self.assertEqual(proc_docs.returncode, 0, msg=f"{proc_docs.stdout}\n{proc_docs.stderr}")
        self.assertEqual(out_docs["should_publish"], "false")
        self.assertIn("Skipped (no-op)", summary_docs)

        # Prior failed publish for HEAD_SHA still blocks loudly on workflow_run.
        proc_block, out_block, summary_block = self._run_check_changes_with_workflow_runs(
            event_name="workflow_run",
            workflow_runs={
                **ci_runs,
                "publish.yml": [
                    {
                        "id": 8801,
                        "head_sha": head_sha,
                        "status": "completed",
                        "conclusion": "failure",
                        "created_at": "2026-12-23T02:05:00Z",
                    }
                ],
            },
            current_run_id="9900",
            extra_env={
                "TRIGGER_CI_RUN_ID": "7701",
                "TRIGGER_CI_HEAD_SHA": head_sha,
                "TRIGGER_CI_HEAD_BRANCH": "main",
                "TRIGGER_CI_EVENT": "schedule",
                "TRIGGER_CI_CONCLUSION": "success",
            },
        )
        self.assertNotEqual(proc_block.returncode, 0, msg=f"{proc_block.stdout}\n{proc_block.stderr}")
        self.assertEqual(out_block, {})
        self.assertIn("Blocked (failed)", summary_block)
        self.assertIn("8801", summary_block)

    def test_verify_gate_validates_ci_run_and_verify_gate_job(self) -> None:
        target_sha = "1111111111111111111111111111111111111111"
        valid_run = {
            "id": 5555,
            "path": ".github/workflows/ci.yml",
            "head_branch": "main",
            "event": "push",
            "head_sha": target_sha,
            "status": "completed",
            "conclusion": "success",
        }
        valid_jobs = [
            {"name": "verify / Preflight & Repo Guardrails", "status": "completed", "conclusion": "success"},
            {"name": "verify / Verify Gate", "status": "completed", "conclusion": "success"},
        ]

        workdir, _, base_env = self._setup_workspace(
            run_number=720,
            initial_state={"runs_by_id": {"5555": valid_run}, "run_jobs": {"5555": valid_jobs}},
        )
        for ok_event in ("schedule", "workflow_run", "workflow_dispatch"):
            with self.subTest(ok_event=ok_event):
                env = base_env.copy()
                env.update({
                    "EVENT_NAME": ok_event,
                    "HEAD_SHA": target_sha,
                    "TARGET_SHA": target_sha,
                    "VERIFICATION_MODE": "ci-run",
                    "CI_RUN_ID": "5555",
                    "VERIFY_FULL_RESULT": "skipped",
                })
                proc, out = self._run_step("gate", workdir, env, job="verify")
                self.assertEqual(proc.returncode, 0, msg=f"{proc.stdout}\n{proc.stderr}")
                self.assertEqual(out["target_sha"], target_sha)
                self.assertEqual(out["verification_mode"], "ci-run")
                self.assertEqual(out["ci_run_id"], "5555")

        # Negative cases: HEAD_SHA != TARGET_SHA, wrong path, wrong branch, PR event, wrong SHA, failed conclusion, missing/failed Verify Gate job.
        bad_cases = (
            ("head_sha_mismatch", valid_run, valid_jobs, "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"),
            ("wrong_path", dict(valid_run, path=".github/workflows/other.yml"), valid_jobs, target_sha),
            ("wrong_branch", dict(valid_run, head_branch="feature"), valid_jobs, target_sha),
            ("pr_event", dict(valid_run, event="pull_request"), valid_jobs, target_sha),
            ("sha_mismatch", dict(valid_run, head_sha="2" * 40), valid_jobs, target_sha),
            ("failed_run", dict(valid_run, conclusion="failure"), valid_jobs, target_sha),
            ("missing_gate_job", valid_run, [{"name": "verify / Preflight & Repo Guardrails", "status": "completed", "conclusion": "success"}], target_sha),
            ("failed_gate_job", valid_run, [{"name": "verify / Verify Gate", "status": "completed", "conclusion": "failure"}], target_sha),
        )
        for label, bad_run, bad_jobs, case_head_sha in bad_cases:
            with self.subTest(case=label):
                wdir, _, benv = self._setup_workspace(
                    run_number=720,
                    initial_state={"runs_by_id": {"5555": bad_run}, "run_jobs": {"5555": bad_jobs}},
                )
                cenv = benv.copy()
                cenv.update({
                    "EVENT_NAME": "schedule",
                    "HEAD_SHA": case_head_sha,
                    "TARGET_SHA": target_sha,
                    "VERIFICATION_MODE": "ci-run",
                    "CI_RUN_ID": "5555",
                    "VERIFY_FULL_RESULT": "skipped",
                })
                cproc, _ = self._run_step("gate", wdir, cenv, job="verify")
                self.assertNotEqual(cproc.returncode, 0, msg=f"Expected failure for {label}")

    def test_verify_gate_validates_reusable_verify_mode(self) -> None:
        head_sha = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
        workdir, _, base_env = self._setup_workspace(run_number=721, initial_state={})
        ok_env = base_env.copy()
        ok_env.update({
            "EVENT_NAME": "workflow_dispatch",
            "HEAD_SHA": head_sha,
            "TARGET_SHA": head_sha,
            "VERIFICATION_MODE": "reusable-verify",
            "CI_RUN_ID": "",
            "VERIFY_FULL_RESULT": "success",
        })
        proc, out = self._run_step("gate", workdir, ok_env, job="verify")
        self.assertEqual(proc.returncode, 0, msg=f"{proc.stdout}\n{proc.stderr}")
        self.assertEqual(out["target_sha"], head_sha)
        self.assertEqual(out["verification_mode"], "reusable-verify")

        for label, overrides in (
            ("schedule_event_rejected", {"EVENT_NAME": "schedule"}),
            ("workflow_run_event_rejected", {"EVENT_NAME": "workflow_run"}),
            ("push_event_rejected", {"EVENT_NAME": "push"}),
            ("sha_mismatch_rejected", {"TARGET_SHA": "3" * 40}),
            ("verify_full_failed", {"VERIFY_FULL_RESULT": "failure"}),
            ("verify_full_skipped", {"VERIFY_FULL_RESULT": "skipped"}),
        ):
            with self.subTest(case=label):
                bad_env = ok_env.copy()
                bad_env.update(overrides)
                bad_proc, _ = self._run_step("gate", workdir, bad_env, job="verify")
                self.assertNotEqual(bad_proc.returncode, 0, msg=f"Expected failure for {label}")

    def test_verify_full_keeps_instrumentation_non_blocking_false_on_schedule(self) -> None:
        ruby_script = (
            'require "yaml"; require "json"; '
            'wf = YAML.safe_load(File.read(ARGV[0], encoding: "UTF-8"), permitted_classes: [Symbol], aliases: true); '
            'puts JSON.generate(wf.fetch("jobs").fetch("verify-full"))'
        )
        proc = subprocess.run(
            ["ruby", "-e", ruby_script, str(PUBLISH_YML)],
            capture_output=True,
            text=True,
            check=True,
        )
        verify_full = json.loads(proc.stdout)
        self.assertEqual(
            (verify_full.get("with") or {}).get("instrumentation_non_blocking"),
            "${{ github.event_name == 'workflow_dispatch' && inputs.override_instrumentation_failure }}",
        )

    def test_verify_full_forwards_debug_keystore_secrets_and_isolates_release_jobs(self) -> None:
        ruby_script = (
            'require "yaml"; require "json"; '
            'wf = YAML.safe_load(File.read(ARGV[0], encoding: "UTF-8"), permitted_classes: [Symbol], aliases: true); '
            'puts JSON.generate(wf.fetch("jobs"))'
        )
        proc = subprocess.run(
            ["ruby", "-e", ruby_script, str(PUBLISH_YML)],
            capture_output=True,
            text=True,
            check=True,
        )
        jobs = json.loads(proc.stdout)
        verify_full = jobs["verify-full"]
        expected_secrets = {
            "DEBUG_KEYSTORE_BASE64": "${{ secrets.DEBUG_KEYSTORE_BASE64 }}",
            "DEBUG_KEYSTORE_PASSWORD": "${{ secrets.DEBUG_KEYSTORE_PASSWORD }}",
            "DEBUG_KEY_ALIAS": "${{ secrets.DEBUG_KEY_ALIAS }}",
            "DEBUG_KEY_PASSWORD": "${{ secrets.DEBUG_KEY_PASSWORD }}",
        }
        self.assertEqual(verify_full.get("secrets"), expected_secrets)

        for release_job in ("build", "build-wear"):
            serialized = json.dumps(jobs[release_job])
            for forbidden in (
                "DEBUG_KEYSTORE_BASE64",
                "DEBUG_KEYSTORE_PASSWORD",
                "DEBUG_KEY_ALIAS",
                "DEBUG_KEY_PASSWORD",
                "setup-debug-keystore",
            ):
                self.assertNotIn(
                    forbidden,
                    serialized,
                    msg=f"publish.yml:{release_job} must stay isolated from {forbidden}",
                )

    def test_publish_workflow_checks_out_and_tags_verified_target_sha(self) -> None:
        ruby_script = (
            'require "yaml"; require "json"; '
            'wf = YAML.safe_load(File.read(ARGV[0], encoding: "UTF-8"), permitted_classes: [Symbol], aliases: true); '
            'puts JSON.generate(wf.fetch("jobs"))'
        )
        proc = subprocess.run(
            ["ruby", "-e", ruby_script, str(PUBLISH_YML)],
            capture_output=True,
            text=True,
            check=True,
        )
        jobs = json.loads(proc.stdout)
        expected_ref = "${{ needs.verify.outputs.target_sha }}"
        for job_name in ("build", "build-wear"):
            checkout_steps = [
                s for s in jobs[job_name]["steps"]
                if isinstance(s, dict) and str(s.get("uses") or "").startswith("actions/checkout@")
            ]
            self.assertEqual(len(checkout_steps), 1)
            self.assertEqual((checkout_steps[0].get("with") or {}).get("ref"), expected_ref)
        release_steps_list = jobs["release"]["steps"]
        release_steps = {s.get("name"): s for s in release_steps_list if isinstance(s, dict)}
        self.assertEqual(release_steps["Prepare GitHub Release notes"]["env"]["COMMIT_SHA"], expected_ref)
        self.assertEqual(release_steps["Publish GitHub Release"]["env"]["COMMIT_SHA"], expected_ref)

        parity_idx = next(
            (i for i, s in enumerate(release_steps_list) if isinstance(s, dict) and s.get("id") == "verify-slsa-parity"),
            None,
        )
        attest_idx = next(
            (
                i
                for i, s in enumerate(release_steps_list)
                if isinstance(s, dict) and str(s.get("uses") or "").startswith("actions/attest-build-provenance@")
            ),
            None,
        )
        self.assertIsNotNone(parity_idx, "release job must define verify-slsa-parity step")
        self.assertIsNotNone(attest_idx, "release job must define actions/attest-build-provenance step")
        self.assertLess(parity_idx, attest_idx, "verify-slsa-parity must run before actions/attest-build-provenance")
        parity_env = release_steps_list[parity_idx].get("env") or {}
        self.assertEqual(parity_env.get("TARGET_SHA"), expected_ref)
        self.assertEqual(parity_env.get("HEAD_SHA"), "${{ github.sha }}")

    def test_release_verify_slsa_parity_step_fails_closed_on_mismatch(self) -> None:
        head_sha = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
        other_sha = "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb"
        workdir, _, base_env = self._setup_workspace(run_number=722, initial_state={})

        ok_env = base_env.copy()
        ok_env.update({"TARGET_SHA": head_sha, "HEAD_SHA": head_sha})
        ok_proc, _ = self._run_step("verify-slsa-parity", workdir, ok_env, job="release")
        self.assertEqual(ok_proc.returncode, 0, msg=f"{ok_proc.stdout}\n{ok_proc.stderr}")

        for label, target_val, head_val in (
            ("sha_mismatch", other_sha, head_sha),
            ("missing_target_sha", "", head_sha),
            ("missing_head_sha", head_sha, ""),
            ("non_hex_target_sha", "not-a-sha", head_sha),
        ):
            with self.subTest(case=label):
                bad_env = base_env.copy()
                bad_env.update({"TARGET_SHA": target_val, "HEAD_SHA": head_val})
                bad_proc, _ = self._run_step("verify-slsa-parity", workdir, bad_env, job="release")
                self.assertNotEqual(bad_proc.returncode, 0, msg=f"Expected failure for {label}")

    def test_check_changes_job_permissions_and_current_run_id_env(self) -> None:
        ruby_script = (
            'require "yaml"; require "json"; '
            'wf = YAML.safe_load(File.read(ARGV[0], encoding: "UTF-8"), permitted_classes: [Symbol], aliases: true); '
            'puts JSON.generate(wf)'
        )
        proc = subprocess.run(
            ["ruby", "-e", ruby_script, str(PUBLISH_YML)],
            capture_output=True,
            text=True,
            check=True,
        )
        wf = json.loads(proc.stdout)
        self.assertEqual(wf.get("permissions"), {"contents": "read"})
        check_job = wf["jobs"]["check-changes"]
        self.assertEqual(
            check_job.get("permissions"),
            {"contents": "read", "actions": "read"},
        )
        check_steps = [s for s in check_job.get("steps", []) if s.get("id") == "check"]
        self.assertEqual(len(check_steps), 1)
        self.assertEqual(
            check_steps[0].get("env", {}).get("CURRENT_RUN_ID"),
            "${{ github.run_id }}",
        )

    def test_all_publish_workflow_releases_api_calls_use_paginate_and_slurp(self) -> None:
        all_jobs = _load_all_publish_run_steps()
        releases_api_calls: list[tuple[str, str, list[str]]] = []

        for job_name, steps in all_jobs.items():
            for step_name, run_script in steps.items():
                normalized = re.sub(r"\\\n\s*", " ", run_script)
                for line in normalized.splitlines():
                    if "gh api" not in line or "/releases" not in line:
                        continue
                    lexer = shlex.shlex(line, posix=True, punctuation_chars=True)
                    lexer.whitespace_split = True
                    tokens = list(lexer)
                    segments: list[list[str]] = [[]]
                    for tok in tokens:
                        if tok in {"|", "||", "&", "&&", ";"}:
                            segments.append([])
                        else:
                            segments[-1].append(tok)
                    for seg_tokens in segments:
                        for idx in range(len(seg_tokens) - 1):
                            if seg_tokens[idx] == "gh" and seg_tokens[idx + 1] == "api":
                                cmd_tokens = seg_tokens[idx:]
                                if any(re.search(r"/releases(?:$|\?)", t) for t in cmd_tokens):
                                    releases_api_calls.append((job_name, step_name, cmd_tokens))
                                break

        self.assertGreaterEqual(
            len(releases_api_calls),
            2,
            msg=f"Expected at least 2 gh api /releases calls in publish.yml, found: {releases_api_calls}",
        )
        for job_name, step_name, cmd_tokens in releases_api_calls:
            self.assertIn(
                "--paginate",
                cmd_tokens,
                msg=f"{job_name}/{step_name}: gh api /releases call missing --paginate: {cmd_tokens}",
            )
            self.assertIn(
                "--slurp",
                cmd_tokens,
                msg=f"{job_name}/{step_name}: gh api /releases call missing --slurp: {cmd_tokens}",
            )

    def test_build_job_excludes_lint_vital_release_and_depends_on_verify(self) -> None:
        ruby_script = (
            'require "yaml"; require "json"; '
            'wf = YAML.safe_load(File.read(ARGV[0], encoding: "UTF-8"), permitted_classes: [Symbol], aliases: true); '
            'puts JSON.generate(wf.fetch("jobs"))'
        )
        proc = subprocess.run(
            ["ruby", "-e", ruby_script, str(PUBLISH_YML)],
            capture_output=True,
            text=True,
            check=True,
        )
        jobs = json.loads(proc.stdout)

        build_job = jobs["build"]
        needs = build_job.get("needs", [])
        if isinstance(needs, str):
            needs = [needs]
        self.assertIn("verify", needs, "publish.yml build job must remain gated by verify")

        gradle_runs = [
            str(step.get("run") or "")
            for step in build_job.get("steps", [])
            if isinstance(step, dict) and "./gradlew" in str(step.get("run") or "")
        ]
        self.assertTrue(gradle_runs, "Expected a ./gradlew step in publish.yml build job")
        build_cmd = " ".join(gradle_runs)
        self.assertIn(":app:checkReleaseAarMetadata", build_cmd)
        self.assertIn(":app:assembleRelease", build_cmd)
        self.assertIn(":app:mergeReleaseNativeDebugMetadata", build_cmd)
        self.assertRegex(build_cmd, r"(?:^|\s)-x\s+lintVitalRelease(?:\s|$)")
        self.assertNotIn("-x :app:lintVitalRelease", build_cmd)

    def test_build_job_persists_build_cache_on_failure_without_config_cache(self) -> None:
        ruby_script = (
            'require "yaml"; require "json"; '
            'wf = YAML.safe_load(File.read(ARGV[0], encoding: "UTF-8"), permitted_classes: [Symbol], aliases: true); '
            'puts JSON.generate(wf.fetch("jobs").fetch("build").fetch("steps"))'
        )
        proc = subprocess.run(
            ["ruby", "-e", ruby_script, str(PUBLISH_YML)],
            capture_output=True,
            text=True,
            check=True,
        )
        steps = json.loads(proc.stdout)

        expected_sha = "55cc8345863c7cc4c66a329aec7e433d2d1c52a9"
        expected_key = "gradle-build-cache-v2-${{ runner.os }}-app-build-publish-${{ needs.verify.outputs.target_sha }}-${{ github.run_attempt }}"
        expected_save_key = "gradle-build-cache-v2-${{ runner.os }}-app-build-publish-${{ needs.verify.outputs.target_sha }}-${{ github.run_attempt }}"

        setup_gradle_steps = [
            s for s in steps
            if isinstance(s, dict)
            and str(s.get("uses") or "").startswith("gradle/actions/setup-gradle@")
        ]
        self.assertEqual(len(setup_gradle_steps), 1, "Expected exactly one setup-gradle step")
        self.assertIs(
            setup_gradle_steps[0].get("with", {}).get("cache-read-only"),
            True,
            "publish.yml build job must set setup-gradle cache-read-only: true",
        )

        restore_steps = [
            s for s in steps
            if isinstance(s, dict)
            and s.get("uses") == f"actions/cache/restore@{expected_sha}"
            and s.get("with", {}).get("path") == "~/.gradle/caches/build-cache-1"
        ]
        save_steps = [
            (idx, s) for idx, s in enumerate(steps)
            if isinstance(s, dict)
            and s.get("uses") == f"actions/cache/save@{expected_sha}"
            and s.get("with", {}).get("path") == "~/.gradle/caches/build-cache-1"
        ]
        self.assertEqual(len(restore_steps), 1, "Expected exactly one build-cache-1 restore step")
        self.assertEqual(len(save_steps), 1, "publish.yml build job must save pruned build-cache-1")
        save_idx, build_save = save_steps[0]
        self.assertEqual(build_save["with"]["key"], expected_save_key)
        self.assertIs(build_save.get("continue-on-error"), True)
        build_save_if = str(build_save.get("if") or "")
        self.assertIn("always()", build_save_if)
        self.assertIn("!cancelled()", build_save_if)
        self.assertIn("github.event_name != 'pull_request'", build_save_if)
        self.assertIn("github.ref == 'refs/heads/main'", build_save_if)
        self.assertIn("steps.restore-build-cache.outcome == 'success'", build_save_if)
        self.assertIn("steps.restore-build-cache.outputs.cache-hit != 'true'", build_save_if)
        self.assertIn("steps.build-release-apk.outputs.save_build_cache == 'true'", build_save_if)

        prune_steps = [
            (idx, s) for idx, s in enumerate(steps)
            if isinstance(s, dict)
            and "tools/ci/prune_gradle_build_cache.py" in str(s.get("run") or "")
        ]
        self.assertEqual(len(prune_steps), 1, "publish.yml build job must prune build-cache-1 before save")
        prune_idx, prune_step = prune_steps[0]
        self.assertLess(prune_idx, save_idx, "prune step must precede build-cache save")
        self.assertEqual(prune_step.get("if"), build_save.get("if"))
        self.assertIn("--max-age-days 3", str(prune_step.get("run") or ""))
        self.assertIn("--max-size-mb 384", str(prune_step.get("run") or ""))

        # Must not use combined actions/cache@ for build-cache-1 or cache .gradle/configuration-cache.
        for step in steps:
            if not isinstance(step, dict):
                continue
            uses = str(step.get("uses") or "")
            path = str((step.get("with") or {}).get("path") or "")
            self.assertFalse(
                uses.startswith("actions/cache@"),
                f"publish.yml build job should use split cache restore/save, got {uses}",
            )
            self.assertNotIn(
                "configuration-cache",
                path,
                "publish.yml build job runs with production signing secrets and must not cache .gradle/configuration-cache",
            )

        restore = restore_steps[0]
        self.assertEqual(restore.get("id"), "restore-build-cache")
        self.assertEqual(restore["with"]["key"], expected_key)

        restore_keys = [line.strip() for line in restore["with"]["restore-keys"].splitlines() if line.strip()]
        self.assertEqual(
            restore_keys,
            [
                "gradle-build-cache-v2-${{ runner.os }}-app-build-publish-${{ needs.verify.outputs.target_sha }}-",
                "gradle-build-cache-v2-${{ runner.os }}-app-build-${{ needs.verify.outputs.target_sha }}-",
                "gradle-build-cache-v2-${{ runner.os }}-app-build-publish-",
                "gradle-build-cache-v2-${{ runner.os }}-app-build-",
                "gradle-build-cache-v2-${{ runner.os }}-app-release-",
                "gradle-build-cache-v2-${{ runner.os }}-app-debug-",
                "gradle-build-cache-v2-${{ runner.os }}-lib-debug-",
                "gradle-build-cache-v2-${{ runner.os }}-core-",
            ],
        )

        ccache_restores = [
            s for s in steps
            if isinstance(s, dict)
            and s.get("uses") == "./.github/actions/setup-ccache"
        ]
        ccache_saves = [
            (idx, s) for idx, s in enumerate(steps)
            if isinstance(s, dict)
            and s.get("uses") == f"actions/cache/save@{expected_sha}"
            and s.get("with", {}).get("path") == "~/.cache/ccache"
        ]
        self.assertEqual(len(ccache_restores), 1, "Expected exactly one setup-ccache step")
        self.assertEqual(len(ccache_saves), 1, "Expected exactly one ccache save step")
        ccache_save_idx, ccache_save = ccache_saves[0]
        self.assertEqual(ccache_restores[0].get("id"), "restore-ccache")
        self.assertEqual(ccache_restores[0]["with"]["profile"], "release-arm")
        self.assertEqual(
            ccache_save["with"]["key"],
            "${{ steps.restore-ccache.outputs.cache-key }}",
        )
        ccache_save_if = str(ccache_save.get("if") or "")
        self.assertIn("always()", ccache_save_if)
        self.assertIn("!cancelled()", ccache_save_if)
        self.assertNotIn("success()", ccache_save_if)
        self.assertIn("github.event_name != 'pull_request'", ccache_save_if)
        self.assertIn("steps.build-release-apk.outcome != 'skipped'", ccache_save_if)
        self.assertIn("steps.restore-ccache.outcome == 'success'", ccache_save_if)
        self.assertIn("steps.restore-ccache.outputs.cache-hit != 'true'", ccache_save_if)
        self.assertIn("steps.check-ccache.outputs.has_entries == 'true'", ccache_save_if)

        check_ccache_steps = [
            (idx, s) for idx, s in enumerate(steps)
            if isinstance(s, dict) and s.get("id") == "check-ccache"
        ]
        self.assertEqual(len(check_ccache_steps), 1, "Expected exactly one check-ccache step")
        check_ccache_idx, check_ccache_step = check_ccache_steps[0]
        self.assertLess(check_ccache_idx, ccache_save_idx)
        check_ccache_if = str(check_ccache_step.get("if") or "")
        self.assertIn("always()", check_ccache_if)
        self.assertIn("!cancelled()", check_ccache_if)
        self.assertNotIn("success()", check_ccache_if)
        self.assertIn("github.event_name != 'pull_request'", check_ccache_if)
        self.assertIn("steps.build-release-apk.outcome != 'skipped'", check_ccache_if)
        self.assertIn("steps.restore-ccache.outcome == 'success'", check_ccache_if)
        self.assertIn("steps.restore-ccache.outputs.cache-hit != 'true'", check_ccache_if)
        check_ccache_run = str(check_ccache_step.get("run") or "")
        self.assertIn(".cache/ccache", check_ccache_run)
        self.assertIn("has_entries=true", check_ccache_run)
        self.assertIn("has_entries=false", check_ccache_run)

        gradle_steps = [
            (idx, s) for idx, s in enumerate(steps)
            if isinstance(s, dict) and "./gradlew" in str(s.get("run") or "")
        ]
        self.assertEqual(len(gradle_steps), 1)
        gradle_idx, gradle_step = gradle_steps[0]
        self.assertEqual(gradle_step.get("id"), "build-release-apk")
        self.assertLess(gradle_idx, check_ccache_idx)
        gradle_run = str(gradle_step.get("run") or "")
        self.assertNotIn("-Plinkpoint.ccachePath=", gradle_run)
        self.assertIn("--dependency-verification=strict", gradle_run)
        self.assertIn("comm -13", gradle_run)
        self.assertIn("[0-9a-f]{32}", gradle_run)
        self.assertIn("save_build_cache=true", gradle_run)
        self.assertIn("save_build_cache=false", gradle_run)

        stats_steps = [s for s in steps if isinstance(s, dict) and "ccache -s" in str(s.get("run") or "")]
        self.assertEqual(len(stats_steps), 1)
        stats_if = str(stats_steps[0].get("if") or "")
        self.assertIn("always()", stats_if)
        self.assertIn("!cancelled()", stats_if)
        self.assertIn("steps.restore-ccache.outcome != 'skipped'", stats_if)

    def test_wear_metadata_verification_attest_subjects_and_release_notes(self) -> None:
        run_number = 225
        workdir, _state_file, base_env = self._setup_workspace(
            run_number=run_number,
            initial_state={"releases": {}},
            include_native_symbols=True,
            include_wear_apk=True,
        )
        metadata = self._run_metadata(workdir, base_env)
        self.assertEqual(metadata["wear_apk_filename"], "Linkpoint-Wear-2.0.123.apk")
        self.assertEqual(metadata["wear_sha256_filename"], "Linkpoint-Wear-2.0.123.apk.sha256")
        self.assertEqual(len(metadata["wear_apk_sha256"]), 64)
        self.assertEqual(
            metadata["attest_subjects"].splitlines(),
            [
                "release-assets/Linkpoint-2.0.123.apk",
                "release-assets/Linkpoint-Wear-2.0.123.apk",
                "release-assets/Linkpoint-2.0.123-native-symbols.zip",
            ],
        )

        env = self._env_with_metadata(base_env, metadata, run_number)
        notes_proc, _ = self._run_step("Prepare GitHub Release notes", workdir, env)
        self.assertEqual(notes_proc.returncode, 0, msg=f"{notes_proc.stdout}\n{notes_proc.stderr}")
        release_body = (workdir / "release-body.md").read_text(encoding="utf-8")
        self.assertIn(metadata["wear_apk_sha256"], release_body)
        self.assertIn("sha256sum -c Linkpoint-Wear-2.0.123.apk.sha256", release_body)
        self.assertIn(
            "gh attestation verify Linkpoint-Wear-2.0.123.apk --repo Kaleaon/Linkpoint-Android",
            release_body,
        )

    def test_metadata_fails_when_wear_apk_is_missing_or_checksum_mismatches(self) -> None:
        workdir_missing, _, base_env_missing = self._setup_workspace(
            run_number=226,
            initial_state={"releases": {}},
            include_wear_apk=False,
        )
        proc_missing, _ = self._run_step("metadata", workdir_missing, base_env_missing)
        self.assertNotEqual(proc_missing.returncode, 0)

        workdir_bad, _, base_env_bad = self._setup_workspace(
            run_number=227,
            initial_state={"releases": {}},
            include_wear_apk=True,
        )
        bad_sha_path = workdir_bad / "release-assets" / "Linkpoint-Wear-2.0.125.apk.sha256"
        bad_sha_path.write_text(f"{'0' * 64}  Linkpoint-Wear-2.0.125.apk\n", encoding="utf-8")
        proc_bad, _ = self._run_step("metadata", workdir_bad, base_env_bad)
        self.assertNotEqual(proc_bad.returncode, 0)

    def test_partial_published_release_missing_only_wear_assets_is_repaired(self) -> None:
        run_number = 230
        phone_apk_bytes = b"PK\x03\x04fake-signed-release-apk-bytes"
        phone_sha_bytes = f"{hashlib.sha256(phone_apk_bytes).hexdigest()}  Linkpoint-2.0.128.apk\n".encode("utf-8")
        initial_state = {
            "latest_tag": "v2.0.0.229",
            "releases": {
                "v2.0.0.229": {"isDraft": False, "isLatest": True, "assets": []},
                "v2.0.0.230": {
                    "isDraft": False,
                    "isLatest": False,
                    "assets": [
                        {"name": "Linkpoint-2.0.128.apk", "size": len(phone_apk_bytes)},
                        {"name": "Linkpoint-2.0.128.apk.sha256", "size": len(phone_sha_bytes)},
                    ],
                },
            },
        }
        workdir, state_file, base_env = self._setup_workspace(
            run_number=run_number,
            initial_state=initial_state,
            include_native_symbols=False,
            include_wear_apk=True,
        )
        metadata = self._run_metadata(workdir, base_env)
        env = self._env_with_metadata(base_env, metadata, run_number)

        guard_proc, guard_out = self._run_step("release-guard", workdir, env)
        self.assertEqual(guard_proc.returncode, 0, msg=guard_proc.stderr)
        self.assertEqual(guard_out["should_publish"], "true")
        self.assertEqual(guard_out["release_state"], "partial_published")

        env["IS_LATEST"] = guard_out["is_latest"]
        env["RELEASE_STATE"] = guard_out["release_state"]
        pub_proc, _ = self._run_step("Publish GitHub Release", workdir, env)
        self.assertEqual(pub_proc.returncode, 0, msg=f"{pub_proc.stdout}\n{pub_proc.stderr}")

        state = json.loads(state_file.read_text(encoding="utf-8"))
        self.assertEqual(
            {a["name"] for a in state["releases"]["v2.0.0.230"]["assets"]},
            {
                "Linkpoint-2.0.128.apk",
                "Linkpoint-2.0.128.apk.sha256",
                "Linkpoint-Wear-2.0.128.apk",
                "Linkpoint-Wear-2.0.128.apk.sha256",
            },
        )

    def test_build_wear_job_invariants(self) -> None:
        ruby_script = (
            'require "yaml"; require "json"; '
            'wf = YAML.safe_load(File.read(ARGV[0], encoding: "UTF-8"), permitted_classes: [Symbol], aliases: true); '
            'puts JSON.generate(wf.fetch("jobs"))'
        )
        proc = subprocess.run(
            ["ruby", "-e", ruby_script, str(PUBLISH_YML)],
            capture_output=True,
            text=True,
            check=True,
        )
        jobs = json.loads(proc.stdout)

        wear_job = jobs["build-wear"]
        self.assertEqual(wear_job.get("needs"), ["verify"])
        self.assertEqual(wear_job.get("if"), "github.ref == 'refs/heads/main'")
        self.assertEqual(wear_job.get("environment"), "production-release")
        self.assertEqual(wear_job.get("permissions"), {"contents": "read"})
        self.assertIsNone(wear_job.get("outputs"))

        steps = wear_job.get("steps", [])
        uses_list = [str(s.get("uses") or "") for s in steps if isinstance(s, dict)]
        self.assertIn("./.github/actions/setup-android-sdk", uses_list)
        self.assertNotIn("./.github/actions/setup-filament-matc", uses_list)

        gradle_steps = [
            s for s in steps
            if isinstance(s, dict) and "./gradlew" in str(s.get("run") or "")
        ]
        self.assertEqual(len(gradle_steps), 1)
        wear_env = gradle_steps[0].get("env") or {}
        self.assertEqual(
            wear_env.get("LINKPOINT_WEAR_VERSION_CODE"),
            "${{ steps.version.outputs.wear_code }}",
        )
        self.assertNotIn("LINKPOINT_VERSION_CODE", wear_env)
        wear_cmd = str(gradle_steps[0].get("run") or "")
        self.assertIn(":wear:checkReleaseAarMetadata", wear_cmd)
        self.assertIn(":wear:lintRelease", wear_cmd)
        self.assertIn(":wear:assembleRelease", wear_cmd)
        self.assertRegex(wear_cmd, r"(?:^|\s)-x\s+lintVitalRelease(?:\s|$)")
        self.assertNotIn("-x :wear:lintVitalRelease", wear_cmd)
        self.assertIn("-PrequireReleaseSigning=true", wear_cmd)
        self.assertIn("--dependency-verification=strict", wear_cmd)

        verify_runs = [
            str(s.get("run") or "")
            for s in steps
            if isinstance(s, dict) and "apksigner" in str(s.get("run") or "")
        ]
        self.assertEqual(len(verify_runs), 1)
        self.assertIn("--min-sdk-version 30", verify_runs[0])
        self.assertIn("CN=Android Debug", verify_runs[0])
        self.assertIn("bd1f908d53b8cd33bbc57cba968791a2dfe219cf8299cb17b4a530fece521487", verify_runs[0])
        self.assertIn("RELEASE_SIGNING_CERT_SHA256", verify_runs[0])
        self.assertIn("verify_apk_native_alignment.py", verify_runs[0])
        self.assertIn("--allow-no-native-libs", verify_runs[0])
        self.assertIn("--max-apk-bytes 52428800", verify_runs[0])

        for step in steps:
            if not isinstance(step, dict):
                continue
            path = str((step.get("with") or {}).get("path") or "")
            self.assertNotIn(
                "configuration-cache",
                path,
                "publish.yml build-wear job runs with production signing secrets and must not cache .gradle/configuration-cache",
            )

        setup_gradle_steps = [
            s for s in steps
            if isinstance(s, dict)
            and str(s.get("uses") or "").startswith("gradle/actions/setup-gradle@")
        ]
        self.assertEqual(len(setup_gradle_steps), 1)
        self.assertIs(
            setup_gradle_steps[0].get("with", {}).get("cache-read-only"),
            True,
            "publish.yml build-wear job must set setup-gradle cache-read-only: true",
        )
        wear_build_cache_restores = [
            s for s in steps
            if isinstance(s, dict)
            and str(s.get("uses") or "").startswith("actions/cache/restore@")
            and (s.get("with") or {}).get("path") == "~/.gradle/caches/build-cache-1"
        ]
        self.assertEqual(len(wear_build_cache_restores), 1, "Expected exactly one build-cache-1 restore step in build-wear")
        self.assertEqual(
            (wear_build_cache_restores[0].get("with") or {}).get("key"),
            "gradle-build-cache-v2-${{ runner.os }}-wear-test-${{ needs.verify.outputs.target_sha }}-${{ github.run_attempt }}",
            "publish.yml build-wear job must key build-cache-1 restore on needs.verify.outputs.target_sha",
        )
        wear_build_cache_saves = [
            s for s in steps
            if isinstance(s, dict)
            and str(s.get("uses") or "").startswith("actions/cache/save@")
            and (s.get("with") or {}).get("path") == "~/.gradle/caches/build-cache-1"
        ]
        self.assertEqual(
            len(wear_build_cache_saves),
            0,
            "publish.yml build-wear job must not save build-cache-1",
        )

    def test_build_jobs_target_production_release_and_release_job_is_decoupled(self) -> None:
        ruby_script = (
            'require "yaml"; require "json"; '
            'wf = YAML.safe_load(File.read(ARGV[0], encoding: "UTF-8"), permitted_classes: [Symbol], aliases: true); '
            'puts JSON.generate(wf.fetch("jobs"))'
        )
        proc = subprocess.run(
            ["ruby", "-e", ruby_script, str(PUBLISH_YML)],
            capture_output=True,
            text=True,
            check=True,
        )
        jobs = json.loads(proc.stdout)

        for job_name in ("build", "build-wear"):
            with self.subTest(job=job_name):
                job = jobs[job_name]
                raw_env = job.get("environment")
                env_name = raw_env.get("name") if isinstance(raw_env, dict) else raw_env
                self.assertEqual(
                    env_name,
                    "production-release",
                    f"publish.yml jobs.{job_name} must target environment: production-release",
                )
                self.assertEqual(
                    job.get("if"),
                    "github.ref == 'refs/heads/main'",
                    f"publish.yml jobs.{job_name} must remain guarded by if: github.ref == 'refs/heads/main'",
                )

        release_job = jobs["release"]
        self.assertNotIn(
            "environment",
            release_job,
            "publish.yml jobs.release must not bind an environment so GITHUB_TOKEN can publish releases",
        )
        self.assertEqual(
            release_job.get("needs"),
            ["verify", "build", "build-wear"],
        )
        self.assertEqual(
            release_job.get("if"),
            "github.ref == 'refs/heads/main'",
            "publish.yml jobs.release must remain guarded by if: github.ref == 'refs/heads/main'",
        )
        self.assertEqual(
            release_job.get("concurrency"),
            {"group": "publish-release-main", "cancel-in-progress": False},
        )
        self.assertEqual(
            release_job.get("permissions"),
            {"contents": "write", "attestations": "write", "id-token": "write"},
        )
        release_steps = release_job.get("steps") or []
        checkout_steps = [
            s for s in release_steps
            if isinstance(s, dict) and str(s.get("uses") or "").startswith("actions/checkout@")
        ]
        self.assertEqual(
            checkout_steps,
            [],
            "publish.yml jobs.release must remain workspace-isolated without actions/checkout",
        )
        self.assertNotRegex(
            json.dumps(release_job),
            r"\bsecrets\s*(?:\.|\[)",
            "publish.yml jobs.release must remain secret-free",
        )

    def test_publish_release_prints_403_diagnostic_on_create_and_edit_failure(self) -> None:
        cases = (
            ("create_403", "missing", {"releases": {}, "latest_tag": None, "commits": {}, "fail_create_403": True}),
            (
                "edit_draft_403",
                "draft",
                {
                    "releases": {"v2.0.0.251": {"isDraft": True, "isLatest": False, "assets": []}},
                    "latest_tag": None,
                    "commits": {},
                    "fail_edit_403": True,
                },
            ),
            (
                "promote_403",
                "missing",
                {"releases": {}, "latest_tag": None, "commits": {}, "fail_edit_403": True},
            ),
        )
        for label, release_state, initial_state in cases:
            with self.subTest(case=label):
                workdir, _state_file, base_env = self._setup_workspace(
                    run_number=251,
                    initial_state=initial_state,
                    include_native_symbols=False,
                )
                metadata = self._run_metadata(workdir, base_env)
                (workdir / "release-body.md").write_text("Test release notes\n", encoding="utf-8")
                env = self._env_with_metadata(base_env, metadata, 251)
                env.update({
                    "RELEASE_TAG": "v2.0.0.251",
                    "RELEASE_TITLE": f"Linkpoint {metadata['version_name']}",
                    "IS_LATEST": "true",
                    "RELEASE_STATE": release_state,
                })

                proc, _ = self._run_step("Publish GitHub Release", workdir, env)
                self.assertNotEqual(proc.returncode, 0)
                self.assertIn("Resource not accessible by integration", proc.stderr)
                self.assertIn("Workflow permissions", proc.stderr)
                self.assertIn("GITHUB_TOKEN", proc.stderr)

    def test_prepare_release_notes_gates_override_notice_on_failure_outcome(self) -> None:
        cases = [
            ("override_true_outcome_failure", "true", "failure", True),
            ("override_true_outcome_success", "true", "success", False),
            ("override_true_outcome_empty", "true", "", False),
            ("override_true_outcome_skipped", "true", "skipped", False),
            ("override_false_outcome_failure", "false", "failure", False),
            ("override_false_outcome_success", "false", "success", False),
        ]
        for label, override_val, outcome_val, expect_notice in cases:
            with self.subTest(case=label):
                workdir, _state_file, base_env = self._setup_workspace(
                    run_number=250,
                    initial_state={"releases": {}, "latest_tag": None, "commits": {}},
                    include_native_symbols=False,
                )
                metadata = self._run_metadata(workdir, base_env)
                env = self._env_with_metadata(base_env, metadata, 250)
                env.update({
                    "REPO": base_env["GITHUB_REPOSITORY"],
                    "VERSION_CODE": metadata["version_code"],
                    "APK_SHA256": metadata["apk_sha256"],
                    "NATIVE_SYMBOLS_SHA256": metadata["native_symbols_sha256"],
                    "INSTRUMENTATION_OVERRIDE": override_val,
                    "INSTRUMENTATION_OUTCOME": outcome_val,
                })

                proc, _ = self._run_step("Prepare GitHub Release notes", workdir, env)
                self.assertEqual(proc.returncode, 0, msg=f"{proc.stdout}\n{proc.stderr}")

                body = (workdir / "release-body.md").read_text(encoding="utf-8")
                self.assertIn(f"Automatic build of `main` at {base_env['COMMIT_SHA']}.", body)
                if expect_notice:
                    self.assertIn("**Instrumentation override:**", body)
                else:
                    self.assertNotIn("**Instrumentation override:**", body)

    def test_metadata_verifies_phone_and_wear_cert_parity_and_pinning(self) -> None:
        other_cert = "b" * 64

        # 1. Phone and Wear signed with different certificates -> fail.
        workdir, _, base_env = self._setup_workspace(
            run_number=260,
            initial_state={"releases": {}},
        )
        mismatch_env = base_env.copy()
        mismatch_env["FAKE_APKSIGNER_MAP"] = json.dumps({
            "Linkpoint-2.0.158.apk": DEFAULT_RELEASE_CERT_SHA256,
            "Linkpoint-Wear-2.0.158.apk": other_cert,
        })
        proc, _ = self._run_step("metadata", workdir, mismatch_env)
        self.assertNotEqual(proc.returncode, 0)
        self.assertIn("Phone and Wear OS APK signing certificates do not match", proc.stderr)

        # 2. Both signed with the same unpinned certificate -> fail.
        wrong_pin_env = base_env.copy()
        wrong_pin_env["FAKE_APKSIGNER_CERT_SHA256"] = other_cert
        proc2, _ = self._run_step("metadata", workdir, wrong_pin_env)
        self.assertNotEqual(proc2.returncode, 0)
        self.assertIn("signing certificate SHA-256 mismatch", proc2.stderr)

        # 3. Unset or malformed RELEASE_SIGNING_CERT_SHA256 -> fail.
        for bad_pin in ("", "not-hex", "A" * 64, "a" * 63):
            with self.subTest(bad_pin=bad_pin):
                bad_env = base_env.copy()
                bad_env["RELEASE_SIGNING_CERT_SHA256"] = bad_pin
                proc_bad, _ = self._run_step("metadata", workdir, bad_env)
                self.assertNotEqual(proc_bad.returncode, 0)
                self.assertIn("RELEASE_SIGNING_CERT_SHA256", proc_bad.stderr)

    def _setup_build_verify_workspace(self) -> tuple[Path, dict[str, str]]:
        workdir = Path(self.enterContext(tempfile.TemporaryDirectory()))
        (workdir / "tools").symlink_to(REPO_ROOT / "tools")

        sdk_dir = workdir / "android-sdk"
        bt_dir = sdk_dir / "build-tools" / "37.0.0"
        bt_dir.mkdir(parents=True)

        aapt2 = bt_dir / "aapt2"
        aapt2.write_text(
            "#!/usr/bin/env bash\n"
            "set -euo pipefail\n"
            "apk=\"${*: -1}\"\n"
            "if [[ \"$apk\" == *wear* ]]; then\n"
            "  code=\"${FAKE_WEAR_VERSION_CODE:-100001302}\"\n"
            "else\n"
            "  code=\"${FAKE_PHONE_VERSION_CODE:-1302}\"\n"
            "fi\n"
            "echo \"package: name='app.linkpoint.viewer' versionCode='${code}' versionName='${VERSION_NAME:-2.0.200}'\"\n",
            encoding="utf-8",
        )
        aapt2.chmod(aapt2.stat().st_mode | stat.S_IXUSR)

        apksigner = bt_dir / "apksigner"
        apksigner.write_text(FAKE_APKSIGNER_SCRIPT, encoding="utf-8")
        apksigner.chmod(apksigner.stat().st_mode | stat.S_IXUSR)

        zipalign = bt_dir / "zipalign"
        zipalign.write_text("#!/usr/bin/env sh\nexit 0\n", encoding="utf-8")
        zipalign.chmod(zipalign.stat().st_mode | stat.S_IXUSR)

        # Build minimal valid ELF64 (16 KB aligned) and ELF32 headers for phone APK.
        elf64_ident = bytearray(16)
        elf64_ident[0:4] = b"\x7fELF"
        elf64_ident[4] = 2  # ELFCLASS64
        elf64_ident[5] = 1  # ELFDATA2LSB
        elf64_ident[6] = 1
        elf64_ehdr = struct.pack("<HHIQQQIHHHHHH", 3, 183, 1, 0, 64, 0, 0, 64, 56, 1, 0, 0, 0)
        elf64_phdr = struct.pack("<IIQQQQQQ", 1, 5, 0, 0, 0, 0x100, 0x100, 0x4000)
        elf64 = bytes(elf64_ident) + elf64_ehdr + elf64_phdr

        elf32 = bytearray(52)
        elf32[0:4] = b"\x7fELF"
        elf32[4] = 1
        elf32[5] = 1
        elf32[6] = 1

        phone_apk = workdir / "app/build/outputs/apk/release/app-release.apk"
        phone_apk.parent.mkdir(parents=True)
        with zipfile.ZipFile(phone_apk, "w", compression=zipfile.ZIP_STORED) as zf:
            zf.writestr("AndroidManifest.xml", b"manifest")
            zf.writestr("lib/arm64-v8a/libfoo.so", elf64)
            zf.writestr("lib/armeabi-v7a/libfoo.so", bytes(elf32))

        wear_apk = workdir / "wear/build/outputs/apk/release/wear-release.apk"
        wear_apk.parent.mkdir(parents=True)
        with zipfile.ZipFile(wear_apk, "w", compression=zipfile.ZIP_STORED) as zf:
            zf.writestr("AndroidManifest.xml", b"manifest")
            zf.writestr("classes.dex", b"dex\n035\x00")

        env = os.environ.copy()
        env.update({
            "VERSION_NAME": "2.0.200",
            "EXPECTED_VERSION_CODE": "1302",
            "PHONE_VERSION_CODE": "1302",
            "EXPECTED_WEAR_VERSION_CODE": "100001302",
            "SDK_DIR": str(sdk_dir),
            "GITHUB_WORKSPACE": str(workdir),
            "RELEASE_SIGNING_CERT_SHA256": DEFAULT_RELEASE_CERT_SHA256,
            "FAKE_APKSIGNER_CERT_SHA256": DEFAULT_RELEASE_CERT_SHA256,
        })
        return workdir, env

    def test_build_and_build_wear_pin_release_signing_cert(self) -> None:
        other_cert = "c" * 64
        retired_debug_cert = "bd1f908d53b8cd33bbc57cba968791a2dfe219cf8299cb17b4a530fece521487"

        for job_name, step_key in (("build", "apk"), ("build-wear", "wear-apk")):
            with self.subTest(job=job_name, case="matching_pin"):
                workdir, env = self._setup_build_verify_workspace()
                proc, _ = self._run_step(step_key, workdir, env, job=job_name)
                self.assertEqual(proc.returncode, 0, msg=f"{proc.stdout}\n{proc.stderr}")

            with self.subTest(job=job_name, case="mismatched_pin"):
                workdir, env = self._setup_build_verify_workspace()
                env["FAKE_APKSIGNER_CERT_SHA256"] = other_cert
                proc, _ = self._run_step(step_key, workdir, env, job=job_name)
                self.assertNotEqual(proc.returncode, 0)
                self.assertIn("signing certificate SHA-256 mismatch", proc.stderr)

            with self.subTest(job=job_name, case="unset_pin"):
                workdir, env = self._setup_build_verify_workspace()
                env["RELEASE_SIGNING_CERT_SHA256"] = ""
                proc, _ = self._run_step(step_key, workdir, env, job=job_name)
                self.assertNotEqual(proc.returncode, 0)
                self.assertIn("RELEASE_SIGNING_CERT_SHA256", proc.stderr)

            with self.subTest(job=job_name, case="debug_dn_rejected"):
                workdir, env = self._setup_build_verify_workspace()
                env["FAKE_APKSIGNER_DN"] = "CN=Android Debug, O=Android"
                proc, _ = self._run_step(step_key, workdir, env, job=job_name)
                self.assertNotEqual(proc.returncode, 0)
                self.assertIn("Android Debug", proc.stderr)

            with self.subTest(job=job_name, case="retired_debug_cert_rejected"):
                workdir, env = self._setup_build_verify_workspace()
                env["FAKE_APKSIGNER_CERT_SHA256"] = retired_debug_cert
                env["RELEASE_SIGNING_CERT_SHA256"] = retired_debug_cert
                proc, _ = self._run_step(step_key, workdir, env, job=job_name)
                self.assertNotEqual(proc.returncode, 0)
                self.assertIn("retired debug.keystore", proc.stderr)

    def test_release_guard_and_publish_verify_remote_asset_digests_and_null_fallback(self) -> None:
        run_number = 270
        # 1. Matching size + mismatched digest in release-guard -> partial_published (triggers repair).
        workdir, _, base_env = self._setup_workspace(
            run_number=run_number,
            initial_state={"releases": {}},
            include_native_symbols=False,
        )
        metadata = self._run_metadata(workdir, base_env)
        env = self._env_with_metadata(base_env, metadata, run_number)

        assets_dir = workdir / "release-assets"
        expected_names = [
            metadata["apk_filename"],
            metadata["sha256_filename"],
            metadata["wear_apk_filename"],
            metadata["wear_sha256_filename"],
        ]
        matching_assets = [
            {
                "name": name,
                "size": (assets_dir / name).stat().st_size,
                "digest": "sha256:" + hashlib.sha256((assets_dir / name).read_bytes()).hexdigest(),
            }
            for name in expected_names
        ]
        state_file = workdir / "gh_state.json"

        # Case A: All digests match -> skip publish.
        state_file.write_text(
            json.dumps({
                "releases": {
                    f"v2.0.0.{run_number}": {"isDraft": False, "isLatest": True, "assets": matching_assets},
                },
            }),
            encoding="utf-8",
        )
        guard_ok, guard_ok_out = self._run_step("release-guard", workdir, env)
        self.assertEqual(guard_ok.returncode, 0, msg=guard_ok.stderr)
        self.assertEqual(guard_ok_out["should_publish"], "false")
        self.assertEqual(guard_ok_out["release_state"], "published")

        # Case B: Same byte sizes, one asset digest mismatched -> partial_published (repair).
        corrupted_assets = [dict(a) for a in matching_assets]
        corrupted_assets[0]["digest"] = "sha256:" + ("0" * 64)
        state_file.write_text(
            json.dumps({
                "releases": {
                    f"v2.0.0.{run_number}": {"isDraft": False, "isLatest": True, "assets": corrupted_assets},
                },
            }),
            encoding="utf-8",
        )
        guard_bad, guard_bad_out = self._run_step("release-guard", workdir, env)
        self.assertEqual(guard_bad.returncode, 0, msg=guard_bad.stderr)
        self.assertEqual(guard_bad_out["should_publish"], "true")
        self.assertEqual(guard_bad_out["release_state"], "partial_published")
        self.assertIn("asset digest mismatch", guard_bad.stdout)

        # Case C: Null remote digests -> fallback to byte-size match -> skip publish.
        null_digest_assets = [dict(a, digest=None) for a in matching_assets]
        state_file.write_text(
            json.dumps({
                "releases": {
                    f"v2.0.0.{run_number}": {"isDraft": False, "isLatest": True, "assets": null_digest_assets},
                },
            }),
            encoding="utf-8",
        )
        guard_null, guard_null_out = self._run_step("release-guard", workdir, env)
        self.assertEqual(guard_null.returncode, 0, msg=guard_null.stderr)
        self.assertEqual(guard_null_out["should_publish"], "false")
        self.assertEqual(guard_null_out["release_state"], "published")

        # Case D: Post-upload digest mismatch in Publish GitHub Release -> fails before promotion.
        workdir_corrupt, state_file_corrupt, base_env_corrupt = self._setup_workspace(
            run_number=271,
            initial_state={"releases": {}, "upload_digest_mode": "corrupt"},
        )
        meta_corrupt = self._run_metadata(workdir_corrupt, base_env_corrupt)
        env_corrupt = self._env_with_metadata(base_env_corrupt, meta_corrupt, 271)
        env_corrupt["IS_LATEST"] = "true"
        env_corrupt["RELEASE_STATE"] = "missing"
        pub_corrupt, _ = self._run_step("Publish GitHub Release", workdir_corrupt, env_corrupt)
        self.assertNotEqual(pub_corrupt.returncode, 0)
        self.assertIn("Remote asset digest verification failed", pub_corrupt.stderr)
        state_corrupt = json.loads(state_file_corrupt.read_text(encoding="utf-8"))
        self.assertTrue(state_corrupt["releases"]["v2.0.0.271"]["isDraft"])

        # Case E: Post-upload null digest in Publish GitHub Release -> falls back to byte size and promotes.
        workdir_null, state_file_null, base_env_null = self._setup_workspace(
            run_number=272,
            initial_state={"releases": {}, "upload_digest_mode": "null"},
        )
        meta_null = self._run_metadata(workdir_null, base_env_null)
        env_null = self._env_with_metadata(base_env_null, meta_null, 272)
        env_null["IS_LATEST"] = "true"
        env_null["RELEASE_STATE"] = "missing"
        pub_null, _ = self._run_step("Publish GitHub Release", workdir_null, env_null)
        self.assertEqual(pub_null.returncode, 0, msg=f"{pub_null.stdout}\n{pub_null.stderr}")
        self.assertIn("remote digest unavailable, fell back to byte size", pub_null.stdout)
        state_null = json.loads(state_file_null.read_text(encoding="utf-8"))
        self.assertFalse(state_null["releases"]["v2.0.0.272"]["isDraft"])

    def test_release_gradle_builds_disable_spotless(self) -> None:
        for job_name, scripts in (
            ("build", self._build_scripts),
            ("build-wear", self._build_wear_scripts),
        ):
            with self.subTest(job=job_name):
                gradle_runs = [
                    (step_key, run_script)
                    for step_key, run_script in scripts.items()
                    if "./gradlew" in run_script
                ]
                self.assertTrue(gradle_runs, f"{job_name}: expected at least one ./gradlew step")
                for step_key, run_script in gradle_runs:
                    self.assertIn(
                        "-Plinkpoint.enableSpotless=false",
                        run_script,
                        f"publish.yml {job_name}/{step_key} must pass -Plinkpoint.enableSpotless=false",
                    )

    def test_publish_and_ci_concurrency_serialize_releases_and_queue_main_ci(self) -> None:
        ruby_script = (
            'require "yaml"; require "json"; '
            'out = ARGV.map { |p| [File.basename(p), YAML.safe_load(File.read(p, encoding: "UTF-8"), permitted_classes: [Symbol], aliases: true)] }.to_h; '
            'puts JSON.generate(out)'
        )
        ci_yml = REPO_ROOT / ".github" / "workflows" / "ci.yml"
        proc = subprocess.run(
            ["ruby", "-e", ruby_script, str(PUBLISH_YML), str(ci_yml)],
            capture_output=True,
            text=True,
            check=True,
        )
        workflows = json.loads(proc.stdout)
        publish_wf = workflows["publish.yml"]
        ci_wf = workflows["ci.yml"]

        pub_conc = publish_wf.get("concurrency") or {}
        self.assertEqual(pub_conc.get("group"), "publish-android-release-${{ github.ref }}")
        self.assertIs(pub_conc.get("cancel-in-progress"), False)

        jobs = publish_wf.get("jobs") or {}
        seen_groups: dict[str, str] = {"workflow": str(pub_conc.get("group"))}
        for job_id in ("verify-full", "verify", "build", "build-wear"):
            with self.subTest(job=job_id):
                job_conc = (jobs.get(job_id) or {}).get("concurrency") or {}
                group = str(job_conc.get("group") or "").strip()
                self.assertTrue(group, f"publish.yml ({job_id}): concurrency.group must be non-empty")
                self.assertIs(
                    job_conc.get("cancel-in-progress"),
                    False,
                    f"publish.yml ({job_id}): cancel-in-progress must be false",
                )
                self.assertNotIn(
                    group,
                    seen_groups.values(),
                    f"publish.yml ({job_id}): concurrency.group {group!r} must be distinct from {seen_groups}",
                )
                seen_groups[job_id] = group

        self.assertNotIn("concurrency", ci_wf)
        ci_jobs = ci_wf.get("jobs") or {}
        ci_conc = (ci_jobs.get("verify") or {}).get("concurrency") or {}
        self.assertEqual(
            ci_conc.get("cancel-in-progress"),
            "${{ github.event_name == 'pull_request' || github.event_name == 'merge_group' }}",
        )
        ci_guardrails_conc = (ci_jobs.get("main-static-guardrails") or {}).get("concurrency") or {}
        ci_guardrails_group = str(ci_guardrails_conc.get("group") or "").strip()
        self.assertIn("github.ref", ci_guardrails_group)
        self.assertNotIn("github.run_id", ci_guardrails_group)
        self.assertIs(ci_guardrails_conc.get("cancel-in-progress"), False)


if __name__ == "__main__":
    unittest.main()
