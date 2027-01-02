#!/usr/bin/env python3
"""Inspect and extract verified promotion candidate archives.

Shared standard-library helper used by both ``resolve-scopes`` (prefiltering
before matrix fan-out) and ``collect-candidates`` (strict extraction before
``promote_device_baselines.py``) in ``.github/workflows/promote-device-baselines.yml``.
"""

from __future__ import annotations

import argparse
from dataclasses import dataclass
import json
from pathlib import Path, PurePosixPath
import stat
import sys
from typing import Any, Sequence
import zipfile

SUITE_CANDIDATE_FILES: dict[str, tuple[str, ...]] = {
    "jvm": ("benchmark_baseline_candidate.json",),
    "macrobenchmark": ("macrobenchmark_baseline_candidate.json",),
    "pss-soak": ("pss_soak_baseline_candidate.json",),
    "thermal-stability": ("thermal_stability_baseline_candidate.json",),
    "baseline-profile": ("baseline-prof.txt", "startup-prof.txt"),
    "physical-macrobenchmark": ("macrobenchmark_baseline_physical_candidate.json",),
    "physical-instrumentation": (
        "pss_soak_baseline_physical_candidate.json",
        "thermal_stability_baseline_physical_candidate.json",
    ),
    "physical-baseline-profile": ("baseline-prof.txt", "startup-prof.txt"),
    "opensim-live-latency": ("opensim_live_latency_baseline_candidate.json",),
    "opensim-workload": (
        "opensim_workload_baseline_candidate.json",
        "opensim_workload_latency_baseline_candidate.json",
    ),
    "opensim-workload-latency": ("opensim_workload_latency_baseline_candidate.json",),
    "app-test-shard-timings": ("app_test_shard_timings.json",),
}

COMMIT_PROVENANCE_SUITES: frozenset[str] = frozenset(
    {
        "jvm",
        "macrobenchmark",
        "physical-macrobenchmark",
        "opensim-live-latency",
        "opensim-workload",
        "opensim-workload-latency",
    }
)

MAX_CANDIDATE_FILE_BYTES = 32 * 1024 * 1024


class CandidateInspectionError(ValueError):
    """Raised when a candidate archive or embedded provenance fails strict checks."""

    def __init__(
        self,
        message: str,
        *,
        filename: str = "",
        missing_fields: Sequence[str] = (),
        mismatched_fields: Sequence[str] = (),
        legacy_pre_provenance: bool = False,
    ) -> None:
        super().__init__(message)
        self.filename = filename
        self.missing_fields = tuple(missing_fields)
        self.mismatched_fields = tuple(mismatched_fields)
        self.legacy_pre_provenance = bool(legacy_pre_provenance)


@dataclass(frozen=True)
class CandidateInspectionResult:
    ok: bool
    suite: str
    run_id: str
    files: tuple[str, ...] = ()
    reason: str = ""
    filename: str = ""
    missing_fields: tuple[str, ...] = ()
    mismatched_fields: tuple[str, ...] = ()
    legacy_pre_provenance: bool = False

    def to_dict(self) -> dict[str, Any]:
        return {
            "ok": self.ok,
            "suite": self.suite,
            "runId": self.run_id,
            "files": list(self.files),
            "reason": self.reason,
            "filename": self.filename,
            "missingFields": list(self.missing_fields),
            "mismatchedFields": list(self.mismatched_fields),
            "legacyPreProvenance": self.legacy_pre_provenance,
        }


def _is_missing(value: Any) -> bool:
    if value is None:
        return True
    if isinstance(value, str) and not value.strip():
        return True
    return False


