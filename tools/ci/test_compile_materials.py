#!/usr/bin/env python3
"""Unit tests for tools/compile_materials.sh."""

from __future__ import annotations

import hashlib
import os
import re
import stat
import subprocess
import tarfile
import tempfile
import unittest
from pathlib import Path

REPO_ROOT = Path(__file__).resolve().parents[2]
COMPILE_SCRIPT = REPO_ROOT / "tools/compile_materials.sh"
SETUP_MATC_SCRIPT = REPO_ROOT / "tools/ci/setup_filament_matc.sh"
VERSIONS_TOML = REPO_ROOT / "gradle/libs.versions.toml"
INCLUDE_DIRECTIVE_RE = re.compile(r"^\s*//!include\s+(\S+)\s*$")


def _read_pinned_filament_version() -> str:
    content = VERSIONS_TOML.read_text(encoding="utf-8")
    match = re.search(r'^\s*filament\s*=\s*"([0-9]+\.[0-9]+\.[0-9]+)"', content, re.MULTILINE)
    if not match:
        raise AssertionError(f"Could not find filament version in {VERSIONS_TOML}")
    return match.group(1)


def _reference_expand_includes(source: str, include_dir: Path) -> str:
    """Mirror MatFileParser.expandIncludes() in Kotlin for byte-level comparison."""
    out_parts: list[str] = []
    lines = source.splitlines()
    for idx, line in enumerate(lines):
        match = INCLUDE_DIRECTIVE_RE.match(line)
        if match:
            inc_name = match.group(1).strip('"')
            inc_content = (include_dir / inc_name).read_text(encoding="utf-8")
            out_parts.append(inc_content)
            if not inc_content.endswith("\n"):
                out_parts.append("\n")
            out_parts.append("\n")
        else:
            out_parts.append(line)
            if idx < len(lines) - 1:
                out_parts.append("\n")
    return "".join(out_parts)


