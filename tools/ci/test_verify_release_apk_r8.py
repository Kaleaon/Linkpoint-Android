#!/usr/bin/env python3
"""Unit tests for tools/ci/verify_release_apk_r8.py."""

from __future__ import annotations

import os
import stat
import subprocess
import sys
import tempfile
import unittest
import zipfile
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import verify_release_apk_r8 as verifier  # noqa: E402

SAMPLE_MANIFEST = """<?xml version="1.0" encoding="utf-8"?>
<manifest xmlns:android="http://schemas.android.com/apk/res/android" package="app.linkpoint.viewer">
  <application android:name="app.linkpoint.viewer.LinkpointApp">
    <service android:name="com.google.mlkit.common.internal.MlKitComponentDiscoveryService">
      <meta-data
          android:name="com.google.firebase.components:com.google.mlkit.common.internal.CommonComponentRegistrar"
          android:value="com.google.firebase.components.ComponentRegistrar" />
      <meta-data
          android:name="com.google.firebase.components:com.google.mlkit.nl.languageid.internal.LanguageIdRegistrar"
          android:value="com.google.firebase.components.ComponentRegistrar" />
    </service>
  </application>
</manifest>
"""

SAMPLE_MAPPING = """# compiler: R8
# compiler_version: 8.9.0
app.linkpoint.viewer.LinkpointApp -> app.linkpoint.viewer.LinkpointApp:
    1:1:void <init>() -> <init>
app.linkpoint.core.SomeInternalClass -> a.b.c:
    1:10:void run() -> a
"""

SAMPLE_CONFIGURATION = """# Merged R8 configuration
-keep class * extends androidx.room.RoomDatabase { <init>(...); }
-keep class **_Impl { <init>(...); }
-keep class * implements com.google.firebase.components.ComponentRegistrar { <init>(...); }
-keep class com.google.mlkit.common.internal.** { *; }
"""


def _dexdump_class_block(dotted_name: str, include_noarg_init: bool = True) -> str:
    descriptor = "L" + dotted_name.replace(".", "/") + ";"
    init_block = (
        "    #0              : (in " + descriptor + ")\n"
        "      name          : '<init>'\n"
        "      type          : '()V'\n"
        if include_noarg_init
        else "    #0              : (in " + descriptor + ")\n"
        "      name          : '<init>'\n"
        "      type          : '(Ljava/lang/String;)V'\n"
    )
    return (
        "Class #0            -\n"
        f"  Class descriptor  : '{descriptor}'\n"
        "  Direct methods    -\n"
        f"{init_block}"
    )


def _create_fake_apk(path: Path, dex_files: tuple[str, ...] = ("classes.dex",)) -> Path:
    with zipfile.ZipFile(path, "w") as zf:
        for name in dex_files:
            zf.writestr(name, b"dex\n035\x00")
    return path


def _create_fake_dexdump(directory: Path) -> Path:
    binary = directory / "dexdump"
    binary.write_text("#!/bin/sh\nexit 0\n", encoding="utf-8")
    os.chmod(binary, binary.stat().st_mode | stat.S_IXUSR)
    return binary


