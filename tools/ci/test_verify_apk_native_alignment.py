#!/usr/bin/env python3
"""Unit tests for tools/ci/verify_apk_native_alignment.py."""

from __future__ import annotations

import os
import stat
import struct
import subprocess
import sys
import tempfile
import unittest
import zipfile
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import verify_apk_native_alignment as verifier  # noqa: E402


def build_minimal_elf64(load_alignments: list[int], endian: str = "<") -> bytes:
    """Construct a minimal ELF64 binary with PT_LOAD program headers using given p_align values."""
    e_ident = bytearray(16)
    e_ident[0:4] = b"\x7fELF"
    e_ident[4] = verifier.ELFCLASS64
    e_ident[5] = verifier.ELFDATA2LSB if endian == "<" else verifier.ELFDATA2MSB
    e_ident[6] = 1  # EV_CURRENT

    e_ehsize = 64
    e_phentsize = 56
    e_phnum = len(load_alignments)
    e_phoff = e_ehsize if e_phnum > 0 else 0

    ehdr_rest = struct.pack(
        f"{endian}HHIQQQIHHHHHH",
        3,  # e_type = ET_DYN
        183,  # e_machine = EM_AARCH64
        1,  # e_version
        0,  # e_entry
        e_phoff,
        0,  # e_shoff
        0,  # e_flags
        e_ehsize,
        e_phentsize,
        e_phnum,
        0,  # e_shentsize
        0,  # e_shnum
        0,  # e_shstrndx
    )

    phdrs = bytearray()
    for p_align in load_alignments:
        phdrs.extend(
            struct.pack(
                f"{endian}IIQQQQQQ",
                verifier.PT_LOAD,  # p_type
                5,  # p_flags (PF_R | PF_X)
                0,  # p_offset
                0,  # p_vaddr
                0,  # p_paddr
                0x100,  # p_filesz
                0x100,  # p_memsz
                p_align,
            )
        )

    return bytes(e_ident) + ehdr_rest + bytes(phdrs)


def build_minimal_elf32() -> bytes:
    """Construct a minimal 32-bit ELF header placeholder for armeabi-v7a."""
    header = bytearray(52)
    header[0:4] = b"\x7fELF"
    header[4] = 1  # ELFCLASS32
    header[5] = 1  # ELFDATA2LSB
    header[6] = 1  # EV_CURRENT
    return bytes(header)


def create_apk(dest: Path, entries: dict[str, bytes]) -> Path:
    """Write a synthetic APK zip archive with uncompressed .so entries."""
    with zipfile.ZipFile(dest, "w", compression=zipfile.ZIP_STORED) as zf:
        zf.writestr("AndroidManifest.xml", b"manifest")
        for name, payload in entries.items():
            zf.writestr(name, payload)
    return dest


def create_stub_executable(dest: Path, exit_code: int = 0, stderr: str = "") -> Path:
    """Create a tiny executable script for CLI zipalign testing."""
    script = "#!/usr/bin/env sh\n"
    if stderr:
        script += f'echo "{stderr}" >&2\n'
    script += f"exit {exit_code}\n"
    dest.write_text(script, encoding="utf-8")
    dest.chmod(dest.stat().st_mode | stat.S_IXUSR | stat.S_IXGRP | stat.S_IXOTH)
    return dest


