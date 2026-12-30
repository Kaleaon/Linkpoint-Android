#!/usr/bin/env python3
"""Inspect and optionally extract verified promotion candidate artifact archives.

Shared by both ``resolve-scopes`` (prefiltering stale/pre-provenance candidates
before matrix fan-out) and ``collect-candidates`` (strictly validating and
extracting candidate bundles) in ``.github/workflows/promote-device-baselines.yml``.

Exit codes:
    0: Candidate archive passed all entry safety and provenance checks.
    1: Candidate archive failed validation (missing/ambiguous entry, unsafe path,
       corrupt JSON, provenance value mismatch, or stale instrumentation digest).
    2: Candidate archive is missing required embedded provenance fields
       (legacy pre-provenance artifact, e.g. generated before workflow/runId
       stamping was added).

Uses only the Python standard library (plus sibling ``tools/ci/report_junit.py``
for ``opensim-live-latency`` instrumentation digest verification).
"""

from __future__ import annotations

import argparse
from dataclasses import dataclass
import json
from pathlib import Path, PurePosixPath
import stat
import sys
from typing import Sequence
import zipfile

_CI_DIR = Path(__file__).resolve().parent
if str(_CI_DIR) not in sys.path:
    sys.path.insert(0, str(_CI_DIR))

MAX_ARCHIVE_ENTRY_BYTES = 32 * 1024 * 1024

SUITE_CANDIDATE_FILES: dict[str, tuple[str, ...]] = {
    "jvm": ("benchmark_baseline_candidate.json",),
    "macrobenchmark": ("macrobenchmark_baseline_candidate.json",),
    "emulator-macrobenchmark": ("macrobenchmark_baseline_candidate.json",),
    "pss-soak": ("pss_soak_baseline_candidate.json",),
    "thermal-stability": ("thermal_stability_baseline_candidate.json",),
    "baseline-profile": ("baseline-prof.txt", "startup-prof.txt"),
    "profile": ("baseline-prof.txt", "startup-prof.txt"),
    "physical-macrobenchmark": ("macrobenchmark_baseline_physical_candidate.json",),
    "physical-instrumentation": (
        "pss_soak_baseline_physical_candidate.json",
        "thermal_stability_baseline_physical_candidate.json",
    ),
    "physical-baseline-profile": ("baseline-prof.txt", "startup-prof.txt"),
    "physical-profile": ("baseline-prof.txt", "startup-prof.txt"),
    "opensim-live-latency": ("opensim_live_latency_baseline_candidate.json",),
    "opensim-workload": ("opensim_workload_baseline_candidate.json",),
}

COMMIT_PROVENANCE_SUITES: frozenset[str] = frozenset(
    {
        "jvm",
        "macrobenchmark",
        "emulator-macrobenchmark",
        "physical-macrobenchmark",
        "opensim-live-latency",
        "opensim-workload",
    }
)


class CandidateArchiveError(ValueError):
    """Raised when a candidate archive fails safety or provenance validation."""

    def __init__(
        self,
        message: str,
        *,
        is_legacy_pre_provenance: bool = False,
        missing_fields: tuple[str, ...] = (),
    ) -> None:
        super().__init__(message)
        self.is_legacy_pre_provenance = is_legacy_pre_provenance
        self.missing_fields = missing_fields


@dataclass(frozen=True)
class VerifiedArchiveEntry:
    name: str
    content: bytes


def _is_nonempty_str(value: object) -> bool:
    return value is not None and bool(str(value).strip())