class VerifyReleaseApkR8Test(unittest.TestCase):
    def _build_valid_fixture(self) -> tuple[Path, Path, Path, Path, Path, str]:
        tmpdir = Path(self.enterContext(tempfile.TemporaryDirectory()))
        apk = _create_fake_apk(tmpdir / "app-release.apk")
        mapping = tmpdir / "mapping.txt"
        mapping.write_text(SAMPLE_MAPPING, encoding="utf-8")
        config = tmpdir / "configuration.txt"
        config.write_text(SAMPLE_CONFIGURATION, encoding="utf-8")
        manifest = tmpdir / "AndroidManifest.xml"
        manifest.write_text(SAMPLE_MANIFEST, encoding="utf-8")
        dexdump = _create_fake_dexdump(tmpdir)

        all_classes = (
            "com.google.mlkit.common.internal.CommonComponentRegistrar",
            "com.google.mlkit.nl.languageid.internal.LanguageIdRegistrar",
            *verifier.REQUIRED_STARTUP_CLASSES,
        )
        dexdump_out = "\n".join(_dexdump_class_block(c) for c in all_classes)
        return apk, mapping, config, manifest, dexdump, dexdump_out

    def test_passes_with_valid_mapping_configuration_and_startup_classes(self) -> None:
        apk, mapping, config, manifest, dexdump, dexdump_out = self._build_valid_fixture()
        result = verifier.verify_release_apk_r8(
            apk,
            mapping_path=mapping,
            configuration_path=config,
            manifest_path=manifest,
            dexdump_override=dexdump,
            dexdump_runner=lambda _bin, _dex: subprocess.CompletedProcess(
                args=[], returncode=0, stdout=dexdump_out, stderr=""
            ),
        )
        self.assertTrue(result.ok, msg=result.errors)
        self.assertEqual(result.mapping_class_count, 2)
        self.assertEqual(len(result.manifest_registrars), 2)
        self.assertEqual(len(result.verified_classes), 7)

    def test_fails_when_mapping_is_missing_empty_or_placeholder(self) -> None:
        apk, mapping, config, manifest, dexdump, dexdump_out = self._build_valid_fixture()
        runner = lambda _bin, _dex: subprocess.CompletedProcess(
            args=[], returncode=0, stdout=dexdump_out, stderr=""
        )

        # Missing
        mapping.unlink()
        res_missing = verifier.verify_release_apk_r8(
            apk,
            mapping_path=mapping,
            configuration_path=config,
            manifest_path=manifest,
            dexdump_override=dexdump,
            dexdump_runner=runner,
        )
        self.assertFalse(res_missing.ok)
        self.assertTrue(any("missing" in err for err in res_missing.errors))

        # Empty
        mapping.write_text("", encoding="utf-8")
        res_empty = verifier.verify_release_apk_r8(
            apk,
            mapping_path=mapping,
            configuration_path=config,
            manifest_path=manifest,
            dexdump_override=dexdump,
            dexdump_runner=runner,
        )
        self.assertFalse(res_empty.ok)
        self.assertTrue(any("empty" in err for err in res_empty.errors))

        # Placeholder unminified notice
        mapping.write_text(
            "No R8 mapping: this release build is not minified.\n", encoding="utf-8"
        )
        res_placeholder = verifier.verify_release_apk_r8(
            apk,
            mapping_path=mapping,
            configuration_path=config,
            manifest_path=manifest,
            dexdump_override=dexdump,
            dexdump_runner=runner,
        )
        self.assertFalse(res_placeholder.ok)
        self.assertTrue(any("placeholder" in err for err in res_placeholder.errors))

    def test_fails_when_component_registrar_constructor_is_stripped(self) -> None:
        apk, mapping, config, manifest, dexdump, _ = self._build_valid_fixture()
        dexdump_out = "\n".join(
            [
                _dexdump_class_block(
                    "com.google.mlkit.common.internal.CommonComponentRegistrar",
                    include_noarg_init=False,
                ),
                _dexdump_class_block(
                    "com.google.mlkit.nl.languageid.internal.LanguageIdRegistrar"
                ),
                *(_dexdump_class_block(c) for c in verifier.REQUIRED_STARTUP_CLASSES),
            ]
        )
        result = verifier.verify_release_apk_r8(
            apk,
            mapping_path=mapping,
            configuration_path=config,
            manifest_path=manifest,
            dexdump_override=dexdump,
            dexdump_runner=lambda _bin, _dex: subprocess.CompletedProcess(
                args=[], returncode=0, stdout=dexdump_out, stderr=""
            ),
        )
        self.assertFalse(result.ok)
        self.assertTrue(
            any(
                "stripped no-arg constructor" in err
                and "CommonComponentRegistrar" in err
                for err in result.errors
            ),
            msg=result.errors,
        )

    def test_fails_when_work_database_impl_is_missing_from_dex(self) -> None:
        apk, mapping, config, manifest, dexdump, _ = self._build_valid_fixture()
        classes_without_work_db = [
            "com.google.mlkit.common.internal.CommonComponentRegistrar",
            "com.google.mlkit.nl.languageid.internal.LanguageIdRegistrar",
            *(
                c
                for c in verifier.REQUIRED_STARTUP_CLASSES
                if c != "androidx.work.impl.WorkDatabase_Impl"
            ),
        ]
        dexdump_out = "\n".join(_dexdump_class_block(c) for c in classes_without_work_db)
        result = verifier.verify_release_apk_r8(
            apk,
            mapping_path=mapping,
            configuration_path=config,
            manifest_path=manifest,
            dexdump_override=dexdump,
            dexdump_runner=lambda _bin, _dex: subprocess.CompletedProcess(
                args=[], returncode=0, stdout=dexdump_out, stderr=""
            ),
        )
        self.assertFalse(result.ok)
        self.assertTrue(
            any("WorkDatabase_Impl" in err for err in result.errors),
            msg=result.errors,
        )

    def test_fails_when_configuration_misses_component_registrar_rule(self) -> None:
        apk, mapping, config, manifest, dexdump, dexdump_out = self._build_valid_fixture()
        config.write_text("-keep class **_Impl { <init>(...); }\n", encoding="utf-8")
        result = verifier.verify_release_apk_r8(
            apk,
            mapping_path=mapping,
            configuration_path=config,
            manifest_path=manifest,
            dexdump_override=dexdump,
            dexdump_runner=lambda _bin, _dex: subprocess.CompletedProcess(
                args=[], returncode=0, stdout=dexdump_out, stderr=""
            ),
        )
        self.assertFalse(result.ok)
        self.assertTrue(
            any("ComponentRegistrar" in err for err in result.errors),
            msg=result.errors,
        )


if __name__ == "__main__":
    unittest.main()
