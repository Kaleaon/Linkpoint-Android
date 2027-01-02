"""Unit tests for tools/ci/check_benchmark_coverage_guardrail.py."""

from __future__ import annotations

from pathlib import Path
import subprocess
import sys
import tempfile
import unittest

_TOOLS_CI_DIR = str(Path(__file__).resolve().parent)
if _TOOLS_CI_DIR not in sys.path:
    sys.path.insert(0, _TOOLS_CI_DIR)

import check_benchmark_coverage_guardrail as checker  # noqa: E402


REPO_ROOT = Path(__file__).resolve().parents[2]

SAMPLE_HEADER = """#pragma once
#include <cstdint>
namespace linkpoint::texcomp {
enum class Format : int32_t {
    kRgba8 = 0,
    kAstc4x4 = 1,
    kEtc2EacRgba8 = 2,
    kEtc2Rgb8 = 3,
    kRg8 = 4,
    kAstc6x6 = 5,
    kAstc8x8 = 6,
    kEacRg11 = 7,
};
}
"""

SAMPLE_BENCHMARK = """#include "linkpoint_texcomp.h"
int main() {
    auto a = linkpoint::texcomp::Format::kAstc4x4;
    auto b = linkpoint::texcomp::Format::kAstc6x6;
    auto c = linkpoint::texcomp::Format::kAstc8x8;
    auto d = linkpoint::texcomp::Format::kEtc2EacRgba8;
    auto e = linkpoint::texcomp::Format::kEtc2Rgb8;
    auto f = linkpoint::texcomp::Format::kEacRg11;
    summarize_nanos(kSuiteName, "compress_256x256_astc_4x4", s);
    summarize_nanos(kSuiteName, "compress_256x256_astc_6x6", s);
    summarize_nanos(kSuiteName, "compress_256x256_astc_8x8", s);
    summarize_nanos(kSuiteName, "compress_256x256_etc2_eac_rgba8", s);
    summarize_nanos(kSuiteName, "compress_256x256_etc2_rgb8", s);
    summarize_nanos(kSuiteName, "compress_256x256_eac_rg11", s);
    return 0;
}
"""


def _write_file(path: Path, content: str) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(content, encoding="utf-8")