class VerifyApkNativeAlignmentTest(unittest.TestCase):
    def _make_passing_runner(self) -> tuple[list[list[str]], object]:
        calls: list[list[str]] = []

        def fake_runner(cmd: list[str], **_kwargs: object) -> subprocess.CompletedProcess[str]:
            calls.append(cmd)
            return subprocess.CompletedProcess(cmd, 0, stdout="Verification succesful\n", stderr="")

        return calls, fake_runner

    def test_passing_release_apk_with_16kb_and_64kb_segments(self) -> None:
        tmpdir = Path(self.enterContext(tempfile.TemporaryDirectory()))
        apk = create_apk(
            tmpdir / "app-release.apk",
            {
                "lib/arm64-v8a/liblinkpoint_texcomp.so": build_minimal_elf64([0x4000, 0x4000]),
                "lib/arm64-v8a/libfilament-jni.so": build_minimal_elf64([0x10000]),
                "lib/armeabi-v7a/liblinkpoint_texcomp.so": build_minimal_elf32(),
                "lib/armeabi-v7a/libfilament-jni.so": build_minimal_elf32(),
                **{
                    f"assets/materials/{source.stem}.filamat": b"bundled"
                    for source in verifier.FILAMENT_MATERIAL_SOURCE_DIR.glob("*.mat")
                },
            },
        )
        fake_zipalign = create_stub_executable(tmpdir / "zipalign")
        calls, fake_runner = self._make_passing_runner()

        result = verifier.verify_apk(
            apk,
            expected_abis=("arm64-v8a", "armeabi-v7a"),
            zipalign_override=fake_zipalign,
            runner=fake_runner,  # type: ignore[arg-type]
        )

        self.assertTrue(result.ok, msg=f"Unexpected errors: {result.errors}")
        self.assertEqual(result.abis_found, ("arm64-v8a", "armeabi-v7a"))
        self.assertEqual(result.checked_64bit_libs, 2)
        self.assertEqual(calls, [[str(fake_zipalign), "-c", "-P", "16", "4", str(apk)]])

    def test_fails_on_unexpected_abi_directory(self) -> None:
        tmpdir = Path(self.enterContext(tempfile.TemporaryDirectory()))
        apk = create_apk(
            tmpdir / "app-release.apk",
            {
                "lib/arm64-v8a/libfoo.so": build_minimal_elf64([0x4000]),
                "lib/armeabi-v7a/libfoo.so": build_minimal_elf32(),
                "lib/x86_64/libfoo.so": build_minimal_elf64([0x4000]),
            },
        )
        fake_zipalign = create_stub_executable(tmpdir / "zipalign")
        _, fake_runner = self._make_passing_runner()

        result = verifier.verify_apk(
            apk,
            expected_abis=("arm64-v8a", "armeabi-v7a"),
            zipalign_override=fake_zipalign,
            runner=fake_runner,  # type: ignore[arg-type]
        )

        self.assertFalse(result.ok)
        self.assertTrue(
            any("Unexpected ABI directory(ies) in lib/: x86_64" in err for err in result.errors),
            msg=result.errors,
        )

    def test_fails_on_missing_expected_abi(self) -> None:
        tmpdir = Path(self.enterContext(tempfile.TemporaryDirectory()))
        apk = create_apk(
            tmpdir / "app-release.apk",
            {
                "lib/arm64-v8a/libfoo.so": build_minimal_elf64([0x4000]),
            },
        )
        fake_zipalign = create_stub_executable(tmpdir / "zipalign")
        _, fake_runner = self._make_passing_runner()

        result = verifier.verify_apk(
            apk,
            expected_abis=("arm64-v8a", "armeabi-v7a"),
            zipalign_override=fake_zipalign,
            runner=fake_runner,  # type: ignore[arg-type]
        )

        self.assertFalse(result.ok)
        self.assertTrue(
            any("Missing expected ABI directory(ies) in lib/: armeabi-v7a" in err for err in result.errors),
            msg=result.errors,
        )

    def test_fails_on_abi_library_parity_mismatch(self) -> None:
        tmpdir = Path(self.enterContext(tempfile.TemporaryDirectory()))
        apk = create_apk(
            tmpdir / "app-release.apk",
            {
                "lib/arm64-v8a/libfoo.so": build_minimal_elf64([0x4000]),
                "lib/arm64-v8a/libbar.so": build_minimal_elf64([0x4000]),
                "lib/armeabi-v7a/libfoo.so": build_minimal_elf32(),
            },
        )
        fake_zipalign = create_stub_executable(tmpdir / "zipalign")
        _, fake_runner = self._make_passing_runner()

        result = verifier.verify_apk(
            apk,
            expected_abis=("arm64-v8a", "armeabi-v7a"),
            zipalign_override=fake_zipalign,
            runner=fake_runner,  # type: ignore[arg-type]
        )

        self.assertFalse(result.ok)
        self.assertTrue(
            any("ABI parity mismatch in lib/armeabi-v7a/" in err and "libbar.so" in err for err in result.errors),
            msg=result.errors,
        )

    def test_fails_on_4kb_aligned_arm64_pt_load_segment(self) -> None:
        tmpdir = Path(self.enterContext(tempfile.TemporaryDirectory()))
        apk = create_apk(
            tmpdir / "app-release.apk",
            {
                "lib/arm64-v8a/libbad.so": build_minimal_elf64([0x4000, 0x1000]),
                "lib/armeabi-v7a/libbad.so": build_minimal_elf32(),
            },
        )
        fake_zipalign = create_stub_executable(tmpdir / "zipalign")
        _, fake_runner = self._make_passing_runner()

        result = verifier.verify_apk(
            apk,
            expected_abis=("arm64-v8a", "armeabi-v7a"),
            zipalign_override=fake_zipalign,
            runner=fake_runner,  # type: ignore[arg-type]
        )

        self.assertFalse(result.ok)
        self.assertTrue(
            any("lib/arm64-v8a/libbad.so" in err and "p_align=0x1000" in err for err in result.errors),
            msg=result.errors,
        )

    def test_fails_on_4kb_aligned_x86_64_pt_load_segment(self) -> None:
        tmpdir = Path(self.enterContext(tempfile.TemporaryDirectory()))
        apk = create_apk(
            tmpdir / "app-debug.apk",
            {
                "lib/arm64-v8a/libfoo.so": build_minimal_elf64([0x4000]),
                "lib/x86_64/libfoo.so": build_minimal_elf64([0x1000]),
            },
        )
        fake_zipalign = create_stub_executable(tmpdir / "zipalign")
        _, fake_runner = self._make_passing_runner()

        result = verifier.verify_apk(
            apk,
            expected_abis=("arm64-v8a", "x86_64"),
            zipalign_override=fake_zipalign,
            runner=fake_runner,  # type: ignore[arg-type]
        )

        self.assertFalse(result.ok)
        self.assertTrue(
            any("lib/x86_64/libfoo.so" in err and "p_align=0x1000" in err for err in result.errors),
            msg=result.errors,
        )

    def test_fails_on_non_elf64_binary_in_arm64_dir(self) -> None:
        tmpdir = Path(self.enterContext(tempfile.TemporaryDirectory()))
        apk = create_apk(
            tmpdir / "app-release.apk",
            {
                "lib/arm64-v8a/libbroken.so": build_minimal_elf32() + b"\x00" * 32,
                "lib/armeabi-v7a/libbroken.so": build_minimal_elf32(),
            },
        )
        fake_zipalign = create_stub_executable(tmpdir / "zipalign")
        _, fake_runner = self._make_passing_runner()

        result = verifier.verify_apk(
            apk,
            expected_abis=("arm64-v8a", "armeabi-v7a"),
            zipalign_override=fake_zipalign,
            runner=fake_runner,  # type: ignore[arg-type]
        )

        self.assertFalse(result.ok)
        self.assertTrue(
            any("expected ELF64" in err for err in result.errors),
            msg=result.errors,
        )

    def test_fails_when_zipalign_exits_nonzero(self) -> None:
        tmpdir = Path(self.enterContext(tempfile.TemporaryDirectory()))
        apk = create_apk(
            tmpdir / "app-release.apk",
            {
                "lib/arm64-v8a/libfoo.so": build_minimal_elf64([0x4000]),
                "lib/armeabi-v7a/libfoo.so": build_minimal_elf32(),
            },
        )
        fake_zipalign = create_stub_executable(tmpdir / "zipalign")

        def failing_runner(cmd: list[str], **_kwargs: object) -> subprocess.CompletedProcess[str]:
            return subprocess.CompletedProcess(cmd, 1, stdout="", stderr="Verification FAILED")

        result = verifier.verify_apk(
            apk,
            expected_abis=("arm64-v8a", "armeabi-v7a"),
            zipalign_override=fake_zipalign,
            runner=failing_runner,  # type: ignore[arg-type]
        )

        self.assertFalse(result.ok)
        self.assertTrue(
            any("zipalign -c -P 16 4 failed with exit code 1" in err for err in result.errors),
            msg=result.errors,
        )

    def test_resolve_zipalign_prefers_build_tools_37_0_0(self) -> None:
        tmpdir = Path(self.enterContext(tempfile.TemporaryDirectory()))
        bt35 = tmpdir / "build-tools" / "35.0.0"
        bt37 = tmpdir / "build-tools" / "37.0.0"
        bt35.mkdir(parents=True)
        bt37.mkdir(parents=True)
        create_stub_executable(bt35 / "zipalign")
        z37 = create_stub_executable(bt37 / "zipalign")

        resolved = verifier.resolve_zipalign(sdk_dir=tmpdir, env={})
        self.assertEqual(resolved, z37)

    def test_cli_main_exit_codes(self) -> None:
        tmpdir = Path(self.enterContext(tempfile.TemporaryDirectory()))
        apk = create_apk(
            tmpdir / "app-release.apk",
            {
                "lib/arm64-v8a/libfoo.so": build_minimal_elf64([0x4000]),
                "lib/armeabi-v7a/libfoo.so": build_minimal_elf32(),
            },
        )
        ok_zipalign = create_stub_executable(tmpdir / "zipalign-ok", exit_code=0)
        bad_zipalign = create_stub_executable(tmpdir / "zipalign-bad", exit_code=1, stderr="misaligned")

        self.assertEqual(
            verifier.main(["--zipalign", str(ok_zipalign), str(apk)]),
            0,
        )
        self.assertEqual(
            verifier.main(["--zipalign", str(bad_zipalign), str(apk)]),
            1,
        )

    def test_default_max_apk_bytes_matches_210_mib_ceiling(self) -> None:
        self.assertEqual(verifier.DEFAULT_MAX_APK_BYTES, 220_200_960)

    def test_passes_when_apk_size_is_under_and_at_max_apk_bytes(self) -> None:
        tmpdir = Path(self.enterContext(tempfile.TemporaryDirectory()))
        apk = create_apk(
            tmpdir / "app-release.apk",
            {
                "lib/arm64-v8a/libfoo.so": build_minimal_elf64([0x4000]),
                "lib/armeabi-v7a/libfoo.so": build_minimal_elf32(),
            },
        )
        apk_size = apk.stat().st_size
        fake_zipalign = create_stub_executable(tmpdir / "zipalign")
        _, fake_runner = self._make_passing_runner()

        for limit in (apk_size, apk_size + 1024, verifier.DEFAULT_MAX_APK_BYTES):
            with self.subTest(max_apk_bytes=limit):
                result = verifier.verify_apk(
                    apk,
                    expected_abis=("arm64-v8a", "armeabi-v7a"),
                    zipalign_override=fake_zipalign,
                    runner=fake_runner,  # type: ignore[arg-type]
                    max_apk_bytes=limit,
                )
                self.assertTrue(result.ok, msg=f"Unexpected errors: {result.errors}")
                self.assertEqual(result.apk_size_bytes, apk_size)

        self.assertEqual(
            verifier.main(["--zipalign", str(fake_zipalign), "--max-apk-bytes", str(apk_size), str(apk)]),
            0,
        )

    def test_fails_when_apk_size_exceeds_max_apk_bytes(self) -> None:
        tmpdir = Path(self.enterContext(tempfile.TemporaryDirectory()))
        apk = create_apk(
            tmpdir / "app-release.apk",
            {
                "lib/arm64-v8a/libfoo.so": build_minimal_elf64([0x4000]),
                "lib/armeabi-v7a/libfoo.so": build_minimal_elf32(),
            },
        )
        apk_size = apk.stat().st_size
        limit = apk_size - 1
        fake_zipalign = create_stub_executable(tmpdir / "zipalign")
        _, fake_runner = self._make_passing_runner()

        result = verifier.verify_apk(
            apk,
            expected_abis=("arm64-v8a", "armeabi-v7a"),
            zipalign_override=fake_zipalign,
            runner=fake_runner,  # type: ignore[arg-type]
            max_apk_bytes=limit,
        )

        self.assertFalse(result.ok)
        self.assertEqual(result.apk_size_bytes, apk_size)
        self.assertTrue(
            any("exceeds budget" in err and f"{apk_size:,} bytes" in err for err in result.errors),
            msg=result.errors,
        )
        self.assertEqual(
            verifier.main(["--zipalign", str(fake_zipalign), "--max-apk-bytes", str(limit), str(apk)]),
            1,
        )

    def test_rejects_empty_apk(self) -> None:
        tmpdir = Path(self.enterContext(tempfile.TemporaryDirectory()))
        empty_apk = tmpdir / "empty.apk"
        empty_apk.write_bytes(b"")
        fake_zipalign = create_stub_executable(tmpdir / "zipalign")
        _, fake_runner = self._make_passing_runner()

        result = verifier.verify_apk(
            empty_apk,
            expected_abis=("arm64-v8a", "armeabi-v7a"),
            zipalign_override=fake_zipalign,
            runner=fake_runner,  # type: ignore[arg-type]
            max_apk_bytes=220200960,
        )

        self.assertFalse(result.ok)
        self.assertEqual(result.apk_size_bytes, 0)
        self.assertTrue(
            any("empty (0 bytes)" in err for err in result.errors),
            msg=result.errors,
        )
        self.assertEqual(
            verifier.main(["--zipalign", str(fake_zipalign), "--max-apk-bytes", "220200960", str(empty_apk)]),
            1,
        )

    def test_rejects_invalid_max_apk_bytes(self) -> None:
        tmpdir = Path(self.enterContext(tempfile.TemporaryDirectory()))
        apk = create_apk(
            tmpdir / "app-release.apk",
            {
                "lib/arm64-v8a/libfoo.so": build_minimal_elf64([0x4000]),
                "lib/armeabi-v7a/libfoo.so": build_minimal_elf32(),
            },
        )
        fake_zipalign = create_stub_executable(tmpdir / "zipalign")
        _, fake_runner = self._make_passing_runner()

        for invalid_value in (0, -1, -220200960):
            with self.assertRaises(ValueError):
                verifier.verify_apk(
                    apk,
                    expected_abis=("arm64-v8a", "armeabi-v7a"),
                    zipalign_override=fake_zipalign,
                    runner=fake_runner,  # type: ignore[arg-type]
                    max_apk_bytes=invalid_value,
                )
            self.assertEqual(
                verifier.main(
                    ["--zipalign", str(fake_zipalign), "--max-apk-bytes", str(invalid_value), str(apk)]
                ),
                2,
            )

    def test_allow_no_native_libs_passes_for_pure_jvm_apk(self) -> None:
        tmpdir = Path(self.enterContext(tempfile.TemporaryDirectory()))
        apk = create_apk(tmpdir / "wear-release.apk", {"classes.dex": b"dex\n035\x00" + b"\x00" * 64})
        apk_size = apk.stat().st_size
        fake_zipalign = create_stub_executable(tmpdir / "zipalign")
        calls, fake_runner = self._make_passing_runner()

        result = verifier.verify_apk(
            apk,
            zipalign_override=fake_zipalign,
            runner=fake_runner,  # type: ignore[arg-type]
            max_apk_bytes=apk_size,
            allow_no_native_libs=True,
        )

        self.assertTrue(result.ok, msg=f"Unexpected errors: {result.errors}")
        self.assertEqual(result.abis_found, ())
        self.assertEqual(result.libs_per_abi, {})
        self.assertEqual(result.checked_64bit_libs, 0)
        self.assertEqual(result.apk_size_bytes, apk_size)
        self.assertEqual(calls, [[str(fake_zipalign), "-c", "-P", "16", "4", str(apk)]])
        self.assertEqual(
            verifier.main(
                [
                    "--zipalign",
                    str(fake_zipalign),
                    "--allow-no-native-libs",
                    "--max-apk-bytes",
                    str(apk_size),
                    str(apk),
                ]
            ),
            0,
        )

    def test_allow_no_native_libs_fails_when_size_exceeds_max_apk_bytes(self) -> None:
        tmpdir = Path(self.enterContext(tempfile.TemporaryDirectory()))
        apk = create_apk(tmpdir / "wear-release.apk", {"classes.dex": b"dex\n035\x00" + b"\x00" * 64})
        apk_size = apk.stat().st_size
        limit = apk_size - 1
        fake_zipalign = create_stub_executable(tmpdir / "zipalign")
        _, fake_runner = self._make_passing_runner()

        result = verifier.verify_apk(
            apk,
            zipalign_override=fake_zipalign,
            runner=fake_runner,  # type: ignore[arg-type]
            max_apk_bytes=limit,
            allow_no_native_libs=True,
        )

        self.assertFalse(result.ok)
        self.assertTrue(
            any("exceeds budget" in err for err in result.errors),
            msg=result.errors,
        )
        self.assertEqual(
            verifier.main(
                [
                    "--zipalign",
                    str(fake_zipalign),
                    "--allow-no-native-libs",
                    "--max-apk-bytes",
                    str(limit),
                    str(apk),
                ]
            ),
            1,
        )

    def test_allow_no_native_libs_rejects_accidental_native_so(self) -> None:
        tmpdir = Path(self.enterContext(tempfile.TemporaryDirectory()))
        apk = create_apk(
            tmpdir / "wear-release.apk",
            {
                "classes.dex": b"dex\n035\x00",
                "lib/arm64-v8a/libaccidental.so": build_minimal_elf64([0x4000]),
            },
        )
        fake_zipalign = create_stub_executable(tmpdir / "zipalign")
        _, fake_runner = self._make_passing_runner()

        result = verifier.verify_apk(
            apk,
            zipalign_override=fake_zipalign,
            runner=fake_runner,  # type: ignore[arg-type]
            allow_no_native_libs=True,
        )

        self.assertFalse(result.ok)
        self.assertTrue(
            any(
                "Unexpected ABI directory(ies) in lib/: arm64-v8a (expected only: none)" in err
                for err in result.errors
            ),
            msg=result.errors,
        )
        self.assertEqual(
            verifier.main(["--zipalign", str(fake_zipalign), "--allow-no-native-libs", str(apk)]),
            1,
        )

    def test_allow_no_native_libs_still_enforces_zipalign(self) -> None:
        tmpdir = Path(self.enterContext(tempfile.TemporaryDirectory()))
        apk = create_apk(tmpdir / "wear-release.apk", {"classes.dex": b"dex\n035\x00"})
        bad_zipalign = create_stub_executable(tmpdir / "zipalign-bad", exit_code=1, stderr="misaligned")

        self.assertEqual(
            verifier.main(["--zipalign", str(bad_zipalign), "--allow-no-native-libs", str(apk)]),
            1,
        )

    def test_filament_apk_rejects_missing_empty_and_duplicate_material_bundles(self) -> None:
        tmpdir = Path(self.enterContext(tempfile.TemporaryDirectory()))
        material_sources = sorted(verifier.FILAMENT_MATERIAL_SOURCE_DIR.glob("*.mat"))
        self.assertGreaterEqual(len(material_sources), 3)
        missing, empty, duplicate = (
            f"assets/materials/{source.stem}.filamat" for source in material_sources[:3]
        )
        bundles = {f"assets/materials/{source.stem}.filamat": b"bundled" for source in material_sources}
        del bundles[missing]
        bundles[empty] = b""
        apk = create_apk(
            tmpdir / "app-release.apk",
            {
                "lib/arm64-v8a/libfilament-jni.so": build_minimal_elf64([0x4000]),
                "lib/armeabi-v7a/libfilament-jni.so": build_minimal_elf32(),
                **bundles,
            },
        )
        with self.assertWarnsRegex(UserWarning, "Duplicate name"):
            with zipfile.ZipFile(apk, "a") as zf:
                zf.writestr(duplicate, b"ambiguous")
        fake_zipalign = create_stub_executable(tmpdir / "zipalign")
        _, fake_runner = self._make_passing_runner()
        result = verifier.verify_apk(
            apk,
            zipalign_override=fake_zipalign,
            runner=fake_runner,  # type: ignore[arg-type]
        )
        self.assertFalse(result.ok)
        self.assertIn(f"Missing precompiled Filament material bundle: {missing}", result.errors)
        self.assertIn(f"Empty precompiled Filament material bundle: {empty}", result.errors)
        self.assertIn(f"Duplicate precompiled Filament material bundle: {duplicate}", result.errors)

    def test_fails_when_libfilamat_jni_is_packaged(self) -> None:
        tmpdir = Path(self.enterContext(tempfile.TemporaryDirectory()))
        apk = create_apk(
            tmpdir / "app-release.apk",
            {
                "lib/arm64-v8a/libfilament-jni.so": build_minimal_elf64([0x4000]),
                "lib/arm64-v8a/libfilamat-jni.so": build_minimal_elf64([0x4000]),
                "lib/armeabi-v7a/libfilament-jni.so": build_minimal_elf32(),
                "lib/armeabi-v7a/libfilamat-jni.so": build_minimal_elf32(),
            },
        )
        fake_zipalign = create_stub_executable(tmpdir / "zipalign")
        _, fake_runner = self._make_passing_runner()

        result = verifier.verify_apk(
            apk,
            expected_abis=("arm64-v8a", "armeabi-v7a"),
            zipalign_override=fake_zipalign,
            runner=fake_runner,  # type: ignore[arg-type]
        )

        self.assertFalse(result.ok)
        self.assertTrue(
            any("lib/arm64-v8a/libfilamat-jni.so" in err for err in result.errors),
            msg=result.errors,
        )
        self.assertTrue(
            any("lib/armeabi-v7a/libfilamat-jni.so" in err for err in result.errors),
            msg=result.errors,
        )
        self.assertEqual(
            verifier.main(
                [
                    "--zipalign",
                    str(fake_zipalign),
                    "--expected-abis",
                    "arm64-v8a,armeabi-v7a",
                    str(apk),
                ]
            ),
            1,
        )

    def test_fails_when_bundled_mlkit_ocr_or_language_id_libs_are_packaged(self) -> None:
        for disallowed_lib in ("libmlkit_google_ocr_pipeline.so", "liblanguage_id_l2c_jni.so"):
            with self.subTest(disallowed_lib=disallowed_lib):
                tmpdir = Path(self.enterContext(tempfile.TemporaryDirectory()))
                apk = create_apk(
                    tmpdir / "app-release.apk",
                    {
                        "lib/arm64-v8a/libfilament-jni.so": build_minimal_elf64([0x4000]),
                        f"lib/arm64-v8a/{disallowed_lib}": build_minimal_elf64([0x4000]),
                        "lib/armeabi-v7a/libfilament-jni.so": build_minimal_elf32(),
                        f"lib/armeabi-v7a/{disallowed_lib}": build_minimal_elf32(),
                    },
                )
                fake_zipalign = create_stub_executable(tmpdir / "zipalign")
                _, fake_runner = self._make_passing_runner()

                result = verifier.verify_apk(
                    apk,
                    expected_abis=("arm64-v8a", "armeabi-v7a"),
                    zipalign_override=fake_zipalign,
                    runner=fake_runner,  # type: ignore[arg-type]
                )

                self.assertFalse(result.ok)
                self.assertTrue(
                    any(f"lib/arm64-v8a/{disallowed_lib}" in err for err in result.errors),
                    msg=result.errors,
                )
                self.assertTrue(
                    any(f"lib/armeabi-v7a/{disallowed_lib}" in err for err in result.errors),
                    msg=result.errors,
                )

    def test_fails_when_mlkit_mediapipe_or_crashlytics_ndk_libs_are_packaged(self) -> None:
        disallowed_libs = (
            "libxeno_native.so",
            "libcrashlytics.so",
            "libcrashlytics-common.so",
            "libcrashlytics-handler.so",
            "libcrashlytics-trampoline.so",
        )
        for disallowed_lib in disallowed_libs:
            with self.subTest(disallowed_lib=disallowed_lib):
                tmpdir = Path(self.enterContext(tempfile.TemporaryDirectory()))
                apk = create_apk(
                    tmpdir / "app-release.apk",
                    {
                        "lib/arm64-v8a/libfilament-jni.so": build_minimal_elf64([0x4000]),
                        f"lib/arm64-v8a/{disallowed_lib}": build_minimal_elf64([0x4000]),
                        "lib/armeabi-v7a/libfilament-jni.so": build_minimal_elf32(),
                        f"lib/armeabi-v7a/{disallowed_lib}": build_minimal_elf32(),
                    },
                )
                fake_zipalign = create_stub_executable(tmpdir / "zipalign")
                _, fake_runner = self._make_passing_runner()

                result = verifier.verify_apk(
                    apk,
                    expected_abis=("arm64-v8a", "armeabi-v7a"),
                    zipalign_override=fake_zipalign,
                    runner=fake_runner,  # type: ignore[arg-type]
                )

                self.assertFalse(result.ok)
                self.assertTrue(
                    any(f"lib/arm64-v8a/{disallowed_lib}" in err for err in result.errors),
                    msg=result.errors,
                )
                self.assertTrue(
                    any(f"lib/armeabi-v7a/{disallowed_lib}" in err for err in result.errors),
                    msg=result.errors,
                )


if __name__ == "__main__":
    unittest.main()