def validate_candidate_provenance(
    document: Any,
    *,
    suite: str,
    filename: str,
    run_id: str,
    sha: str,
    workflow: str,
    repo_root: Path | None = None,
    check_instrumentation_digest: bool = False,
    check_workload_contract: bool = True,
) -> None:
    """Validate embedded candidate JSON provenance against the verified workflow run."""
    if not isinstance(document, dict):
        raise CandidateInspectionError(
            f"Candidate provenance does not match verified run: {filename} (expected JSON object)",
            filename=filename,
        )

    uses_commit = suite in COMMIT_PROVENANCE_SUITES
    section_key = "commit" if uses_commit else "provenance"
    sha_key = "sha" if uses_commit else "commitSha"
    provenance = document.get(section_key)
    if not isinstance(provenance, dict):
        missing = (
            f"{section_key}.runId",
            f"{section_key}.{sha_key}",
            f"{section_key}.workflow",
        )
        raise CandidateInspectionError(
            f"Candidate provenance does not match verified run: {filename} "
            f"(missing provenance section '{section_key}')",
            filename=filename,
            missing_fields=missing,
            legacy_pre_provenance=True,
        )

    missing_fields: list[str] = []
    mismatched_fields: list[str] = []

    raw_run_id = provenance.get("runId")
    if _is_missing(raw_run_id):
        missing_fields.append(f"{section_key}.runId")
    elif str(raw_run_id) != run_id:
        mismatched_fields.append(f"{section_key}.runId")

    raw_sha = provenance.get(sha_key)
    if _is_missing(raw_sha):
        missing_fields.append(f"{section_key}.{sha_key}")
    elif raw_sha != sha:
        mismatched_fields.append(f"{section_key}.{sha_key}")

    raw_workflow = provenance.get("workflow")
    if _is_missing(raw_workflow):
        missing_fields.append(f"{section_key}.workflow")
    elif raw_workflow != workflow:
        mismatched_fields.append(f"{section_key}.workflow")

    if suite == "app-test-shard-timings":
        raw_shard_count = provenance.get("shardCount")
        if _is_missing(raw_shard_count):
            missing_fields.append(f"{section_key}.shardCount")
        elif isinstance(raw_shard_count, bool) or raw_shard_count != 4:
            mismatched_fields.append(f"{section_key}.shardCount")

    if missing_fields or mismatched_fields:
        details: list[str] = []
        if missing_fields:
            details.append(f"missing: {', '.join(missing_fields)}")
        if mismatched_fields:
            details.append(f"mismatched: {', '.join(mismatched_fields)}")
        raise CandidateInspectionError(
            f"Candidate provenance does not match verified run: {filename} ({'; '.join(details)})",
            filename=filename,
            missing_fields=missing_fields,
            mismatched_fields=mismatched_fields,
            legacy_pre_provenance=bool(missing_fields),
        )

    if check_instrumentation_digest and (
        suite in ("opensim-live-latency", "opensim-workload-latency")
        or filename == "opensim_workload_latency_baseline_candidate.json"
    ):
        ci_dir = str(Path(__file__).resolve().parent)
        if ci_dir not in sys.path:
            sys.path.insert(0, ci_dir)
        import report_junit

        effective_root = repo_root if repo_root is not None else Path.cwd()
        expected_instrumentation_sha256 = report_junit.compute_live_instrumentation_digest(
            effective_root
        )
        actual_digest = provenance.get("instrumentationSha256")
        if actual_digest != expected_instrumentation_sha256:
            raise CandidateInspectionError(
                f"Candidate instrumentationSha256 ({actual_digest!r}) "
                f"does not match current main ({expected_instrumentation_sha256}): {filename}",
                filename=filename,
                missing_fields=(
                    (f"{section_key}.instrumentationSha256",)
                    if _is_missing(actual_digest)
                    else ()
                ),
                mismatched_fields=(
                    ()
                    if _is_missing(actual_digest)
                    else (f"{section_key}.instrumentationSha256",)
                ),
                legacy_pre_provenance=_is_missing(actual_digest),
            )

    if (
        check_workload_contract
        and suite == "opensim-workload"
        and filename == "opensim_workload_baseline_candidate.json"
    ):
        ci_dir = str(Path(__file__).resolve().parent)
        if ci_dir not in sys.path:
            sys.path.insert(0, ci_dir)
        import report_benchmarks

        effective_root = repo_root if repo_root is not None else Path.cwd()
        manifest_path = effective_root / "tools" / "ci" / "canonical_workloads.json"
        if repo_root is None and not manifest_path.is_file():
            manifest_path = Path(__file__).resolve().parents[2] / "tools" / "ci" / "canonical_workloads.json"
        try:
            manifest = report_benchmarks.load_canonical_workloads(manifest_path)
        except (OSError, ValueError) as exc:
            raise CandidateInspectionError(
                f"Unable to load canonical workload manifest for {filename}: {exc}",
                filename=filename,
            ) from exc

        expected_manifest_sha = report_benchmarks.compute_canonical_manifest_sha256(manifest)
        expected_tier_fps = report_benchmarks.compute_canonical_tier_fingerprints(manifest)
        expected_suites = tuple(tier["id"] for tier in manifest["tiers"])
        contract = document.get("workloadContract")

        try:
            report_benchmarks.validate_workload_contract(
                contract,
                manifest_path=manifest_path,
                allow_pending_calibration=False,
                source=filename,
            )
        except (OSError, ValueError) as exc:
            wc_missing: list[str] = []
            wc_mismatched: list[str] = []
            wc_legacy = False
            if not isinstance(contract, dict):
                wc_missing.append("workloadContract")
                wc_legacy = True
            else:
                if "pendingCalibration" in contract:
                    wc_mismatched.append("workloadContract.pendingCalibration")
                manifest_sha = contract.get("manifestSha256")
                if _is_missing(manifest_sha):
                    wc_missing.append("workloadContract.manifestSha256")
                elif manifest_sha != expected_manifest_sha:
                    wc_mismatched.append("workloadContract.manifestSha256")
                tier_fps = contract.get("tierFingerprints")
                if not isinstance(tier_fps, dict):
                    wc_missing.append("workloadContract.tierFingerprints")
                else:
                    for tier_id, expected_fp in expected_tier_fps.items():
                        actual_fp = tier_fps.get(tier_id)
                        if _is_missing(actual_fp):
                            wc_missing.append(f"workloadContract.tierFingerprints.{tier_id}")
                        elif actual_fp != expected_fp:
                            wc_mismatched.append(f"workloadContract.tierFingerprints.{tier_id}")
                    for extra_tier in sorted(set(tier_fps.keys()) - set(expected_tier_fps.keys())):
                        wc_mismatched.append(f"workloadContract.tierFingerprints.{extra_tier}")
                if not wc_missing and not wc_mismatched:
                    wc_mismatched.append("workloadContract")
            raise CandidateInspectionError(
                f"Candidate workloadContract does not match canonical_workloads.json: {filename} ({exc})",
                filename=filename,
                missing_fields=wc_missing,
                mismatched_fields=wc_mismatched,
                legacy_pre_provenance=wc_legacy,
            ) from exc

        benchmarks = document.get("benchmarks")
        present_suites = {
            str(entry.get("suite") or "").strip()
            for entry in (benchmarks.values() if isinstance(benchmarks, dict) else ())
            if isinstance(entry, dict)
        }
        missing_suites = [s for s in expected_suites if s not in present_suites]
        if missing_suites:
            raise CandidateInspectionError(
                f"Candidate opensim-workload benchmarks missing canonical suite(s) "
                f"{', '.join(missing_suites)}: {filename}",
                filename=filename,
                missing_fields=tuple(f"benchmarks.{s}" for s in missing_suites),
            )