class CompileMaterialsScriptTest(unittest.TestCase):
    def setUp(self) -> None:
        self.filament_version = _read_pinned_filament_version()
        self.matc_version = self.filament_version.split(".")[1]

    def _write_executable(self, path: Path, content: str) -> None:
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(content, encoding="utf-8")
        path.chmod(path.stat().st_mode | stat.S_IXUSR | stat.S_IXGRP | stat.S_IXOTH)

    def _create_stub_matc(
        self,
        root: Path,
        *,
        body: str | None = None,
        args_log: Path | None = None,
    ) -> Path:
        """Create a stub matc binary with a matching .filament-version stamp."""
        toolchain_dir = root / f"filament-{self.filament_version}"
        bin_dir = toolchain_dir / "filament" / "bin"
        matc_path = bin_dir / "matc"
        (toolchain_dir / ".filament-version").parent.mkdir(parents=True, exist_ok=True)
        (toolchain_dir / ".filament-version").write_text(f"{self.filament_version}\n", encoding="utf-8")

        args_log_snippet = (
            f'printf "%s\\n" "$*" >> "{args_log}"\n'
            if args_log is not None
            else ""
        )
        compile_body = (
            body
            if body is not None
            else (
                'cp "$input_file" "$output_file"\n'
            )
        )
        script = (
            "#!/usr/bin/env bash\n"
            "set -euo pipefail\n"
            'if [[ "${1:-}" == "--version" ]]; then\n'
            f'    printf "%s\\n" "{self.matc_version}"\n'
            "    exit 0\n"
            "fi\n"
            f"{args_log_snippet}"
            'output_file=""\n'
            'input_file=""\n'
            'for arg in "$@"; do\n'
            '    case "$arg" in\n'
            "        --output=*)\n"
            '            output_file="${arg#--output=}"\n'
            "            ;;\n"
            "        --*)\n"
            "            ;;\n"
            "        *)\n"
            '            input_file="$arg"\n'
            "            ;;\n"
            "    esac\n"
            "done\n"
            f"{compile_body}"
        )
        self._write_executable(matc_path, script)
        return matc_path

    def _run_compile(
        self,
        *,
        matc: Path,
        src_dir: Path,
        out_dir: Path,
        args: list[str] | None = None,
        extra_env: dict[str, str] | None = None,
    ) -> subprocess.CompletedProcess[str]:
        env = os.environ.copy()
        env["MATC"] = str(matc)
        env["SRC_DIR"] = str(src_dir)
        env["OUT_DIR"] = str(out_dir)
        env["VERSIONS_TOML"] = str(VERSIONS_TOML)
        env.pop("MATC_JOBS", None)
        if extra_env:
            env.update(extra_env)
        cmd = [str(COMPILE_SCRIPT)]
        if args:
            cmd.extend(args)
        return subprocess.run(
            cmd,
            cwd=REPO_ROOT,
            env=env,
            capture_output=True,
            text=True,
            check=False,
        )

    def test_awk_include_expansion_matches_mat_file_parser(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            src_dir = root / "materials"
            inc_dir = src_dir / "include"
            out_dir = root / "out"
            inc_dir.mkdir(parents=True)

            (inc_dir / "header_a.glsl").write_text("float helperA() { return 1.0; }\n", encoding="utf-8")
            # Intentionally omit trailing newline on header_b to verify newline normalization.
            (inc_dir / "header_b.glsl").write_text("float helperB() { return 2.0; }", encoding="utf-8")

            mat_source = (
                "material {\n"
                "    name : test_expand\n"
                "}\n"
                "fragment {\n"
                "    //!include header_a.glsl\n"
                '    //!include "header_b.glsl"\n'
                "    void material(inout MaterialInputs material) {\n"
                "        prepareMaterial(material);\n"
                "    }\n"
                "}\n"
            )
            (src_dir / "test_expand.mat").write_text(mat_source, encoding="utf-8")
            matc = self._create_stub_matc(root)

            result = self._run_compile(matc=matc, src_dir=src_dir, out_dir=out_dir)
            self.assertEqual(result.returncode, 0, msg=result.stderr)

            compiled = (out_dir / "test_expand.filamat").read_text(encoding="utf-8")
            expected = _reference_expand_includes(mat_source, inc_dir) + "\n"
            self.assertEqual(compiled, expected)

    def test_missing_include_fails_without_writing_output(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            src_dir = root / "materials"
            (src_dir / "include").mkdir(parents=True)
            out_dir = root / "out"

            (src_dir / "broken.mat").write_text(
                "material { name : broken }\n//!include does_not_exist.glsl\n",
                encoding="utf-8",
            )
            matc = self._create_stub_matc(root)

            result = self._run_compile(matc=matc, src_dir=src_dir, out_dir=out_dir)
            self.assertNotEqual(result.returncode, 0)
            self.assertIn("does_not_exist.glsl", result.stderr)
            self.assertIn("broken.mat", result.stderr)
            self.assertFalse((out_dir / "broken.filamat").exists())

    def test_parallel_matc_jobs_runs_concurrently_and_outputs_all_bundles(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            src_dir = root / "materials"
            (src_dir / "include").mkdir(parents=True)
            out_dir = root / "out"
            active_dir = root / "active"
            active_dir.mkdir(parents=True)
            max_file = root / "max_concurrency.txt"

            shader_names = [f"shader_{i}" for i in range(6)]
            for name in shader_names:
                (src_dir / f"{name}.mat").write_text(f"material {{ name : {name} }}\n", encoding="utf-8")

            # Track peak concurrent matc invocations via lock-free marker files.
            body = (
                f'active_dir="{active_dir}"\n'
                f'max_file="{max_file}"\n'
                'marker="${active_dir}/$$"\n'
                ': > "$marker"\n'
                'sleep 0.15\n'
                'count=$(ls -1 "$active_dir" | wc -l | tr -d "[:space:]")\n'
                'printf "%s\\n" "$count" >> "$max_file"\n'
                'cp "$input_file" "$output_file"\n'
                'rm -f "$marker"\n'
            )
            matc = self._create_stub_matc(root, body=body)

            result = self._run_compile(
                matc=matc,
                src_dir=src_dir,
                out_dir=out_dir,
                extra_env={"MATC_JOBS": "4"},
            )
            self.assertEqual(result.returncode, 0, msg=result.stderr)

            for name in shader_names:
                out_file = out_dir / f"{name}.filamat"
                self.assertTrue(out_file.is_file(), f"Missing output {out_file}")
                self.assertIn(f"name : {name}", out_file.read_text(encoding="utf-8"))

            observed = [int(line.strip()) for line in max_file.read_text(encoding="utf-8").splitlines() if line.strip()]
            self.assertTrue(observed, "Expected concurrency observations")
            self.assertGreaterEqual(max(observed), 2, f"Expected parallel overlap with MATC_JOBS=4, saw {observed}")
            self.assertLessEqual(max(observed), 4, f"Exceeded MATC_JOBS=4 concurrency limit, saw {observed}")

    def test_invalid_matc_jobs_falls_back_to_serial_one(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            src_dir = root / "materials"
            (src_dir / "include").mkdir(parents=True)
            out_dir = root / "out"
            (src_dir / "only.mat").write_text("material { name : only }\n", encoding="utf-8")
            matc = self._create_stub_matc(root)

            for bad_value in ("0", "-3", "not-a-number"):
                result = self._run_compile(
                    matc=matc,
                    src_dir=src_dir,
                    out_dir=out_dir,
                    extra_env={"MATC_JOBS": bad_value},
                )
                self.assertEqual(result.returncode, 0, msg=f"MATC_JOBS={bad_value}: {result.stderr}")
                self.assertIn("falling back to 1", result.stderr)
                self.assertTrue((out_dir / "only.filamat").is_file())

    def test_partial_failure_leaves_no_partial_filamat_and_reports_shader(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            src_dir = root / "materials"
            (src_dir / "include").mkdir(parents=True)
            out_dir = root / "out"

            for name in ("good_a", "bad_shader", "good_b", "good_c"):
                (src_dir / f"{name}.mat").write_text(f"material {{ name : {name} }}\n", encoding="utf-8")

            # Write partial bytes to --output before failing on bad_shader.
            body = (
                'if grep -q "name : bad_shader" "$input_file"; then\n'
                '    printf "PARTIAL_CORRUPT_DATA" > "$output_file"\n'
                '    echo "matc simulated syntax error" >&2\n'
                "    exit 2\n"
                "fi\n"
                'cp "$input_file" "$output_file"\n'
            )
            matc = self._create_stub_matc(root, body=body)

            result = self._run_compile(
                matc=matc,
                src_dir=src_dir,
                out_dir=out_dir,
                extra_env={"MATC_JOBS": "3"},
            )
            self.assertNotEqual(result.returncode, 0)
            self.assertIn("bad_shader.mat", result.stderr)
            self.assertFalse(
                (out_dir / "bad_shader.filamat").exists(),
                "Partial .filamat output for failing shader must not be moved into OUT_DIR",
            )

    def test_subset_positional_arguments_compile_only_requested_shaders(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            src_dir = root / "materials"
            (src_dir / "include").mkdir(parents=True)
            out_dir = root / "out"
            out_dir.mkdir(parents=True)

            for name in ("alpha", "beta", "gamma"):
                (src_dir / f"{name}.mat").write_text(f"material {{ name : {name} }}\n", encoding="utf-8")

            # Pre-seed an unrelated compiled shader in OUT_DIR to ensure subset mode preserves it.
            (out_dir / "gamma.filamat").write_text("existing-gamma-bundle\n", encoding="utf-8")

            matc = self._create_stub_matc(root)
            result = self._run_compile(
                matc=matc,
                src_dir=src_dir,
                out_dir=out_dir,
                args=[str(src_dir / "alpha.mat")],
                extra_env={"MATC_JOBS": "2"},
            )
            self.assertEqual(result.returncode, 0, msg=result.stderr)
            self.assertTrue((out_dir / "alpha.filamat").is_file())
            self.assertFalse((out_dir / "beta.filamat").exists())
            self.assertEqual((out_dir / "gamma.filamat").read_text(encoding="utf-8"), "existing-gamma-bundle\n")

    def test_missing_positional_argument_fails(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            src_dir = root / "materials"
            (src_dir / "include").mkdir(parents=True)
            out_dir = root / "out"
            matc = self._create_stub_matc(root)

            result = self._run_compile(
                matc=matc,
                src_dir=src_dir,
                out_dir=out_dir,
                args=[str(src_dir / "nonexistent.mat")],
            )
            self.assertNotEqual(result.returncode, 0)
            self.assertIn("nonexistent.mat", result.stderr)

    def test_real_repository_materials_expand_cleanly(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            out_dir = root / "out"
            args_log = root / "matc_args.log"
            matc = self._create_stub_matc(root, args_log=args_log)

            result = self._run_compile(
                matc=matc,
                src_dir=REPO_ROOT / "materials",
                out_dir=out_dir,
                extra_env={"MATC_JOBS": "4"},
            )
            self.assertEqual(result.returncode, 0, msg=result.stderr)

            expected_mats = sorted((REPO_ROOT / "materials").glob("*.mat"))
            self.assertGreater(len(expected_mats), 0)

            invocations = [line.strip() for line in args_log.read_text(encoding="utf-8").splitlines() if line.strip()]
            self.assertEqual(len(invocations), len(expected_mats))
            for invocation in invocations:
                flags = invocation.split()
                self.assertIn("--platform=mobile", flags)
                self.assertIn("--api=opengl", flags)
                self.assertIn("--api=vulkan", flags)
                self.assertNotIn("--optimize-size", flags, "matc must use default speed optimization instead of --optimize-size")

            for mat_path in expected_mats:
                out_file = out_dir / f"{mat_path.stem}.filamat"
                self.assertTrue(out_file.is_file(), f"Missing expanded output for {mat_path.name}")
                content = out_file.read_text(encoding="utf-8")
                self.assertNotIn("//!include", content, f"Unexpanded //!include left in {mat_path.name}")
                self.assertNotIn("//!define", content, f"Unexpanded //!define left in {mat_path.name}")
                self.assertNotIn("//!ifndef", content, f"Unexpanded //!ifndef left in {mat_path.name}")
                self.assertNotIn("//!ifdef", content, f"Unexpanded //!ifdef left in {mat_path.name}")
                self.assertNotIn("//!endif", content, f"Unexpanded //!endif left in {mat_path.name}")

            # The unlit particle/prim consumers must not expand lit-only caustics
            # or material fields; actual matc rejects these undeclared symbols.
            for name in ("particle", "particle_add", "particle_multiply", "particle_screen",
                         "prim", "prim_mask", "prim_blend", "prim_blend_2pass",
                         "prim_instanced", "prim_mask_instanced"):
                expanded = (out_dir / f"{name}.filamat").read_text(encoding="utf-8")
                self.assertIn("vec3 beerTrans = exp(-l * kd * vec3(0.045, 0.0202, 0.014));", expanded, name)
                self.assertNotIn("material.baseColor.rgb *= spectralTint;", expanded, name)
                if name == "particle_multiply":
                    self.assertIn("transmittance = mix(vec3(1.0), transmittance, beerTrans);", expanded, name)
                elif name in ("particle_add", "particle_screen"):
                    self.assertIn("c.rgb *= beerTrans;", expanded, name)
                elif name == "particle":
                    self.assertIn("c.rgb = c.rgb * beerTrans + srgbToLinear(materialParams.uWaterFogColor) * L;", expanded, name)
                else:
                    self.assertIn("finalColor = finalColor * beerTrans + srgbToLinear(materialParams.uWaterFogColor) * L;", expanded, name)
                for forbidden in ("materialParams.uAmblitLightDir", "material.emissive", "postAdd"):
                    self.assertNotIn(forbidden, expanded, name)
            lit = (out_dir / "prim_lit.filamat").read_text(encoding="utf-8")
            self.assertIn("vec3 beerTrans = exp(-l * kd * vec3(0.045, 0.0202, 0.014));", lit)
            self.assertIn("postAdd *= spectralTint;", lit)
            self.assertIn("uUnderwaterCausticsStrength > 0.001", lit)

            for low_name in ("prim_lit_low", "prim_lit_mask_low"):
                low_content = (out_dir / f"{low_name}.filamat").read_text(encoding="utf-8")
                self.assertIn("quality : low", low_content, f"{low_name} must declare quality : low")
                self.assertNotIn("name : uLocalProbeWeight", low_content, f"{low_name} must omit local probe uniforms")
                self.assertNotIn("name : uLocalProbeMap", low_content, f"{low_name} must omit uLocalProbeMap")
                self.assertNotIn("name : uIblDiffuseSh0", low_content, f"{low_name} must omit uIblDiffuseSh0")
                self.assertIn("#define PBR_LIT_SKIP_LOCAL_BOX_PROBE 1", low_content, f"{low_name} must define PBR_LIT_SKIP_LOCAL_BOX_PROBE")
                self.assertIn("name : uAmblitWeight", low_content, f"{low_name} must keep uAmblitWeight")

            for high_name in ("prim_lit", "prim_lit_mask"):
                high_content = (out_dir / f"{high_name}.filamat").read_text(encoding="utf-8")
                self.assertNotIn("quality : low", high_content, f"{high_name} must keep default quality")
                self.assertIn("name : uLocalProbeWeight", high_content, f"{high_name} must keep local probe uniforms")
                self.assertIn("name : uLocalProbeMap", high_content, f"{high_name} must keep uLocalProbeMap")

            terrain_low = (out_dir / "terrain_low.filamat").read_text(encoding="utf-8")
            self.assertIn("name : terrain_low", terrain_low)
            self.assertIn("quality : low", terrain_low)
            self.assertIn("name : uComposition, precision : high", terrain_low)
            self.assertNotIn("reflections : screenspace", terrain_low)

    def test_vsm_filter_only_on_classified_non_casters(self) -> None:
        # Filament: variantFilter [vsm] removes depth-moment (MNT|DEP)
        # programs. A renderable that casts shadows with VSM enabled then
        # SIGABRTs in prepareProgramSlow (prim Dec 23, avatar_silhouette
        # Dec 26, 2026). Every material filtering vsm must therefore be a
        # classified non-caster (castShadows(false) at every bind site);
        # adding vsm to any other material fails here until classified.
        # depth_only is bound exclusively by SceneDepthPass.kt, which disables
        # shadowing on the depth-pass view (SceneDepthPass.kt:L361) and restores
        # every entity's original material in finally (SceneDepthPass.kt:L695-L765).
        # vision_sphere is bound solely by VisionSphereOverlayRenderer.kt with
        # .castShadows(false) (world/src/main/kotlin/app/linkpoint/viewer/world/VisionSphereOverlayRenderer.kt:L283).
        non_casters = {
            "ar_camera_bg", "aurora_sky", "beacon", "clouds", "depth_only", "flat",
            "god_rays", "god_rays_composite", "particle", "particle_add",
            "particle_multiply",
            "particle_screen", "probe_ggx_prefilter", "projector_gobo_blit",
            "sky", "stars", "underwater", "vision_sphere", "water", "weather_precip",
        }
        # Low-tier shadow casters for DeviceTier.CONSTRAINED GPUs cast PCF
        # shadows and only bypass VSM via runtime gating whenever
        # usesLowTierLitMaterials is true
        # (WorldRenderOptimizationQuality.kt, WorldRendererEnvironmentDelegate.kt,
        # WorldRendererLifecycle.kt).
        vsm_gated_low_tier_casters = {
            "prim_lit_low",
            "prim_lit_low_instanced",
            "prim_lit_mask_low",
            "prim_lit_mask_low_instanced",
            "terrain_low",
        }
        materials = sorted((REPO_ROOT / "materials").glob("*.mat"))
        self.assertTrue(materials, "No canonical material sources found")
        names = {p.stem for p in materials}
        self.assertFalse(non_casters - names,
                         f"Unknown non-caster materials: {sorted(non_casters - names)}")
        self.assertFalse(
            vsm_gated_low_tier_casters - names,
            f"Unknown VSM-gated low-tier materials: {sorted(vsm_gated_low_tier_casters - names)}",
        )
        self.assertFalse(
            non_casters & vsm_gated_low_tier_casters,
            f"Materials classified as both non-caster and VSM-gated low-tier: "
            f"{sorted(non_casters & vsm_gated_low_tier_casters)}",
        )
        allowed_vsm_filtered = non_casters | vsm_gated_low_tier_casters
        for path in materials:
            content = path.read_text(encoding="utf-8")
            match = re.search(r"variantFilter\s*:\s*\[([^\]]*)\]", content)
            filters = {f.strip() for f in match.group(1).split(",")} if match else set()
            with self.subTest(material=path.stem):
                if path.stem in vsm_gated_low_tier_casters:
                    self.assertRegex(
                        content,
                        r"(?m)^\s*quality\s*:\s*low\b",
                        f"{path.stem} is classified as VSM-gated low-tier and must declare quality : low",
                    )
                    self.assertIn(
                        "vsm",
                        filters,
                        f"{path.stem} is classified as VSM-gated low-tier and must filter vsm",
                    )
                if "vsm" in filters:
                    self.assertIn(
                        path.stem,
                        allowed_vsm_filtered,
                        f"{path.stem} filters vsm (no MNT|DEP) but is "
                        "neither a classified non-caster nor a VSM-gated low-tier caster",
                    )
                if path.stem.startswith(("prim", "avatar_")):
                    if path.stem not in vsm_gated_low_tier_casters:
                        self.assertNotIn("vsm", filters,
                                         f"{path.stem} casts shadows; vsm filter "
                                         "removes its depth-moment variant")
                    if path.stem.endswith("_instanced"):
                        self.assertIn("skinning", filters,
                                      f"{path.stem} is static-instanced only and must filter skinning")
                    elif path.stem != "prim_mirror":  # unskinned mirror surface
                        self.assertNotIn("skinning", filters,
                                         f"{path.stem} must support skinned "
                                         "shadow casting (MNT|DEP|SKN)")
    def test_conditional_directives_strip_guarded_params_in_includes(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            src_dir = root / "materials"
            inc_dir = src_dir / "include"
            inc_dir.mkdir(parents=True)
            out_dir = root / "out"
            matc = self._create_stub_matc(root)

            (inc_dir / "shared_params.glsl").write_text(
                "//!ifndef SKIP_HEAVY\n"
                "        { type : float, name : uHeavy },\n"
                "//!endif\n"
                "//!ifdef ENABLE_FAST\n"
                "        { type : float, name : uFast },\n"
                "//!endif\n"
                "        { type : float, name : uCommon }\n",
                encoding="utf-8",
            )
            (src_dir / "low.mat").write_text(
                "//!define SKIP_HEAVY\n"
                "//!define ENABLE_FAST\n"
                "material {\n"
                "    name : low,\n"
                "    parameters : [\n"
                "//!include shared_params.glsl\n"
                "    ]\n"
                "}\n",
                encoding="utf-8",
            )
            (src_dir / "high.mat").write_text(
                "material {\n"
                "    name : high,\n"
                "    parameters : [\n"
                "//!include shared_params.glsl\n"
                "    ]\n"
                "}\n",
                encoding="utf-8",
            )

            result = self._run_compile(matc=matc, src_dir=src_dir, out_dir=out_dir)
            self.assertEqual(result.returncode, 0, msg=result.stderr)

            low_out = (out_dir / "low.filamat").read_text(encoding="utf-8")
            self.assertNotIn("uHeavy", low_out)
            self.assertIn("uFast", low_out)
            self.assertIn("uCommon", low_out)

            high_out = (out_dir / "high.filamat").read_text(encoding="utf-8")
            self.assertIn("uHeavy", high_out)
            self.assertNotIn("uFast", high_out)
            self.assertIn("uCommon", high_out)


class SetupFilamentMatcScriptTest(unittest.TestCase):
    def setUp(self) -> None:
        self.filament_version = _read_pinned_filament_version()
        self.matc_version = self.filament_version.split(".")[1]

    def _build_synthetic_release_archive(self, root: Path) -> tuple[Path, str]:
        archive_name = f"filament-v{self.filament_version}-linux.tgz"
        archive_path = root / archive_name
        staging = root / "staging"

        matc_file = staging / "filament" / "bin" / "matc"
        matc_file.parent.mkdir(parents=True, exist_ok=True)
        matc_file.write_text(
            "#!/usr/bin/env bash\n"
            'if [[ "${1:-}" == "--version" ]]; then\n'
            f'    printf "%s\\n" "{self.matc_version}"\n'
            "    exit 0\n"
            "fi\n"
            "exit 0\n",
            encoding="utf-8",
        )
        matc_file.chmod(0o755)

        unused_files = {
            staging / "filament" / "bin" / "cmgen": "unused cmgen binary\n",
            staging / "filament" / "bin" / "filamesh": "unused filamesh binary\n",
            staging / "filament" / "include" / "filament" / "Engine.h": "// unused header\n",
            staging / "filament" / "lib" / "x86_64" / "libfilament.a": "unused static lib\n",
            staging / "filament" / "README.md": "unused docs\n",
        }
        for path, content in unused_files.items():
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_text(content, encoding="utf-8")

        with tarfile.open(archive_path, "w:gz") as tar:
            tar.add(staging / "filament", arcname="filament")

        digest = hashlib.sha256(archive_path.read_bytes()).hexdigest()
        return archive_path, digest

    def _create_stub_curl(self, bin_dir: Path, source_archive: Path) -> None:
        bin_dir.mkdir(parents=True, exist_ok=True)
        curl_stub = bin_dir / "curl"
        curl_stub.write_text(
            "#!/usr/bin/env bash\n"
            "set -euo pipefail\n"
            'out=""\n'
            'while [[ $# -gt 0 ]]; do\n'
            '    case "$1" in\n'
            "        -o)\n"
            '            out="$2"\n'
            "            shift 2\n"
            "            ;;\n"
            "        *)\n"
            "            shift\n"
            "            ;;\n"
            "    esac\n"
            "done\n"
            f'cp "{source_archive}" "$out"\n',
            encoding="utf-8",
        )
        curl_stub.chmod(0o755)

    def test_resolve_emits_v2_cache_key_with_pruner_prefix(self) -> None:
        result = subprocess.run(
            [str(SETUP_MATC_SCRIPT), "--resolve"],
            cwd=REPO_ROOT,
            capture_output=True,
            text=True,
            check=False,
        )
        self.assertEqual(result.returncode, 0, msg=result.stderr)
        outputs = dict(
            line.split("=", 1)
            for line in result.stdout.splitlines()
            if "=" in line
        )
        self.assertEqual(outputs.get("version"), self.filament_version)
        sha256 = outputs.get("sha256", "")
        self.assertRegex(sha256, r"^[0-9a-f]{64}$")
        cache_key = outputs.get("cache_key", "")
        self.assertTrue(
            cache_key.startswith(f"filament-matc-linux-v2-{self.filament_version}-{sha256[:8]}-glibc-"),
            f"Unexpected cache_key format: {cache_key!r}",
        )

    def test_install_extracts_only_matc_and_excludes_unused_sdk_files(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            archive_path, digest = self._build_synthetic_release_archive(root)
            manifest = root / "filament_matc.sha256"
            manifest.write_text(f"{digest}  {archive_path.name}\n", encoding="utf-8")

            stub_bin = root / "bin"
            self._create_stub_curl(stub_bin, archive_path)
            install_dir = root / "install"

            env = os.environ.copy()
            env["PATH"] = f"{stub_bin}{os.pathsep}{env.get('PATH', '')}"
            env["FILAMENT_INSTALL_DIR"] = str(install_dir)
            env["MANIFEST_FILE"] = str(manifest)
            env["VERSIONS_TOML"] = str(VERSIONS_TOML)

            result = subprocess.run(
                [str(SETUP_MATC_SCRIPT)],
                cwd=REPO_ROOT,
                env=env,
                capture_output=True,
                text=True,
                check=False,
            )
            self.assertEqual(result.returncode, 0, msg=result.stderr)

            matc_bin = install_dir / "filament" / "bin" / "matc"
            self.assertTrue(matc_bin.is_file(), "Expected filament/bin/matc to be extracted")
            self.assertTrue(os.access(matc_bin, os.X_OK), "Expected filament/bin/matc to be executable")
            self.assertEqual(
                (install_dir / ".filament-version").read_text(encoding="utf-8").strip(),
                self.filament_version,
            )

            extracted_files = sorted(
                p.relative_to(install_dir).as_posix()
                for p in install_dir.rglob("*")
                if p.is_file()
            )
            self.assertEqual(
                extracted_files,
                [".filament-version", "filament/bin/matc"],
                f"Expected only matc and stamp file in slim install dir, found: {extracted_files}",
            )

    def test_install_rejects_sha256_mismatch(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            archive_path, _ = self._build_synthetic_release_archive(root)
            manifest = root / "filament_matc.sha256"
            manifest.write_text(f"{'0' * 64}  {archive_path.name}\n", encoding="utf-8")

            stub_bin = root / "bin"
            self._create_stub_curl(stub_bin, archive_path)
            install_dir = root / "install"

            env = os.environ.copy()
            env["PATH"] = f"{stub_bin}{os.pathsep}{env.get('PATH', '')}"
            env["FILAMENT_INSTALL_DIR"] = str(install_dir)
            env["MANIFEST_FILE"] = str(manifest)
            env["VERSIONS_TOML"] = str(VERSIONS_TOML)

            result = subprocess.run(
                [str(SETUP_MATC_SCRIPT)],
                cwd=REPO_ROOT,
                env=env,
                capture_output=True,
                text=True,
                check=False,
            )
            self.assertNotEqual(result.returncode, 0)
            self.assertFalse((install_dir / "filament" / "bin" / "matc").exists())


if __name__ == "__main__":
    unittest.main()