class CheckBenchmarkCoverageGuardrailTest(unittest.TestCase):
    def _create_minimal_repo(
        self,
        root: Path,
        *,
        header: str = SAMPLE_HEADER,
        benchmark: str = SAMPLE_BENCHMARK,
    ) -> None:
        _write_file(root / checker.TEXCOMP_HEADER_REL, header)
        _write_file(root / checker.TEXCOMP_BENCHMARK_REL, benchmark)

    def test_real_repository_passes_native_format_check(self) -> None:
        errors = checker.check_native_texcomp_format_coverage(REPO_ROOT)
        self.assertEqual(errors, [])

    def test_fails_when_new_compressed_format_is_unbenchmarked(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            header_with_bc7 = SAMPLE_HEADER.replace(
                "    kEacRg11 = 7,\n",
                "    kEacRg11 = 7,\n    kBc7Rgba = 8,\n",
            )
            self._create_minimal_repo(root, header=header_with_bc7)
            errors = checker.check_native_texcomp_format_coverage(root)
            self.assertEqual(len(errors), 1)
            self.assertIn("kBc7Rgba", errors[0])

    def test_fails_when_format_referenced_but_missing_summarize_nanos_metric(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            benchmark_without_metric = SAMPLE_BENCHMARK.replace(
                '    summarize_nanos(kSuiteName, "compress_256x256_eac_rg11", s);\n',
                "",
            )
            self._create_minimal_repo(root, benchmark=benchmark_without_metric)
            errors = checker.check_native_texcomp_format_coverage(root)
            self.assertEqual(len(errors), 1)
            self.assertIn("kEacRg11", errors[0])
            self.assertIn("summarize_nanos", errors[0])

    def test_legacy_allowlist_is_empty_and_k_etc2_rgb8_is_enforced(self) -> None:
        self.assertEqual(checker.LEGACY_ALLOWLISTED_TEXCOMP_FORMATS, frozenset())
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            benchmark_without_etc2_rgb8 = SAMPLE_BENCHMARK.replace(
                "    auto e = linkpoint::texcomp::Format::kEtc2Rgb8;\n",
                "",
            ).replace(
                '    summarize_nanos(kSuiteName, "compress_256x256_etc2_rgb8", s);\n',
                "",
            )
            self._create_minimal_repo(root, benchmark=benchmark_without_etc2_rgb8)
            errors = checker.check_native_texcomp_format_coverage(root)
            self.assertEqual(len(errors), 1)
            self.assertIn("kEtc2Rgb8", errors[0])

    def test_uncompressed_formats_do_not_require_benchmarks(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            self._create_minimal_repo(root)
            errors = checker.check_native_texcomp_format_coverage(root)
            self.assertEqual(errors, [])

    def test_unscoped_perf_and_arbitrary_scopes_fail_without_benchmark(self) -> None:
        for subject in (
            "perf: reduce startup allocations",
            "perf!: switch cache layout",
            "perf(memory): VRAM-scale auxiliary PBR GPU caches under 25% aggregate cap",
            "perf(evidence-locker): use local draft state and debounced IO persistence",
        ):
            with self.subTest(subject=subject):
                errors = checker.check_perf_commit_benchmark_coverage(
                    commit_messages=[subject],
                    changed_files=[
                        "app/src/main/kotlin/app/linkpoint/viewer/ui/IncidentEvidenceLockerSheet.kt",
                    ],
                )
                self.assertEqual(len(errors), 1)
                self.assertIn("BENCHMARK_EXEMPT", errors[0])

    def test_hot_path_files_fail_without_perf_tag_or_benchmark(self) -> None:
        for hot_path in sorted(checker.HOT_PATH_BENCHMARK_FILES):
            with self.subTest(hot_path=hot_path):
                errors = checker.check_perf_commit_benchmark_coverage(
                    commit_messages=["Cache backdrop blur RenderEffect in LiquidGlassBackdropBlurElement"],
                    changed_files=[hot_path],
                )
                self.assertEqual(len(errors), 1)
                self.assertIn(hot_path, errors[0])
                self.assertIn("BENCHMARK_EXEMPT", errors[0])

    def test_hot_path_file_passes_with_benchmark_or_exemption(self) -> None:
        hot_path = "viewer-theme/src/main/kotlin/app/linkpoint/viewer/ui/components/LiquidGlassShaderSources.kt"
        errors_with_bench = checker.check_perf_commit_benchmark_coverage(
            commit_messages=["Cache backdrop blur RenderEffect"],
            changed_files=[
                hot_path,
                "app/src/benchmarkTest/kotlin/app/linkpoint/viewer/ui/LiquidGlassBackdropBlurBenchmarkTest.kt",
            ],
        )
        self.assertEqual(errors_with_bench, [])

        errors_with_exempt = checker.check_perf_commit_benchmark_coverage(
            commit_messages=[
                "fix(ui): fix typo in blur modifier\n\nBENCHMARK_EXEMPT: Pure naming cleanup with no runtime change"
            ],
            changed_files=[hot_path],
        )
        self.assertEqual(errors_with_exempt, [])

    def test_perf_gles_without_benchmark_or_exemption_fails(self) -> None:
        errors = checker.check_perf_commit_benchmark_coverage(
            commit_messages=["perf(gles): pack skinning weights into ubyte4"],
            changed_files=[
                "world/src/main/kotlin/app/linkpoint/viewer/world/gles/GlesGeometryCache.kt",
                "world/src/test/kotlin/app/linkpoint/viewer/world/GlesPackedSkinningAndTangentTest.kt",
            ],
        )
        self.assertEqual(len(errors), 1)
        self.assertIn("perf(gles)", errors[0])
        self.assertIn("BENCHMARK_EXEMPT", errors[0])

    def test_perf_world_without_benchmark_or_exemption_fails(self) -> None:
        errors = checker.check_perf_commit_benchmark_coverage(
            commit_messages=["perf(world): defer draw-load telemetry refresh"],
            changed_files=[
                "world/src/main/kotlin/app/linkpoint/viewer/world/WorldRendererFrameLoopTelemetry.kt",
            ],
        )
        self.assertEqual(len(errors), 1)
        self.assertIn("perf(world)", errors[0])

    def test_perf_gles_with_benchmark_file_passes(self) -> None:
        errors = checker.check_perf_commit_benchmark_coverage(
            commit_messages=["perf(gles): pack skinning weights into ubyte4"],
            changed_files=[
                "world/src/main/kotlin/app/linkpoint/viewer/world/gles/GlesGeometryCache.kt",
                "world/src/benchmarkTest/kotlin/app/linkpoint/viewer/world/gles/GlesGeometryVertexPackingBenchmarkTest.kt",
            ],
        )
        self.assertEqual(errors, [])

    def test_perf_gles_with_explicit_exemption_passes(self) -> None:
        errors = checker.check_perf_commit_benchmark_coverage(
            commit_messages=[
                "perf(gles): skip redundant GL state bind\n\nBENCHMARK_EXEMPT: GL driver call cannot be micro-benchmarked on JVM"
            ],
            changed_files=[
                "world/src/main/kotlin/app/linkpoint/viewer/world/gles/GlesDrawList.kt",
            ],
        )
        self.assertEqual(errors, [])

    def test_perf_gles_with_empty_exemption_reason_fails(self) -> None:
        errors = checker.check_perf_commit_benchmark_coverage(
            commit_messages=["perf(gles): tweak state\n\nBENCHMARK_EXEMPT:   "],
            changed_files=[
                "world/src/main/kotlin/app/linkpoint/viewer/world/gles/GlesDrawList.kt",
            ],
        )
        self.assertEqual(len(errors), 1)

    def test_non_perf_commit_passes_without_benchmark(self) -> None:
        errors = checker.check_perf_commit_benchmark_coverage(
            commit_messages=["fix(gles): guard null texture handle"],
            changed_files=[
                "world/src/main/kotlin/app/linkpoint/viewer/world/gles/GlesTextureCache.kt",
            ],
        )
        self.assertEqual(errors, [])

    def test_git_commit_range_detection_in_temp_repo(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            self._create_minimal_repo(root)

            def git(*args: str) -> None:
                subprocess.run(
                    ["git", *args],
                    cwd=str(root),
                    check=True,
                    capture_output=True,
                    text=True,
                )

            git("init", "-b", "main")
            git("config", "user.email", "test@example.com")
            git("config", "user.name", "Test User")
            git("add", ".")
            git("commit", "-m", "chore: initial commit")

            git("checkout", "-b", "feat/perf-test")
            _write_file(
                root / "world/src/main/kotlin/app/linkpoint/viewer/world/gles/HotPath.kt",
                "package app.linkpoint.viewer.world.gles\nobject HotPath\n",
            )
            git("add", ".")
            git("commit", "-m", "perf(gles): optimize hot path without benchmark")

            errors = checker.check_benchmark_coverage_guardrail(root, base_ref="main")
            self.assertEqual(len(errors), 1)
            self.assertIn("perf(gles)", errors[0])

            _write_file(
                root / "world/src/benchmarkTest/kotlin/app/linkpoint/viewer/world/gles/HotPathBenchmarkTest.kt",
                "package app.linkpoint.viewer.world.gles\nclass HotPathBenchmarkTest\n",
            )
            git("add", ".")
            git("commit", "-m", "test(gles): add benchmark for hot path")

            errors_after = checker.check_benchmark_coverage_guardrail(root, base_ref="main")
            self.assertEqual(errors_after, [])

            git("checkout", "main")
            git("checkout", "-b", "feat/hot-path-untagged")
            _write_file(
                root / "viewer-contracts/src/main/kotlin/app/linkpoint/viewer/MemoryBudgetProfile.kt",
                "package app.linkpoint.viewer\nobject MemoryBudgetProfile\n",
            )
            git("add", ".")
            git("commit", "-m", "refactor: adjust memory budget scaling")

            hot_path_errors = checker.check_benchmark_coverage_guardrail(root, base_ref="main")
            self.assertEqual(len(hot_path_errors), 1)
            self.assertIn("MemoryBudgetProfile.kt", hot_path_errors[0])

            _write_file(
                root / "app/src/benchmarkTest/kotlin/app/linkpoint/viewer/MemoryBudgetProfileBenchmarkTest.kt",
                "package app.linkpoint.viewer\nclass MemoryBudgetProfileBenchmarkTest\n",
            )
            git("add", ".")
            git("commit", "-m", "test: add MemoryBudgetProfile benchmark")

            hot_path_errors_after = checker.check_benchmark_coverage_guardrail(root, base_ref="main")
            self.assertEqual(hot_path_errors_after, [])


if __name__ == "__main__":
    unittest.main()