def inspect_candidate_archive(
    archive_path: Path,
    *,
    suite: str,
    run_id: str,
    sha: str,
    workflow: str,
    dest_dir: Path | None = None,
    repo_root: Path | None = None,
    check_instrumentation_digest: bool = False,
    check_workload_contract: bool = True,
) -> CandidateInspectionResult:
    """Validate candidate archive entries and embedded JSON provenance.

    When ``dest_dir`` is provided, validated files are written atomically after
    every expected candidate in the archive passes validation.
    """
    if suite not in SUITE_CANDIDATE_FILES:
        raise CandidateInspectionError(f"Unknown candidate suite: {suite}")

    expected_names = SUITE_CANDIDATE_FILES[suite]
    extracted: list[tuple[str, bytes]] = []

    try:
        with zipfile.ZipFile(archive_path) as bundle:
            infos = bundle.infolist()
            for name in expected_names:
                matches = [
                    info for info in infos if PurePosixPath(info.filename).name == name
                ]
                if len(matches) != 1:
                    raise CandidateInspectionError(
                        f"Missing or ambiguous candidate: {name}",
                        filename=name,
                    )
                info = matches[0]
                path = PurePosixPath(info.filename)
                if (
                    path.is_absolute()
                    or ".." in path.parts
                    or "\\" in info.filename
                    or stat.S_ISLNK(info.external_attr >> 16)
                    or info.is_dir()
                    or info.file_size > MAX_CANDIDATE_FILE_BYTES
                ):
                    raise CandidateInspectionError(
                        f"Unsafe candidate archive entry: {name}",
                        filename=name,
                    )
                content = bundle.read(info)
                if name.endswith(".json"):
                    try:
                        document = json.loads(content)
                    except (UnicodeDecodeError, json.JSONDecodeError) as exc:
                        raise CandidateInspectionError(
                            f"Invalid candidate JSON in {name}: {exc}",
                            filename=name,
                        ) from exc
                    validate_candidate_provenance(
                        document,
                        suite=suite,
                        filename=name,
                        run_id=run_id,
                        sha=sha,
                        workflow=workflow,
                        repo_root=repo_root,
                        check_instrumentation_digest=check_instrumentation_digest,
                        check_workload_contract=check_workload_contract,
                    )
                extracted.append((name, content))
    except zipfile.BadZipFile as exc:
        raise CandidateInspectionError(f"Invalid candidate archive: {exc}") from exc

    if dest_dir is not None:
        dest_dir.mkdir(parents=True, exist_ok=True)
        for name, content in extracted:
            (dest_dir / name).write_bytes(content)

    return CandidateInspectionResult(
        ok=True,
        suite=suite,
        run_id=run_id,
        files=tuple(name for name, _ in extracted),
    )