def inspect_and_extract_candidate_archive(
    archive_path: Path,
    *,
    suite: str,
    run_id: str,
    sha: str,
    workflow: str,
    extract_to: Path | None = None,
    repo_root: Path | None = None,
) -> list[VerifiedArchiveEntry]:
    """Validate candidate archive entries and embedded JSON provenance.

    When ``extract_to`` is provided, validated files are written atomically only
    after every required file in the archive passes validation.
    """
    if suite not in SUITE_CANDIDATE_FILES:
        raise CandidateArchiveError(f"Unsupported candidate suite: {suite}")

    expected_names = SUITE_CANDIDATE_FILES[suite]
    uses_commit = suite in COMMIT_PROVENANCE_SUITES
    container_key = "commit" if uses_commit else "provenance"
    sha_key = "sha" if uses_commit else "commitSha"
    verified_entries: list[VerifiedArchiveEntry] = []

    try:
        bundle_cm = zipfile.ZipFile(archive_path)
    except (OSError, zipfile.BadZipFile) as exc:
        raise CandidateArchiveError(f"Unable to open candidate archive {archive_path}: {exc}") from exc

    with bundle_cm as bundle:
        infolist = bundle.infolist()
        for name in expected_names:
            matches = [info for info in infolist if PurePosixPath(info.filename).name == name]
            if len(matches) != 1:
                raise CandidateArchiveError(f"Missing or ambiguous candidate: {name}")
            info = matches[0]
            entry_path = PurePosixPath(info.filename)
            if (
                entry_path.is_absolute()
                or ".." in entry_path.parts
                or "\\" in info.filename
                or stat.S_ISLNK(info.external_attr >> 16)
                or info.is_dir()
                or info.file_size > MAX_ARCHIVE_ENTRY_BYTES
            ):
                raise CandidateArchiveError(f"Unsafe candidate archive entry: {name}")

            content = bundle.read(info)
            if name.endswith(".json"):
                try:
                    document = json.loads(content)
                except (UnicodeDecodeError, json.JSONDecodeError) as exc:
                    raise CandidateArchiveError(f"Invalid JSON in candidate {name}: {exc}") from exc
                if not isinstance(document, dict):
                    raise CandidateArchiveError(f"Candidate JSON root must be an object: {name}")

                provenance = document.get(container_key)
                if not isinstance(provenance, dict):
                    missing = (
                        f"{container_key}.runId",
                        f"{container_key}.{sha_key}",
                        f"{container_key}.workflow",
                    )
                    raise CandidateArchiveError(
                        f"Candidate provenance does not match verified run: {name} "
                        f"(missing provenance fields: {', '.join(missing)})",
                        is_legacy_pre_provenance=True,
                        missing_fields=missing,
                    )

                missing_fields: list[str] = []
                for field in ("runId", sha_key, "workflow"):
                    if not _is_nonempty_str(provenance.get(field)):
                        missing_fields.append(f"{container_key}.{field}")
                if missing_fields:
                    raise CandidateArchiveError(
                        f"Candidate provenance does not match verified run: {name} "
                        f"(missing provenance fields: {', '.join(missing_fields)})",
                        is_legacy_pre_provenance=True,
                        missing_fields=tuple(missing_fields),
                    )

                mismatches: list[str] = []
                if str(provenance.get("runId")).strip() != str(run_id).strip():
                    mismatches.append(f"{container_key}.runId")
                if str(provenance.get(sha_key)).strip() != str(sha).strip():
                    mismatches.append(f"{container_key}.{sha_key}")
                if str(provenance.get("workflow")).strip() != str(workflow).strip():
                    mismatches.append(f"{container_key}.workflow")
                if mismatches:
                    raise CandidateArchiveError(
                        f"Candidate provenance does not match verified run: {name} "
                        f"(mismatched fields: {', '.join(mismatches)})"
                    )

                if suite == "opensim-live-latency":
                    resolved_root = (repo_root or Path.cwd()).resolve()
                    import report_junit

                    expected_instrumentation_sha256 = report_junit.compute_live_instrumentation_digest(
                        resolved_root
                    )
                    actual_digest = provenance.get("instrumentationSha256")
                    if actual_digest != expected_instrumentation_sha256:
                        raise CandidateArchiveError(
                            f"Candidate instrumentationSha256 ({actual_digest!r}) "
                            f"does not match current main ({expected_instrumentation_sha256}): {name}"
                        )

            verified_entries.append(VerifiedArchiveEntry(name=name, content=content))

    if extract_to is not None:
        extract_to.mkdir(parents=True, exist_ok=True)
        for entry in verified_entries:
            (extract_to / entry.name).write_bytes(entry.content)

    return verified_entries


def main(argv: Sequence[str] | None = None) -> int:
    parser = argparse.ArgumentParser(
        description="Inspect and optionally extract a verified promotion candidate archive."
    )
    parser.add_argument("--archive", required=True, type=Path, help="Path to the downloaded artifact zip.")
    parser.add_argument("--suite", required=True, help="Promotion candidate suite identifier.")
    parser.add_argument("--run-id", required=True, help="Expected verified GitHub Actions run ID.")
    parser.add_argument("--sha", required=True, help="Expected verified 40-character commit SHA.")
    parser.add_argument("--workflow", required=True, help="Expected verified GitHub Actions workflow name.")
    parser.add_argument(
        "--extract-to",
        type=Path,
        default=None,
        help="Optional directory to extract validated candidate files into.",
    )
    parser.add_argument(
        "--repo-root",
        type=Path,
        default=None,
        help="Repository root used to compute expected opensim-live-latency instrumentation digest.",
    )
    args = parser.parse_args(argv)

    try:
        inspect_and_extract_candidate_archive(
            args.archive,
            suite=args.suite,
            run_id=args.run_id,
            sha=args.sha,
            workflow=args.workflow,
            extract_to=args.extract_to,
            repo_root=args.repo_root,
        )
    except CandidateArchiveError as exc:
        print(str(exc), file=sys.stderr)
        return 2 if exc.is_legacy_pre_provenance else 1
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