def main(argv: Sequence[str] | None = None) -> int:
    parser = argparse.ArgumentParser(
        description="Inspect and optionally extract verified promotion candidate archives.",
    )
    parser.add_argument("--archive", required=True, help="Path to the downloaded artifact zip.")
    parser.add_argument(
        "--suite",
        required=True,
        choices=sorted(SUITE_CANDIDATE_FILES.keys()),
        help="Candidate suite name.",
    )
    parser.add_argument("--run-id", required=True, help="Verified GitHub Actions run ID.")
    parser.add_argument("--sha", required=True, help="Verified 40-char head commit SHA.")
    parser.add_argument("--workflow", required=True, help="Verified GitHub Actions workflow name.")
    parser.add_argument(
        "--dest",
        default=None,
        help="Optional destination directory to extract validated candidate files into.",
    )
    parser.add_argument(
        "--repo-root",
        default=".",
        help="Repository root used when --check-instrumentation-digest is enabled.",
    )
    parser.add_argument(
        "--check-instrumentation-digest",
        action="store_true",
        help="Verify opensim-live-latency instrumentationSha256 against current repo files.",
    )
    parser.add_argument(
        "--check-workload-contract",
        action="store_true",
        default=True,
        help="Verify opensim-workload workloadContract.tierFingerprints and canonical suites against tools/ci/canonical_workloads.json (enabled by default).",
    )
    parser.add_argument(
        "--json-result",
        action="store_true",
        help="Emit machine-readable JSON result to stdout.",
    )
    args = parser.parse_args(argv)

    try:
        result = inspect_candidate_archive(
            Path(args.archive),
            suite=args.suite,
            run_id=args.run_id,
            sha=args.sha,
            workflow=args.workflow,
            dest_dir=Path(args.dest) if args.dest else None,
            repo_root=Path(args.repo_root),
            check_instrumentation_digest=args.check_instrumentation_digest,
            check_workload_contract=args.check_workload_contract,
        )
    except CandidateInspectionError as exc:
        failure = CandidateInspectionResult(
            ok=False,
            suite=args.suite,
            run_id=args.run_id,
            reason=str(exc),
            filename=exc.filename,
            missing_fields=exc.missing_fields,
            mismatched_fields=exc.mismatched_fields,
            legacy_pre_provenance=exc.legacy_pre_provenance,
        )
        if args.json_result:
            print(json.dumps(failure.to_dict()))
        else:
            print(str(exc), file=sys.stderr)
        return 1

    if args.json_result:
        print(json.dumps(result.to_dict()))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
