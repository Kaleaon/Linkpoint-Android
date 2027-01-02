#!/usr/bin/env python3
"""Unit tests for tools/opensim/live.py and tools/opensim/report_junit.py."""
import hashlib
import io
import os
import re
import sys
import tarfile
import tempfile
import unittest
import zipfile
from unittest import mock

sys.path.insert(0, os.path.dirname(__file__))
import live
import report_junit


class LiveHarnessTest(unittest.TestCase):
    def test_download_verifies_cached_file_and_deletes_corrupted_cache(self):
        with tempfile.TemporaryDirectory() as tmp:
            dest = os.path.join(tmp, "archive.zip")
            good_bytes = b"valid-opensim-archive"
            good_sha = hashlib.sha256(good_bytes).hexdigest()
            with open(dest, "wb") as f:
                f.write(good_bytes)

            self.assertEqual(live.download("https://example.invalid/a.zip", dest, expected_sha256=good_sha), dest)

            # Corrupt the cached file and verify download() deletes it, retries once, and fails closed if tampered.
            with open(dest, "wb") as f:
                f.write(b"corrupted-payload")

            def fake_curl(cmd):
                out_path = cmd[cmd.index("-o") + 1]
                with open(out_path, "wb") as f:
                    f.write(b"still-corrupted-payload")
                return 0

            with mock.patch.object(live.shutil, "which", return_value="/usr/bin/curl"), \
                 mock.patch.object(live.subprocess, "call", side_effect=fake_curl):
                with self.assertRaises(SystemExit) as ctx:
                    live.download("https://example.invalid/a.zip", dest, expected_sha256=good_sha)
            self.assertIn("SHA-256 mismatch", str(ctx.exception))
            self.assertFalse(os.path.exists(dest))

    def test_replace_ini_fails_fast_when_pattern_missing(self):
        with self.assertRaises(RuntimeError) as ctx:
            live._replace_ini("PublicPort = \"8000\"", r'PublicPort = "9000"', 'PublicPort = "9002"', "PublicPort")
        self.assertIn("PublicPort", str(ctx.exception))

    def test_configure_applies_ports_and_passes_subn_checks(self):
        with tempfile.TemporaryDirectory() as tmp:
            cache = os.path.join(tmp, "cache")
            work = os.path.join(tmp, "work")
            os.makedirs(cache)
            os.makedirs(work)
            archive = os.path.join(cache, f"opensim-{live.VERSION}.zip")
            with zipfile.ZipFile(archive, "w") as z:
                z.writestr(
                    "bin/OpenSim.ini.example",
                    '    Include-Architecture = "config-include/Standalone.ini"\n'
                    '    PublicPort = "9000"\n'
                    '    ; http_listener_port = 9000\n'
                    '  ;; ProfileServiceURL = ${Const|BaseURL}:${Const|PublicPort}\n',
                )
                z.writestr(
                    "bin/config-include/StandaloneCommon.ini.example",
                    '    Region_Welcome_Area = "DefaultRegion, DefaultHGRegion"\n'
                    '[UserProfilesService]\n'
                    '    ;; comment\n'
                    '    Enabled = false\n',
                )
            archive_sha = live.sha256_file(archive)

            with mock.patch.object(live, "DIST_SHA256", archive_sha):
                sim = live.OpenSim(work=work, cache=cache, login_port=9099, udp_port=9200, neighbour_udp=9201)
                sim.configure()

            with open(os.path.join(sim.bin, "OpenSim.ini"), encoding="utf-8") as f:
                ini = f.read()
            self.assertIn('PublicPort = "9099"', ini)
            self.assertIn("http_listener_port = 9099", ini)
            self.assertIn('ProfileServiceURL = "http://127.0.0.1:9099"', ini)

            with open(os.path.join(sim.bin, "config-include", "StandaloneCommon.ini"), encoding="utf-8") as f:
                common = f.read()
            self.assertIn('Region_Test_Isle = "DefaultRegion, DefaultHGRegion, FallbackRegion"', common)
            self.assertIn("Enabled = true", common)

            with open(os.path.join(sim.bin, "Regions", "Regions.ini"), encoding="utf-8") as f:
                regions = f.read()
            self.assertIn("InternalPort = 9200", regions)
            self.assertIn("InternalPort = 9201", regions)

    def test_stop_closes_log_file_handle(self):
        with tempfile.TemporaryDirectory() as tmp:
            sim = live.OpenSim(work=tmp, cache=tmp)
            sim._log_fp = open(sim.logfile, "w", encoding="utf-8")
            fp = sim._log_fp
            sim.stop()
            self.assertTrue(fp.closed)
            self.assertIsNone(sim._log_fp)

    def test_resolve_test_selection_and_probe_quarantine(self):
        tests, probe = live.resolve_test_selection(None, include_probes=False)
        self.assertEqual(tests, live.STABLE_LIVE_TESTS)
        self.assertFalse(probe)
        self.assertNotIn("app.linkpoint.core.MaterialIdsOpenSimLiveTest", tests)

        tests, probe = live.resolve_test_selection(None, include_probes=True)
        self.assertEqual(tests, live.STABLE_LIVE_TESTS + live.PROBE_LIVE_TESTS)
        self.assertTrue(probe)

        tests, probe = live.resolve_test_selection(["*MaterialIdsOpenSimLiveTest*"], include_probes=False)
        self.assertEqual(tests, ["*MaterialIdsOpenSimLiveTest*"])
        self.assertTrue(probe)

    def test_cli_port_overrides_and_validation(self):
        args = live.build_arg_parser().parse_args([
            "--login-port", "9050",
            "--udp-port", "9150",
            "--neighbour-udp-port", "9151",
            "--include-probes",
        ])
        self.assertEqual(args.login_port, 9050)
        self.assertEqual(args.udp_port, 9150)
        self.assertEqual(args.neighbour_udp_port, 9151)
        self.assertTrue(args.include_probes)

        with self.assertRaises(SystemExit):
            live.validate_ports(9002, 9100, 9100)

    def test_gradle_passes_no_daemon_and_jvm_only(self):
        with mock.patch.object(live.subprocess, "call", return_value=0) as mock_call:
            rc = live.gradle(":core:liveTest", "--rerun", env={"OPENSIM_LOGIN_URL": "http://127.0.0.1:9002/"})

        self.assertEqual(rc, 0)
        mock_call.assert_called_once()
        cmd = mock_call.call_args[0][0]
        kwargs = mock_call.call_args[1]
        self.assertEqual(cmd[0], os.path.join(live.ROOT, "gradlew"))
        self.assertIn("--no-daemon", cmd)
        self.assertIn("-Plinkpoint.jvmOnly=true", cmd)
        self.assertEqual(cmd[-2:], [":core:liveTest", "--rerun"])
        self.assertEqual(kwargs["cwd"], live.ROOT)
        self.assertEqual(kwargs["env"]["OPENSIM_LOGIN_URL"], "http://127.0.0.1:9002/")

    @staticmethod
    def _build_sample_oar_bytes(asset_names):
        buf = io.BytesIO()
        with tarfile.open(fileobj=buf, mode="w:gz") as t:
            for name in asset_names:
                info = tarfile.TarInfo(name=name)
                data = b"asset-payload"
                info.size = len(data)
                t.addfile(info, io.BytesIO(data))
        return buf.getvalue()

    def test_prepare_big_oar_downloads_verifies_and_indexes_without_booting_opensim(self):
        oar_bytes = self._build_sample_oar_bytes([
            "assets/bbbbbbbb-2222-3333-4444-555555555555_mesh.llmesh",
            "assets/aaaaaaaa-1111-2222-3333-444444444444_texture.jp2",
            "objects/ignore_me.xml",
        ])
        oar_sha = hashlib.sha256(oar_bytes).hexdigest()

        with tempfile.TemporaryDirectory() as tmp:
            def fake_curl(cmd):
                out_path = cmd[cmd.index("-o") + 1]
                with open(out_path, "wb") as f:
                    f.write(oar_bytes)
                return 0

            with mock.patch.object(live, "CACHE", tmp), \
                 mock.patch.object(live, "BIG_OAR", "https://example.invalid/OAR-Furniture_Vault(1X1).tgz"), \
                 mock.patch.object(live, "BIG_OAR_SHA256", oar_sha), \
                 mock.patch.object(live.shutil, "which", return_value="/usr/bin/curl"), \
                 mock.patch.object(live.subprocess, "call", side_effect=fake_curl) as mock_curl, \
                 mock.patch.object(live, "OpenSim") as mock_opensim, \
                 mock.patch.object(live, "gradle") as mock_gradle:
                rc = live.main(["--prepare-big-oar"])

            self.assertEqual(rc, 0)
            mock_curl.assert_called_once()
            mock_opensim.assert_not_called()
            mock_gradle.assert_not_called()

            oar_path = os.path.join(tmp, live.BIG_OAR_FILENAME)
            ids_path = oar_path + ".ids"
            self.assertTrue(os.path.isfile(oar_path))
            self.assertTrue(os.path.isfile(ids_path))
            with open(ids_path, encoding="utf-8") as f:
                self.assertEqual(
                    f.read().splitlines(),
                    [
                        "aaaaaaaa-1111-2222-3333-444444444444",
                        "bbbbbbbb-2222-3333-4444-555555555555",
                    ],
                )

    def test_prepare_big_oar_reuses_warm_cache_and_ids_despite_older_ids_mtime(self):
        oar_bytes = self._build_sample_oar_bytes([
            "assets/11111111-2222-3333-4444-555555555555_texture.jp2",
        ])
        oar_sha = hashlib.sha256(oar_bytes).hexdigest()

        with tempfile.TemporaryDirectory() as tmp:
            oar_path = os.path.join(tmp, live.BIG_OAR_FILENAME)
            ids_path = oar_path + ".ids"
            with open(oar_path, "wb") as f:
                f.write(oar_bytes)
            with open(ids_path, "w", encoding="utf-8") as f:
                f.write("11111111-2222-3333-4444-555555555555")
            oar_mtime = os.path.getmtime(oar_path)
            os.utime(ids_path, (oar_mtime - 120, oar_mtime - 120))

            with mock.patch.object(live, "CACHE", tmp), \
                 mock.patch.object(live, "BIG_OAR", "https://example.invalid/OAR-Furniture_Vault(1X1).tgz"), \
                 mock.patch.object(live, "BIG_OAR_SHA256", oar_sha), \
                 mock.patch.object(live.subprocess, "call") as mock_curl, \
                 mock.patch.object(live.tarfile, "open") as mock_tar_open:
                rc = live.main(["--prepare-big-oar"])

            self.assertEqual(rc, 0)
            mock_curl.assert_not_called()
            mock_tar_open.assert_not_called()
            with open(ids_path, encoding="utf-8") as f:
                self.assertEqual(f.read().strip(), "11111111-2222-3333-4444-555555555555")

    def test_oar_asset_ids_verified_vs_unverified_and_empty_sidecar(self):
        oar_bytes = self._build_sample_oar_bytes([
            "assets/99999999-2222-3333-4444-555555555555_texture.jp2",
        ])

        with tempfile.TemporaryDirectory() as tmp:
            oar_path = os.path.join(tmp, "sample.tgz")
            ids_path = oar_path + ".ids"
            with open(oar_path, "wb") as f:
                f.write(oar_bytes)
            with open(ids_path, "w", encoding="utf-8") as f:
                f.write("cached-id")
            oar_mtime = os.path.getmtime(oar_path)
            os.utime(ids_path, (oar_mtime - 60, oar_mtime - 60))

            # Verified archive trusts existing non-empty sidecar even with older mtime.
            with mock.patch.object(live.tarfile, "open") as mock_tar_open:
                self.assertEqual(live.oar_asset_ids(oar_path, verified=True), ids_path)
            mock_tar_open.assert_not_called()
            with open(ids_path, encoding="utf-8") as f:
                self.assertEqual(f.read().strip(), "cached-id")

            # Empty sidecar is regenerated even when verified=True.
            with open(ids_path, "w", encoding="utf-8") as f:
                f.write("")
            self.assertEqual(live.oar_asset_ids(oar_path, verified=True), ids_path)
            with open(ids_path, encoding="utf-8") as f:
                self.assertEqual(f.read().strip(), "99999999-2222-3333-4444-555555555555")

            # Unverified archive still regenerates when .ids mtime is older than the archive.
            with open(ids_path, "w", encoding="utf-8") as f:
                f.write("stale-id")
            os.utime(ids_path, (oar_mtime - 60, oar_mtime - 60))
            self.assertEqual(live.oar_asset_ids(oar_path, verified=False), ids_path)
            with open(ids_path, encoding="utf-8") as f:
                self.assertEqual(f.read().strip(), "99999999-2222-3333-4444-555555555555")

    def test_prepare_big_oar_regenerates_ids_after_corrupted_cache_redownload(self):
        oar_bytes = self._build_sample_oar_bytes([
            "assets/cccccccc-2222-3333-4444-555555555555_sculpt.jp2",
        ])
        oar_sha = hashlib.sha256(oar_bytes).hexdigest()

        with tempfile.TemporaryDirectory() as tmp:
            oar_path = os.path.join(tmp, live.BIG_OAR_FILENAME)
            ids_path = oar_path + ".ids"
            with open(oar_path, "wb") as f:
                f.write(b"corrupted-oar-bytes")
            with open(ids_path, "w", encoding="utf-8") as f:
                f.write("stale-corrupted-id")

            def fake_curl(cmd):
                out_path = cmd[cmd.index("-o") + 1]
                with open(out_path, "wb") as f:
                    f.write(oar_bytes)
                return 0

            with mock.patch.object(live, "CACHE", tmp), \
                 mock.patch.object(live, "BIG_OAR", "https://example.invalid/OAR-Furniture_Vault(1X1).tgz"), \
                 mock.patch.object(live, "BIG_OAR_SHA256", oar_sha), \
                 mock.patch.object(live.shutil, "which", return_value="/usr/bin/curl"), \
                 mock.patch.object(live.subprocess, "call", side_effect=fake_curl) as mock_curl:
                rc = live.main(["--prepare-big-oar"])

            self.assertEqual(rc, 0)
            mock_curl.assert_called_once()
            with open(ids_path, encoding="utf-8") as f:
                self.assertEqual(f.read().strip(), "cccccccc-2222-3333-4444-555555555555")

    def test_prefetch_big_oar_flag_runs_prefetch_without_starting_opensim_or_gradle(self):
        default_args = live.build_arg_parser().parse_args([])
        self.assertFalse(default_args.prefetch_big_oar)

        prefetch_args = live.build_arg_parser().parse_args(["--prefetch-big-oar"])
        self.assertTrue(prefetch_args.prefetch_big_oar)

        with mock.patch.object(live, "prefetch_big_oar", return_value=("/tmp/oar.tgz", "/tmp/oar.tgz.ids")) as mock_prefetch, \
             mock.patch.object(live, "need") as mock_need, \
             mock.patch.object(live, "gradle") as mock_gradle, \
             mock.patch.object(live, "OpenSim") as mock_opensim:
            live.main(["--prefetch-big-oar"])

        mock_prefetch.assert_called_once_with(cache=live.CACHE)
        mock_need.assert_not_called()
        mock_gradle.assert_not_called()
        mock_opensim.assert_not_called()

    def test_check_big_oar_source_flag_exits_early_without_checking_toolchain(self):
        default_args = live.build_arg_parser().parse_args([])
        self.assertFalse(default_args.check_big_oar_source)

        check_args = live.build_arg_parser().parse_args(["--check-big-oar-source"])
        self.assertTrue(check_args.check_big_oar_source)

        with mock.patch.object(live, "check_big_oar_source", return_value=True) as mock_check, \
             mock.patch.object(live, "need") as mock_need, \
             mock.patch.object(live, "gradle") as mock_gradle, \
             mock.patch.object(live, "OpenSim") as mock_opensim:
            rc = live.main(["--check-big-oar-source"])

        self.assertEqual(rc, 0)
        mock_check.assert_called_once_with()
        mock_need.assert_not_called()
        mock_gradle.assert_not_called()
        mock_opensim.assert_not_called()

    def test_prepare_big_oar_with_part_urls_reassembles_verifies_and_indexes(self):
        oar_bytes = self._build_sample_oar_bytes([
            "assets/dddddddd-1111-2222-3333-444444444444_mesh.llmesh",
            "assets/eeeeeeee-1111-2222-3333-444444444444_texture.jp2",
        ])
        oar_sha = hashlib.sha256(oar_bytes).hexdigest()
        split1 = len(oar_bytes) // 3
        split2 = (2 * len(oar_bytes)) // 3
        chunks = [oar_bytes[:split1], oar_bytes[split1:split2], oar_bytes[split2:]]
        part_urls = (
            "https://example.invalid/OAR-Furniture_Vault(1X1).tgz.part.aa",
            "https://example.invalid/OAR-Furniture_Vault(1X1).tgz.part.ab",
            "https://example.invalid/OAR-Furniture_Vault(1X1).tgz.part.ac",
        )
        url_to_chunk = dict(zip(part_urls, chunks))

        with tempfile.TemporaryDirectory() as tmp:
            def fake_curl(cmd):
                out_path = cmd[cmd.index("-o") + 1]
                with open(out_path, "wb") as f:
                    f.write(url_to_chunk[cmd[-1]])
                return 0

            with mock.patch.object(live, "CACHE", tmp), \
                 mock.patch.object(live, "BIG_OAR", live.DEFAULT_BIG_OAR), \
                 mock.patch.object(live, "BIG_OAR_MIRROR_URLS", ()), \
                 mock.patch.object(live, "BIG_OAR_PART_URLS", part_urls), \
                 mock.patch.object(live, "BIG_OAR_SHA256", oar_sha), \
                 mock.patch.object(live.shutil, "which", return_value="/usr/bin/curl"), \
                 mock.patch.object(live, "preflight_url_status", return_value=200), \
                 mock.patch.object(live.subprocess, "call", side_effect=fake_curl) as mock_curl, \
                 mock.patch.object(live, "OpenSim") as mock_opensim, \
                 mock.patch.object(live, "gradle") as mock_gradle:
                rc = live.main(["--prepare-big-oar"])

            self.assertEqual(rc, 0)
            self.assertEqual(mock_curl.call_count, 3)
            mock_opensim.assert_not_called()
            mock_gradle.assert_not_called()
            oar_path = os.path.join(tmp, live.BIG_OAR_FILENAME)
            ids_path = oar_path + ".ids"
            self.assertTrue(os.path.isfile(oar_path))
            self.assertTrue(os.path.isfile(ids_path))
            self.assertEqual(sorted(os.listdir(tmp)), sorted([live.BIG_OAR_FILENAME, live.BIG_OAR_FILENAME + ".ids"]))
            with open(ids_path, encoding="utf-8") as f:
                self.assertEqual(
                    f.read().splitlines(),
                    [
                        "dddddddd-1111-2222-3333-444444444444",
                        "eeeeeeee-1111-2222-3333-444444444444",
                    ],
                )

    def test_opensim_live_workflow_preflights_big_oar_before_toolchain_setup(self):
        wf_path = os.path.join(live.ROOT, ".github", "workflows", "reusable-opensim-live.yml")
        if not os.path.isfile(wf_path) and os.path.isfile(os.path.join(live.ROOT, "SYNC_MANIFEST.json")):
            self.skipTest(".github/workflows/reusable-opensim-live.yml is omitted from split tests-only exports")
        with open(wf_path, encoding="utf-8") as f:
            wf = f.read()

        restore_pos = wf.index("id: restore-big-oar")
        preflight_pos = wf.index("id: check-big-oar-source")
        jdk_pos = wf.index("- name: Set up JDK 21")
        dotnet_pos = wf.index("- name: Set up .NET 8")
        gdiplus_pos = wf.index("- name: Install libgdiplus for OpenSim")
        gradle_pos = wf.index("- name: Set up Gradle")

        self.assertLess(restore_pos, preflight_pos)
        self.assertLess(preflight_pos, jdk_pos)
        self.assertLess(preflight_pos, dotnet_pos)
        self.assertLess(preflight_pos, gdiplus_pos)
        self.assertLess(preflight_pos, gradle_pos)
        self.assertIn("python3 tools/opensim/live.py --check-big-oar-source", wf)
        self.assertEqual(wf.count("OPENSIM_BIG_OAR_PART_URLS: ${{ vars.OPENSIM_BIG_OAR_PART_URLS }}"), 3)


class ReportJunitTest(unittest.TestCase):
    def test_defaults_results_dir_to_live_test_reports(self):
        with mock.patch.object(report_junit._shared, "main", return_value=0) as mock_shared_main:
            rc = report_junit.main([])

        self.assertEqual(rc, 0)
        shared_argv = mock_shared_main.call_args[0][0]
        idx = shared_argv.index("--results-dir")
        self.assertEqual(shared_argv[idx + 1], "core/build/test-results/liveTest")
        lat_idx = shared_argv.index("--latency-dir")
        self.assertEqual(shared_argv[lat_idx + 1], "core/build/reports/live-latency")

    def test_forwards_check_instrumentation_root_to_shared_reporter(self):
        with mock.patch.object(report_junit._shared, "main", return_value=0) as mock_shared_main:
            rc = report_junit.main([
                "--latency-baseline", "tools/ci/opensim_live_latency_baseline.json",
                "--check-instrumentation-root", ".",
                "--max-pending-calibration-age-days", "14",
            ])

        self.assertEqual(rc, 0)
        shared_argv = mock_shared_main.call_args[0][0]
        root_idx = shared_argv.index("--check-instrumentation-root")
        self.assertEqual(shared_argv[root_idx + 1], ".")
        age_idx = shared_argv.index("--max-pending-calibration-age-days")
        self.assertEqual(shared_argv[age_idx + 1], "14.0")

    def test_renders_latency_metrics_table_alongside_junit_counts(self):
        with tempfile.TemporaryDirectory() as tmp:
            results = os.path.join(tmp, "results")
            latency = os.path.join(tmp, "live-latency")
            os.makedirs(results)
            os.makedirs(latency)
            with open(os.path.join(results, "TEST-live.xml"), "w", encoding="utf-8") as f:
                f.write(
                    '<?xml version="1.0" encoding="UTF-8"?>\n'
                    '<testsuite name="app.linkpoint.core.OpenSimLiveTest" tests="1" skipped="0" failures="0" errors="0">\n'
                    '  <testcase name="logsInAndStreamsTheRegion" classname="app.linkpoint.core.OpenSimLiveTest"/>\n'
                    '</testsuite>\n'
                )
            with open(os.path.join(latency, "OpenSimLiveTest-logsInAndStreamsTheRegion.json"), "w", encoding="utf-8") as f:
                f.write(
                    '{\n'
                    '  "suite": "OpenSimLiveTest",\n'
                    '  "testName": "logsInAndStreamsTheRegion",\n'
                    '  "status": "PASS",\n'
                    '  "totalElapsedMs": 2345,\n'
                    '  "lastPingRttMs": 22,\n'
                    '  "packetLossRatio": 0.0,\n'
                    '  "operations": [{"name": "login", "elapsedMs": 410}]\n'
                    '}\n'
                )
            summary_path = os.path.join(tmp, "summary.md")
            rc = report_junit.main([
                "--results-dir", results,
                "--latency-dir", latency,
                "--step-outcome", "success",
                "--summary-file", summary_path,
            ])
            self.assertEqual(rc, 0)
            with open(summary_path, encoding="utf-8") as f:
                summary = f.read()
            self.assertIn("| 1 | 1 | 0 | 0 | 0 |", summary)
            self.assertIn("### Protocol Latency & Packet-Loss Baselines", summary)
            self.assertIn("`OpenSimLiveTest.logsInAndStreamsTheRegion`", summary)
            self.assertIn("| 22 | 0.00% | — | `PASS` |", summary)

    def test_parses_failures_emits_annotations_and_writes_summary_with_log_tail(self):
        with tempfile.TemporaryDirectory() as tmp:
            results = os.path.join(tmp, "results")
            os.makedirs(results)
            xml_path = os.path.join(results, "TEST-app.linkpoint.core.OpenSimLiveTest.xml")
            with open(xml_path, "w", encoding="utf-8") as f:
                f.write(
                    '<?xml version="1.0" encoding="UTF-8"?>\n'
                    '<testsuite name="app.linkpoint.core.OpenSimLiveTest" tests="3" skipped="1" failures="1" errors="0">\n'
                    '  <testcase name="logsInAndStreamsTheRegion" classname="app.linkpoint.core.OpenSimLiveTest"/>\n'
                    '  <testcase name="streamsAndDecodesRegionContent" classname="app.linkpoint.core.OpenSimLiveTest">\n'
                    '    <failure message="geometry failures: [42: bad mesh]" type="java.lang.AssertionError">'
                    'java.lang.AssertionError: geometry failures: [42: bad mesh]\n\tat OpenSimLiveTest.kt:91</failure>\n'
                    '  </testcase>\n'
                    '  <testcase name="realWorldContentSummary" classname="app.linkpoint.core.OpenSimLiveTest">\n'
                    '    <skipped/>\n'
                    '  </testcase>\n'
                    '</testsuite>\n'
                )

            log_path = os.path.join(tmp, "opensim.log")
            with open(log_path, "w", encoding="utf-8") as f:
                f.write("line 1\nRegion (Test Isle) # ready\nERROR: sample simulator error\n")

            summary_path = os.path.join(tmp, "summary.md")
            stdout_buf = io.StringIO()
            with mock.patch.object(sys, "stdout", stdout_buf):
                rc = report_junit.main([
                    "--results-dir", results,
                    "--opensim-log", log_path,
                    "--step-outcome", "failure",
                    "--summary-file", summary_path,
                ])
            self.assertEqual(rc, 0)

            annotations = stdout_buf.getvalue()
            self.assertIn(
                "::error title=app.linkpoint.core.OpenSimLiveTest.streamsAndDecodesRegionContent::"
                "geometry failures: [42: bad mesh]",
                annotations,
            )

            with open(summary_path, encoding="utf-8") as f:
                summary = f.read()
            self.assertIn("app.linkpoint.core.OpenSimLiveTest.streamsAndDecodesRegionContent", summary)
            self.assertIn("geometry failures: [42: bad mesh]", summary)
            self.assertIn("OpenSim Console Log (tail)", summary)
            self.assertIn("ERROR: sample simulator error", summary)

    def test_forwards_fail_on_new_and_handles_unsupported_ais3_cof(self):
        with tempfile.TemporaryDirectory() as tmp:
            results = os.path.join(tmp, "results")
            latency = os.path.join(tmp, "live-latency")
            os.makedirs(results)
            os.makedirs(latency)
            with open(os.path.join(results, "TEST-live.xml"), "w", encoding="utf-8") as f:
                f.write(
                    '<?xml version="1.0" encoding="UTF-8"?>\n'
                    '<testsuite name="app.linkpoint.core.OpenSimLiveTest" tests="1" skipped="0" failures="0" errors="0">\n'
                    '  <testcase name="streamsAndDecodesRegionContent" classname="app.linkpoint.core.OpenSimLiveTest"/>\n'
                    '</testsuite>\n'
                )
            baseline_path = os.path.join(tmp, "baseline.json")
            with open(baseline_path, "w", encoding="utf-8") as f:
                f.write(
                    '{\n'
                    '  "schemaVersion": 1,\n'
                    '  "defaults": {"softThresholdPct": 50.0, "hardThresholdPct": 150.0, "minDeltaMs": 250.0, "minDeltaRelCap": 0.15},\n'
                    '  "metrics": {"OpenSimLiveTest.streamsAndDecodesRegionContent::login": {"elapsedMs": 80.0}}\n'
                    '}\n'
                )
            report_path = os.path.join(latency, "live.json")
            with open(report_path, "w", encoding="utf-8") as f:
                f.write(
                    '{\n'
                    '  "suite": "OpenSimLiveTest",\n'
                    '  "testName": "streamsAndDecodesRegionContent",\n'
                    '  "operations": [\n'
                    '    {"name": "login", "elapsedMs": 82},\n'
                    '    {"name": "ais3_cof", "elapsedMs": 0, "status": "UNSUPPORTED"}\n'
                    '  ]\n'
                    '}\n'
                )
            summary_path = os.path.join(tmp, "summary.md")
            rc_ok = report_junit.main([
                "--results-dir", results,
                "--latency-dir", latency,
                "--latency-baseline", baseline_path,
                "--fail-on-latency-regression",
                "--fail-on-new",
                "--summary-file", summary_path,
            ])
            self.assertEqual(rc_ok, 0)

            with open(report_path, "w", encoding="utf-8") as f:
                f.write(
                    '{\n'
                    '  "suite": "OpenSimLiveTest",\n'
                    '  "testName": "streamsAndDecodesRegionContent",\n'
                    '  "operations": [\n'
                    '    {"name": "login", "elapsedMs": 82},\n'
                    '    {"name": "new_supported_op", "elapsedMs": 15}\n'
                    '  ]\n'
                    '}\n'
                )
            out = io.StringIO()
            with mock.patch.object(sys, "stdout", out):
                rc_fail = report_junit.main([
                    "--results-dir", results,
                    "--latency-dir", latency,
                    "--latency-baseline", baseline_path,
                    "--fail-on-latency-regression",
                    "--fail-on-new",
                    "--summary-file", summary_path,
                ])
            self.assertEqual(rc_fail, 1)
            self.assertIn("new_supported_op", out.getvalue())

    def test_report_junit_forwards_100ms_noise_floor_and_fails_multi_hundred_ms_regressions(self):
        # Default MIN_NON_ZERO_LATENCY_NOISE_FLOOR_MS is 25.0ms (fast-tier cap for <50ms baselines).
        self.assertAlmostEqual(
            report_junit.resolve_latency_noise_floor(
                29.0, default_min_delta=250.0, min_delta_rel_cap=0.15
            ),
            report_junit.MIN_NON_ZERO_LATENCY_NOISE_FLOOR_MS,
        )
        # Explicit min_abs_floor is forwarded through the tools/opensim wrapper and bounded by tier cap.
        self.assertAlmostEqual(
            report_junit.resolve_latency_noise_floor(
                29.0, default_min_delta=250.0, min_delta_rel_cap=0.15, min_abs_floor=0.0
            ),
            4.35,
        )
        self.assertAlmostEqual(
            report_junit.resolve_latency_noise_floor(
                29.0, default_min_delta=250.0, min_delta_rel_cap=0.15, min_abs_floor=200.0
            ),
            25.0,
        )
        self.assertAlmostEqual(
            report_junit.resolve_latency_noise_floor(
                120.0, default_min_delta=250.0, min_delta_rel_cap=0.15, min_abs_floor=200.0
            ),
            report_junit.MAX_NON_ZERO_LATENCY_NOISE_FLOOR_MS,
        )
        with tempfile.TemporaryDirectory() as tmp:
            results = os.path.join(tmp, "results")
            latency = os.path.join(tmp, "live-latency")
            os.makedirs(results)
            os.makedirs(latency)
            with open(os.path.join(results, "TEST-live.xml"), "w", encoding="utf-8") as f:
                f.write(
                    '<?xml version="1.0" encoding="UTF-8"?>\n'
                    '<testsuite name="app.linkpoint.core.OpenSimLiveSessionTest" tests="1" skipped="0" failures="0" errors="0">\n'
                    '  <testcase name="eventQueueGetDeliversAndRecoversFromTransientError" classname="app.linkpoint.core.OpenSimLiveSessionTest"/>\n'
                    '</testsuite>\n'
                )
            baseline_path = os.path.join(tmp, "baseline.json")
            with open(baseline_path, "w", encoding="utf-8") as f:
                f.write(
                    '{\n'
                    '  "schemaVersion": 1,\n'
                    '  "defaults": {"softThresholdPct": 50.0, "hardThresholdPct": 150.0, "minDeltaMs": 250.0, "minDeltaRelCap": 0.15},\n'
                    '  "metrics": {\n'
                    '    "OpenSimLiveSessionTest.eventQueueGetDeliversAndRecoversFromTransientError::login": {"elapsedMs": 29.0},\n'
                    '    "OpenSimLiveSessionTest.eventQueueGetDeliversAndRecoversFromTransientError::asset_fetch": {"elapsedMs": 500.0}\n'
                    '  }\n'
                    '}\n'
                )
            report_path = os.path.join(latency, "live.json")
            summary_path = os.path.join(tmp, "summary.md")

            # 29ms -> 48ms (+19ms) login jitter is within the 25.0ms fast-tier noise floor -> PASS
            with open(report_path, "w", encoding="utf-8") as f:
                f.write(
                    '{\n'
                    '  "suite": "OpenSimLiveSessionTest",\n'
                    '  "testName": "eventQueueGetDeliversAndRecoversFromTransientError",\n'
                    '  "operations": [\n'
                    '    {"name": "login", "elapsedMs": 48.0},\n'
                    '    {"name": "asset_fetch", "elapsedMs": 540.0}\n'
                    '  ]\n'
                    '}\n'
                )
            rc_jitter = report_junit.main([
                "--results-dir", results,
                "--latency-dir", latency,
                "--latency-baseline", baseline_path,
                "--fail-on-latency-regression",
                "--summary-file", summary_path,
            ])
            self.assertEqual(rc_jitter, 0)

            # 500ms -> 1300ms (+800ms, +160%) regression must still FAIL
            with open(report_path, "w", encoding="utf-8") as f:
                f.write(
                    '{\n'
                    '  "suite": "OpenSimLiveSessionTest",\n'
                    '  "testName": "eventQueueGetDeliversAndRecoversFromTransientError",\n'
                    '  "operations": [\n'
                    '    {"name": "login", "elapsedMs": 48.0},\n'
                    '    {"name": "asset_fetch", "elapsedMs": 1300.0}\n'
                    '  ]\n'
                    '}\n'
                )
            out = io.StringIO()
            with mock.patch.object(sys, "stdout", out):
                rc_regression = report_junit.main([
                    "--results-dir", results,
                    "--latency-dir", latency,
                    "--latency-baseline", baseline_path,
                    "--fail-on-latency-regression",
                    "--summary-file", summary_path,
                ])
            self.assertEqual(rc_regression, 1)
            self.assertIn("asset_fetch", out.getvalue())


class WorkloadProfileHarnessTest(unittest.TestCase):
    _SHA256_HEX_RE = re.compile(r"^[0-9a-f]{64}$")

    def _assert_sha256_hex(self, value, label):
        self.assertIsInstance(value, str, f"{label} must be a 64-character lowercase hex SHA-256 string")
        self.assertRegex(
            value,
            self._SHA256_HEX_RE,
            f"{label} must be a 64-character lowercase hex SHA-256 string (got {value!r})",
        )

    def _assert_tier_fingerprint_map(self, fingerprints, expected_keys, label):
        self.assertIsInstance(fingerprints, dict, f"{label} must be a JSON object")
        self.assertEqual(
            set(fingerprints.keys()),
            set(expected_keys),
            f"{label} keys must match canonical manifest tiers exactly",
        )
        for tier_id, digest in fingerprints.items():
            self._assert_sha256_hex(digest, f"{label}[{tier_id!r}]")

    def _assert_valid_workload_contract(
        self,
        contract,
        expected_manifest_sha,
        expected_fingerprints,
        *,
        source="<baseline>",
    ):
        self.assertIsInstance(contract, dict, f"{source} missing workloadContract metadata")
        self.assertEqual(contract.get("manifest"), "tools/ci/canonical_workloads.json")
        schema_version = contract.get("schemaVersion")
        self.assertFalse(isinstance(schema_version, bool), f"{source} schemaVersion must be an integer")
        self.assertEqual(schema_version, 1)

        manifest_sha = contract.get("manifestSha256")
        self._assert_sha256_hex(manifest_sha, f"{source} workloadContract.manifestSha256")

        tier_fingerprints = contract.get("tierFingerprints")
        if "pendingCalibration" not in contract:
            self._assert_tier_fingerprint_map(
                tier_fingerprints,
                expected_fingerprints.keys(),
                f"{source} workloadContract.tierFingerprints",
            )
            self.assertEqual(manifest_sha, expected_manifest_sha)
            self.assertEqual(tier_fingerprints, expected_fingerprints)
            return

        self.assertIsInstance(tier_fingerprints, dict, f"{source} workloadContract.tierFingerprints must be an object")
        self.assertTrue(tier_fingerprints, f"{source} workloadContract.tierFingerprints must be non-empty")
        self.assertTrue(
            set(tier_fingerprints.keys()).issubset(set(expected_fingerprints.keys())),
            f"{source} workloadContract.tierFingerprints keys {sorted(tier_fingerprints.keys())} must be a subset of {sorted(expected_fingerprints.keys())}",
        )
        for tier_id, digest in tier_fingerprints.items():
            self._assert_sha256_hex(digest, f"{source} workloadContract.tierFingerprints[{tier_id!r}]")

        pending = contract.get("pendingCalibration")
        self.assertIsInstance(
            pending,
            dict,
            f"{source} workloadContract.pendingCalibration must be a JSON object",
        )
        reason = pending.get("reason")
        self.assertIsInstance(
            reason,
            str,
            f"{source} workloadContract.pendingCalibration.reason must be a non-empty string",
        )
        self.assertTrue(
            reason.strip(),
            f"{source} workloadContract.pendingCalibration.reason must be non-empty",
        )

        target_manifest_sha = pending.get("targetManifestSha256")
        self._assert_sha256_hex(
            target_manifest_sha,
            f"{source} workloadContract.pendingCalibration.targetManifestSha256",
        )
        self.assertEqual(target_manifest_sha, expected_manifest_sha)

        target_fingerprints = pending.get("targetTierFingerprints")
        self._assert_tier_fingerprint_map(
            target_fingerprints,
            expected_fingerprints.keys(),
            f"{source} workloadContract.pendingCalibration.targetTierFingerprints",
        )
        self.assertEqual(target_fingerprints, expected_fingerprints)

        self.assertFalse(
            manifest_sha == expected_manifest_sha and tier_fingerprints == expected_fingerprints,
            f"{source} workloadContract.pendingCalibration is stale because measured hashes already match "
            "tools/ci/canonical_workloads.json; remove pendingCalibration",
        )

    def test_resolve_profile_spec_for_all_canonical_profiles(self):
        self.assertEqual(
            live.CANONICAL_WORKLOAD_PROFILES,
            (
                "sparse-baseline",
                "dense-pbr",
                "crowded-avatars",
                "teleport-churn",
                "heavy-combined",
                "region-crossing",
            ),
        )
        sparse = live.resolve_profile_spec("sparse-baseline", udp_port=9100, neighbour_udp=9101)
        self.assertEqual(len(sparse["regions"]), 1)
        self.assertEqual(len(sparse["accounts"]), 2)

        dense = live.resolve_profile_spec("dense-pbr", udp_port=9100, neighbour_udp=9101)
        self.assertEqual(len(dense["regions"]), 1)
        self.assertEqual(len(dense["accounts"]), 2)

        crowded = live.resolve_profile_spec("crowded-avatars", udp_port=9100, neighbour_udp=9101)
        self.assertEqual(len(crowded["regions"]), 1)
        self.assertGreater(len(crowded["accounts"]), 4)
        self.assertEqual(len(crowded["accounts"]), 6)

        churn = live.resolve_profile_spec("teleport-churn", udp_port=9100, neighbour_udp=9101)
        self.assertEqual(len(churn["regions"]), 3)
        self.assertEqual([r["location"] for r in churn["regions"]], ["1000,1000", "1001,1000", "1002,1000"])
        self.assertEqual([r["udp_port"] for r in churn["regions"]], [9100, 9101, 9102])
        self.assertEqual([r["region_index"] for r in churn["regions"]], [0, 1, 2])

        heavy = live.resolve_profile_spec("heavy-combined", udp_port=9100, neighbour_udp=9101)
        self.assertEqual(len(heavy["regions"]), 1)
        self.assertEqual(len(heavy["accounts"]), 11)

        crossing = live.resolve_profile_spec("region-crossing", udp_port=9100, neighbour_udp=9101)
        self.assertEqual(len(crossing["regions"]), 3)
        self.assertEqual([r["location"] for r in crossing["regions"]], ["1000,1000", "1001,1000", "1002,1000"])
        self.assertEqual([r["udp_port"] for r in crossing["regions"]], [9100, 9101, 9102])
        self.assertEqual([r["region_index"] for r in crossing["regions"]], [0, 1, 2])
        self.assertEqual(crossing["tier"]["transitionMode"], "border-crossing")
        self.assertEqual(crossing["tier"]["crossingCycles"], 2)
        self.assertEqual(crossing["tier"]["crossingBudgetMs"], 12000)

    def test_resolve_profile_spec_tracks_canonical_manifest_updates_and_matches_baselines(self):
        manifest = live.load_canonical_workloads()
        self.assertEqual(manifest["schemaVersion"], 1)
        for tier in manifest["tiers"]:
            spec = live.resolve_profile_spec(tier["id"], udp_port=9100, neighbour_udp=9101)
            self.assertEqual(len(spec["regions"]), tier["regionCount"])
            self.assertEqual(len(spec["accounts"]), tier["opensimAccountCount"])
            self.assertEqual(spec["tier"], tier)
            expected_dims = [256, 512, 1024] if tier["id"] == "heavy-combined" else [256, 512]
            self.assertEqual(tier["textureDimensions"], expected_dims)
        self.assertEqual(live.EXECUTION_MODE_HEADLESS_JVM_PROTOCOL, "headless-jvm-protocol")
        self.assertEqual(live.EXECUTION_MODE_ANDROID_DEVICE_FRAME_TIMING, "android-device-frame-timing")

        # Updating manifest counts dynamically updates resolve_profile_spec without hardcoded Python tables.
        mutated = {
            "schemaVersion": 1,
            "tiers": [
                {
                    **manifest["tiers"][0],
                    "id": "custom-tier",
                    "regionCount": 4,
                    "opensimAccountCount": 5,
                }
            ],
        }
        custom = live.resolve_profile_spec("custom-tier", udp_port=9400, neighbour_udp=9401, manifest=mutated)
        self.assertEqual(len(custom["regions"]), 4)
        self.assertEqual([r["udp_port"] for r in custom["regions"]], [9400, 9401, 9402, 9403])
        self.assertEqual(len(custom["accounts"]), 5)

        # Baseline files must record matching tier fingerprints from canonical_workloads.json
        # (or explicitly acknowledge pending calibration targets against the current manifest).
        expected_fingerprints = live.compute_tier_fingerprints(manifest)
        expected_manifest_sha = live.compute_manifest_sha256(manifest)
        for rel_baseline in (
            "tools/ci/opensim_workload_baseline.json",
            "tools/ci/macrobenchmark_baseline.json",
            "tools/ci/macrobenchmark_baseline_physical.json",
        ):
            baseline_path = os.path.join(live.ROOT, rel_baseline)
            with open(baseline_path, encoding="utf-8") as fh:
                baseline_doc = live.json.load(fh)
            self._assert_valid_workload_contract(
                baseline_doc.get("workloadContract"),
                expected_manifest_sha,
                expected_fingerprints,
                source=rel_baseline,
            )

    def test_workload_contract_validation_accepts_aligned_and_valid_pending_calibration(self):
        expected_manifest_sha = "a" * 64
        expected_fingerprints = {
            "sparse-baseline": "1" * 64,
            "dense-pbr": "2" * 64,
        }
        aligned = {
            "manifest": "tools/ci/canonical_workloads.json",
            "schemaVersion": 1,
            "manifestSha256": expected_manifest_sha,
            "tierFingerprints": dict(expected_fingerprints),
        }
        self._assert_valid_workload_contract(
            aligned,
            expected_manifest_sha,
            expected_fingerprints,
            source="aligned.json",
        )

        pending = {
            "manifest": "tools/ci/canonical_workloads.json",
            "schemaVersion": 1,
            "manifestSha256": "b" * 64,
            "tierFingerprints": {
                "sparse-baseline": "1" * 64,
                "dense-pbr": "3" * 64,
            },
            "pendingCalibration": {
                "targetManifestSha256": expected_manifest_sha,
                "targetTierFingerprints": dict(expected_fingerprints),
                "reason": "Pending recalibration after workload update.",
            },
        }
        self._assert_valid_workload_contract(
            pending,
            expected_manifest_sha,
            expected_fingerprints,
            source="pending.json",
        )

    def test_workload_contract_validation_rejects_unacknowledged_drift(self):
        expected_manifest_sha = "a" * 64
        expected_fingerprints = {
            "sparse-baseline": "1" * 64,
            "dense-pbr": "2" * 64,
        }
        drifted_manifest = {
            "manifest": "tools/ci/canonical_workloads.json",
            "schemaVersion": 1,
            "manifestSha256": "b" * 64,
            "tierFingerprints": dict(expected_fingerprints),
        }
        with self.assertRaises(AssertionError):
            self._assert_valid_workload_contract(
                drifted_manifest,
                expected_manifest_sha,
                expected_fingerprints,
                source="drifted-manifest.json",
            )

        drifted_tier = {
            "manifest": "tools/ci/canonical_workloads.json",
            "schemaVersion": 1,
            "manifestSha256": expected_manifest_sha,
            "tierFingerprints": {
                "sparse-baseline": "1" * 64,
                "dense-pbr": "3" * 64,
            },
        }
        with self.assertRaises(AssertionError):
            self._assert_valid_workload_contract(
                drifted_tier,
                expected_manifest_sha,
                expected_fingerprints,
                source="drifted-tier.json",
            )

        drifted_pending_target = {
            "manifest": "tools/ci/canonical_workloads.json",
            "schemaVersion": 1,
            "manifestSha256": "b" * 64,
            "tierFingerprints": {
                "sparse-baseline": "1" * 64,
                "dense-pbr": "3" * 64,
            },
            "pendingCalibration": {
                "targetManifestSha256": "c" * 64,
                "targetTierFingerprints": dict(expected_fingerprints),
                "reason": "Pending recalibration.",
            },
        }
        with self.assertRaises(AssertionError):
            self._assert_valid_workload_contract(
                drifted_pending_target,
                expected_manifest_sha,
                expected_fingerprints,
                source="drifted-pending-target.json",
            )

    def test_report_benchmarks_write_baseline_emits_valid_workload_contract_without_pending_calibration(self):
        import contextlib

        ci_dir = os.path.join(live.ROOT, "tools", "ci")
        if ci_dir not in sys.path:
            sys.path.insert(0, ci_dir)
        has_report_benchmarks = os.path.isfile(os.path.join(ci_dir, "report_benchmarks.py"))
        is_split_export = os.path.isfile(os.path.join(live.ROOT, "SYNC_MANIFEST.json"))
        if not has_report_benchmarks and is_split_export:
            self.skipTest("report_benchmarks.py is excluded from split-export branches")
        import report_benchmarks

        manifest = live.load_canonical_workloads()
        expected_fingerprints = live.compute_tier_fingerprints(manifest)
        expected_manifest_sha = live.compute_manifest_sha256(manifest)

        with tempfile.TemporaryDirectory() as tmp:
            reports_dir = os.path.join(tmp, "reports")
            os.makedirs(reports_dir)
            for tier_id in live.CANONICAL_WORKLOAD_PROFILES:
                with open(os.path.join(reports_dir, f"{tier_id}.json"), "w", encoding="utf-8") as fh:
                    live.json.dump(
                        {
                            "manifestVersion": manifest["schemaVersion"],
                            "tierId": tier_id,
                            "executionMode": live.EXECUTION_MODE_HEADLESS_JVM_PROTOCOL,
                            "profile": tier_id,
                            "loginDurationMs": 850.0,
                            "streamSettleDurationMs": 220.0,
                            "primGeometryBuildMs": 18.5,
                            "textureDecodeTotalMs": 140.0,
                            "heapDeltaMb": 14.2,
                        },
                        fh,
                    )

            out_baseline = os.path.join(tmp, "opensim_workload_baseline_candidate.json")
            existing_baseline = os.path.join(live.ROOT, "tools", "ci", "opensim_workload_baseline.json")
            with contextlib.redirect_stdout(io.StringIO()), contextlib.redirect_stderr(io.StringIO()):
                rc = report_benchmarks.main(
                    [
                        "--results-dir",
                        reports_dir,
                        "--baseline",
                        existing_baseline,
                        "--write-baseline",
                        out_baseline,
                        "--provenance-workflow",
                        "OpenSim Workload Baseline Refresh",
                        "--provenance-run-id",
                        "51999999999",
                    ]
                )
            self.assertIn(rc, (0, 1))
            with open(out_baseline, encoding="utf-8") as fh:
                generated = live.json.load(fh)

            contract = generated.get("workloadContract")
            self.assertIsInstance(contract, dict)
            self.assertNotIn("pendingCalibration", contract)
            self._assert_valid_workload_contract(
                contract,
                expected_manifest_sha,
                expected_fingerprints,
                source=out_baseline,
            )

    def test_workload_contract_validation_rejects_malformed_hashes_and_missing_reason(self):
        expected_manifest_sha = "a" * 64
        expected_fingerprints = {
            "sparse-baseline": "1" * 64,
            "dense-pbr": "2" * 64,
        }
        invalid_cases = [
            (
                "uppercase-manifest-sha",
                {
                    "manifest": "tools/ci/canonical_workloads.json",
                    "schemaVersion": 1,
                    "manifestSha256": "A" * 64,
                    "tierFingerprints": dict(expected_fingerprints),
                },
            ),
            (
                "short-tier-sha",
                {
                    "manifest": "tools/ci/canonical_workloads.json",
                    "schemaVersion": 1,
                    "manifestSha256": "b" * 64,
                    "tierFingerprints": {
                        "sparse-baseline": "1" * 63,
                        "dense-pbr": "2" * 64,
                    },
                    "pendingCalibration": {
                        "targetManifestSha256": expected_manifest_sha,
                        "targetTierFingerprints": dict(expected_fingerprints),
                        "reason": "Pending recalibration.",
                    },
                },
            ),
            (
                "missing-tier-key",
                {
                    "manifest": "tools/ci/canonical_workloads.json",
                    "schemaVersion": 1,
                    "manifestSha256": "b" * 64,
                    "tierFingerprints": {"sparse-baseline": "1" * 64},
                    "pendingCalibration": {
                        "targetManifestSha256": expected_manifest_sha,
                        "targetTierFingerprints": {"sparse-baseline": expected_fingerprints["sparse-baseline"]},
                        "reason": "Pending recalibration.",
                    },
                },
            ),
            (
                "missing-reason",
                {
                    "manifest": "tools/ci/canonical_workloads.json",
                    "schemaVersion": 1,
                    "manifestSha256": "b" * 64,
                    "tierFingerprints": {
                        "sparse-baseline": "1" * 64,
                        "dense-pbr": "3" * 64,
                    },
                    "pendingCalibration": {
                        "targetManifestSha256": expected_manifest_sha,
                        "targetTierFingerprints": dict(expected_fingerprints),
                    },
                },
            ),
            (
                "blank-reason",
                {
                    "manifest": "tools/ci/canonical_workloads.json",
                    "schemaVersion": 1,
                    "manifestSha256": "b" * 64,
                    "tierFingerprints": {
                        "sparse-baseline": "1" * 64,
                        "dense-pbr": "3" * 64,
                    },
                    "pendingCalibration": {
                        "targetManifestSha256": expected_manifest_sha,
                        "targetTierFingerprints": dict(expected_fingerprints),
                        "reason": "   ",
                    },
                },
            ),
            (
                "non-dict-pending-calibration",
                {
                    "manifest": "tools/ci/canonical_workloads.json",
                    "schemaVersion": 1,
                    "manifestSha256": "b" * 64,
                    "tierFingerprints": {
                        "sparse-baseline": "1" * 64,
                        "dense-pbr": "3" * 64,
                    },
                    "pendingCalibration": None,
                },
            ),
            (
                "malformed-target-manifest-sha",
                {
                    "manifest": "tools/ci/canonical_workloads.json",
                    "schemaVersion": 1,
                    "manifestSha256": "b" * 64,
                    "tierFingerprints": {
                        "sparse-baseline": "1" * 64,
                        "dense-pbr": "3" * 64,
                    },
                    "pendingCalibration": {
                        "targetManifestSha256": "not-a-sha",
                        "targetTierFingerprints": dict(expected_fingerprints),
                        "reason": "Pending recalibration.",
                    },
                },
            ),
        ]
        for label, contract in invalid_cases:
            with self.subTest(case=label):
                with self.assertRaises(AssertionError):
                    self._assert_valid_workload_contract(
                        contract,
                        expected_manifest_sha,
                        expected_fingerprints,
                        source=f"{label}.json",
                    )

    def test_workload_contract_validation_rejects_stale_pending_calibration(self):
        expected_manifest_sha = "a" * 64
        expected_fingerprints = {
            "sparse-baseline": "1" * 64,
            "dense-pbr": "2" * 64,
        }
        stale = {
            "manifest": "tools/ci/canonical_workloads.json",
            "schemaVersion": 1,
            "manifestSha256": expected_manifest_sha,
            "tierFingerprints": dict(expected_fingerprints),
            "pendingCalibration": {
                "targetManifestSha256": expected_manifest_sha,
                "targetTierFingerprints": dict(expected_fingerprints),
                "reason": "Leftover pending calibration block after recalibration.",
            },
        }
        with self.assertRaises(AssertionError) as ctx:
            self._assert_valid_workload_contract(
                stale,
                expected_manifest_sha,
                expected_fingerprints,
                source="stale.json",
            )
        self.assertIn("stale", str(ctx.exception))

    def test_configure_writes_all_regions_for_teleport_churn_profile(self):
        with tempfile.TemporaryDirectory() as tmp:
            cache = os.path.join(tmp, "cache")
            work = os.path.join(tmp, "work")
            os.makedirs(cache)
            os.makedirs(work)
            archive = os.path.join(cache, f"opensim-{live.VERSION}.zip")
            with zipfile.ZipFile(archive, "w") as z:
                z.writestr(
                    "bin/OpenSim.ini.example",
                    '    Include-Architecture = "config-include/Standalone.ini"\n'
                    '    PublicPort = "9000"\n'
                    '    ; http_listener_port = 9000\n'
                    '  ;; ProfileServiceURL = ${Const|BaseURL}:${Const|PublicPort}\n',
                )
                z.writestr(
                    "bin/config-include/StandaloneCommon.ini.example",
                    '    Region_Welcome_Area = "DefaultRegion, DefaultHGRegion"\n'
                    '[UserProfilesService]\n'
                    '    Enabled = false\n',
                )
            archive_sha = live.sha256_file(archive)
            spec = live.resolve_profile_spec("teleport-churn", udp_port=9300, neighbour_udp=9301)

            with mock.patch.object(live, "DIST_SHA256", archive_sha):
                sim = live.OpenSim(
                    work=work,
                    cache=cache,
                    login_port=9099,
                    udp_port=9300,
                    neighbour_udp=9301,
                    regions=spec["regions"],
                    accounts=spec["accounts"],
                )
                sim.configure()

            with open(os.path.join(sim.bin, "Regions", "Regions.ini"), encoding="utf-8") as f:
                regions_ini = f.read()
            self.assertIn("[Test Isle]", regions_ini)
            self.assertIn("[Neighbour Isle]", regions_ini)
            self.assertIn("[Churn Isle]", regions_ini)
            self.assertIn("InternalPort = 9300", regions_ini)
            self.assertIn("InternalPort = 9301", regions_ini)
            self.assertIn("InternalPort = 9302", regions_ini)

    def test_cli_parses_profile_all_profiles_seed_and_report_dir(self):
        args = live.build_arg_parser().parse_args([
            "--profile", "crowded-avatars",
            "--seed", "4242",
            "--report-dir", "/tmp/workload-reports",
        ])
        self.assertEqual(args.profile, "crowded-avatars")
        self.assertFalse(args.all_profiles)
        self.assertEqual(args.seed, 4242)
        self.assertEqual(args.report_dir, "/tmp/workload-reports")

        args_all = live.build_arg_parser().parse_args(["--all-profiles"])
        self.assertIsNone(args_all.profile)
        self.assertTrue(args_all.all_profiles)

    def test_run_workload_profile_builds_per_region_oars_and_invokes_benchmark_test(self):
        with tempfile.TemporaryDirectory() as tmp:
            report_dir = os.path.join(tmp, "reports")
            args = live.build_arg_parser().parse_args([
                "--profile", "teleport-churn",
                "--seed", "2026",
                "--report-dir", report_dir,
            ])
            gradle_calls = []

            def fake_gradle(*gargs, env=None):
                gradle_calls.append((gargs, env))
                if env and "OPENSIM_WORKLOAD_REPORT" in env:
                    with open(env["OPENSIM_WORKLOAD_REPORT"], "w", encoding="utf-8") as fh:
                        fh.write('{"profile":"teleport-churn","totalAsset404Count":0}\n')
                return 0

            fake_sim = mock.MagicMock()
            fake_sim.logfile = os.path.join(tmp, "opensim.log")
            with mock.patch.object(live, "WORK", os.path.join(tmp, "work")), \
                 mock.patch.object(live, "gradle", side_effect=fake_gradle), \
                 mock.patch.object(live, "OpenSim", return_value=fake_sim) as mock_sim_cls:
                rc, report_path, report_data = live.run_workload_profile("teleport-churn", args)

            self.assertEqual(rc, 0)
            self.assertEqual(report_data["profile"], "teleport-churn")
            self.assertTrue(os.path.isfile(report_path))
            # 3 OAR builds (one per region) + 1 liveTest benchmark run
            self.assertEqual(len(gradle_calls), 4)
            for idx in range(3):
                self.assertIn(f"--region-index {idx}", gradle_calls[idx][0][-1])
            test_args, test_env = gradle_calls[3]
            self.assertIn(live.WORKLOAD_BENCHMARK_TEST, test_args)
            self.assertEqual(test_env["OPENSIM_WORKLOAD_PROFILE"], "teleport-churn")
            self.assertEqual(test_env["OPENSIM_REGIONS"], "Test Isle,Neighbour Isle,Churn Isle")
            self.assertEqual(fake_sim.load_oar.call_count, 3)
            fake_sim.stop.assert_called_once()
            self.assertEqual(len(mock_sim_cls.call_args.kwargs["regions"]), 3)
            self.assertEqual(test_env["OPENSIM_BUDGET_MODE"], "strict")

    def test_strict_budgets_flag_and_env_passthrough(self):
        # Default exports OPENSIM_BUDGET_MODE=strict so regressions fail closed.
        default_env = live.apply_budget_env({}, strict_budgets=False, source_env={})
        self.assertEqual(default_env, {"OPENSIM_BUDGET_MODE": "strict"})

        # Explicit --strict-budgets sets OPENSIM_BUDGET_MODE=strict and OPENSIM_STRICT_BUDGETS=1.
        strict_env = live.apply_budget_env({}, strict_budgets=True, source_env={})
        self.assertEqual(strict_env["OPENSIM_BUDGET_MODE"], "strict")
        self.assertEqual(strict_env["OPENSIM_STRICT_BUDGETS"], "1")

        # Environment pass-through preserves explicit warn override without --strict-budgets.
        warn_env = live.apply_budget_env(
            {},
            strict_budgets=False,
            source_env={"OPENSIM_BUDGET_MODE": "warn"},
        )
        self.assertEqual(warn_env, {"OPENSIM_BUDGET_MODE": "warn"})

        # Environment pass-through preserves OPENSIM_BUDGET_MODE without --strict-budgets.
        passed_env = live.apply_budget_env(
            {},
            strict_budgets=False,
            source_env={"OPENSIM_BUDGET_MODE": "strict", "OPENSIM_LATENCY_BUDGET_MODE": "strict"},
        )
        self.assertEqual(passed_env["OPENSIM_BUDGET_MODE"], "strict")
        self.assertEqual(passed_env["OPENSIM_LATENCY_BUDGET_MODE"], "strict")

        with tempfile.TemporaryDirectory() as tmp:
            report_dir = os.path.join(tmp, "reports")
            args = live.build_arg_parser().parse_args([
                "--profile", "sparse-baseline",
                "--report-dir", report_dir,
                "--strict-budgets",
            ])
            self.assertTrue(args.strict_budgets)
            gradle_calls = []

            def fake_gradle(*gargs, env=None):
                gradle_calls.append((gargs, env))
                if env and "OPENSIM_WORKLOAD_REPORT" in env:
                    with open(env["OPENSIM_WORKLOAD_REPORT"], "w", encoding="utf-8") as fh:
                        fh.write('{"profile":"sparse-baseline","totalAsset404Count":0}\n')
                return 0

            fake_sim = mock.MagicMock()
            fake_sim.logfile = os.path.join(tmp, "opensim.log")
            with mock.patch.object(live, "WORK", os.path.join(tmp, "work")), \
                 mock.patch.object(live, "gradle", side_effect=fake_gradle), \
                 mock.patch.object(live, "OpenSim", return_value=fake_sim):
                rc, _, _ = live.run_workload_profile("sparse-baseline", args)
            self.assertEqual(rc, 0)
            _, test_env = gradle_calls[-1]
            self.assertEqual(test_env["OPENSIM_BUDGET_MODE"], "strict")
            self.assertEqual(test_env["OPENSIM_STRICT_BUDGETS"], "1")

    def test_run_workload_profile_resolves_relative_report_dir_to_absolute_path(self):
        with tempfile.TemporaryDirectory() as tmp:
            old_cwd = os.getcwd()
            try:
                os.chdir(tmp)
                rel_dir = os.path.join("build", "opensim-workload-reports")
                args = live.build_arg_parser().parse_args([
                    "--profile", "sparse-baseline",
                    "--report-dir", rel_dir,
                ])
                captured_env = {}

                def fake_gradle(*gargs, env=None):
                    if env and "OPENSIM_WORKLOAD_REPORT" in env:
                        captured_env.update(env)
                        with open(env["OPENSIM_WORKLOAD_REPORT"], "w", encoding="utf-8") as fh:
                            fh.write('{"profile":"sparse-baseline","totalAsset404Count":0}\n')
                    return 0

                fake_sim = mock.MagicMock()
                fake_sim.logfile = os.path.join(tmp, "opensim.log")
                with mock.patch.object(live, "WORK", os.path.join(tmp, "work")), \
                     mock.patch.object(live, "gradle", side_effect=fake_gradle), \
                     mock.patch.object(live, "OpenSim", return_value=fake_sim):
                    rc, report_path, report_data = live.run_workload_profile("sparse-baseline", args)

                expected = os.path.abspath(os.path.join(rel_dir, "sparse-baseline.json"))
                self.assertEqual(rc, 0)
                self.assertEqual(captured_env["OPENSIM_WORKLOAD_REPORT"], expected)
                self.assertTrue(os.path.isabs(captured_env["OPENSIM_WORKLOAD_REPORT"]))
                self.assertEqual(report_path, expected)
                self.assertEqual(report_data["profile"], "sparse-baseline")
            finally:
                os.chdir(old_cwd)

    def test_run_workload_profile_multi_sample_reuses_single_boot_and_aggregates(self):
        ci_dir = os.path.abspath(os.path.join(os.path.dirname(__file__), "..", "ci"))
        if ci_dir not in sys.path:
            sys.path.insert(0, ci_dir)
        has_report_benchmarks = os.path.isfile(os.path.join(ci_dir, "report_benchmarks.py"))
        is_split_export = os.path.isfile(os.path.join(live.ROOT, "SYNC_MANIFEST.json"))
        report_benchmarks = None
        if has_report_benchmarks or not is_split_export:
            import report_benchmarks as _report_benchmarks

            report_benchmarks = _report_benchmarks

        with tempfile.TemporaryDirectory() as tmp:
            report_dir = os.path.join(tmp, "reports")
            args = live.build_arg_parser().parse_args([
                "--profile", "sparse-baseline",
                "--samples", "3",
                "--report-dir", report_dir,
            ])
            self.assertEqual(args.samples, 3)

            gradle_calls = []
            sample_logins = [1400, 1500, 1600]
            sample_heaps = [3.2, 3.6, 4.1]

            def fake_gradle(*gargs, env=None):
                gradle_calls.append((gargs, env))
                if env and "OPENSIM_WORKLOAD_REPORT" in env:
                    idx = sum(1 for _, e in gradle_calls if e and "OPENSIM_WORKLOAD_REPORT" in e) - 1
                    payload = {
                        "profile": "sparse-baseline",
                        "loginDurationMs": sample_logins[idx],
                        "streamSettleDurationMs": 400 + idx * 10,
                        "primGeometryBuildMs": 25 + idx,
                        "textureDecodeTotalMs": 1300 + idx * 20,
                        "meshDecodeTotalMs": 2,
                        "heapDeltaMb": sample_heaps[idx],
                        "totalAsset404Count": 0,
                    }
                    with open(env["OPENSIM_WORKLOAD_REPORT"], "w", encoding="utf-8") as fh:
                        fh.write(live.json.dumps(payload) + "\n")
                return 0

            fake_sim = mock.MagicMock()
            fake_sim.logfile = os.path.join(tmp, "opensim.log")
            with mock.patch.object(live, "WORK", os.path.join(tmp, "work")), \
                 mock.patch.object(live, "gradle", side_effect=fake_gradle), \
                 mock.patch.object(live, "OpenSim", return_value=fake_sim):
                rc, report_path, report_data = live.run_workload_profile("sparse-baseline", args)

            self.assertEqual(rc, 0)
            self.assertTrue(os.path.isdir(report_path))
            self.assertEqual(report_path, os.path.join(report_dir, "sparse-baseline"))
            self.assertIsInstance(report_data, list)
            self.assertEqual(len(report_data), 3)
            # Single OpenSim boot and stop reused across all 3 samples.
            fake_sim.boot.assert_called_once()
            fake_sim.stop.assert_called_once()
            # 1 OAR build + 3 liveTest sample runs.
            live_test_calls = [(g, e) for g, e in gradle_calls if e and "OPENSIM_WORKLOAD_REPORT" in e]
            self.assertEqual(len(live_test_calls), 3)
            for idx in range(1, 4):
                self.assertTrue(os.path.isfile(os.path.join(report_path, f"sample-{idx}.json")))

            if report_benchmarks is not None:
                records, errors, file_count = report_benchmarks.parse_benchmark_reports([report_path])
                self.assertEqual(errors, [])
                self.assertEqual(file_count, 3)
                self.assertEqual(records["sparse-baseline::loginDurationMs"]["sampleCount"], 3)
                self.assertEqual(records["sparse-baseline::loginDurationMs"]["median"], 1500.0)
                self.assertEqual(records["sparse-baseline::heapDeltaMb"]["sampleCount"], 3)
                self.assertAlmostEqual(records["sparse-baseline::heapDeltaMb"]["median"], 3.6, places=3)

            bad_args = live.build_arg_parser().parse_args([
                "--profile", "sparse-baseline",
                "--samples", "0",
            ])
            with self.assertRaises(SystemExit):
                live.run_workload_profile("sparse-baseline", bad_args)

    def test_report_junit_renders_unsupported_operation_status(self):
        md = report_junit.render_markdown(
            totals={"files": 1, "tests": 1, "passed": 1, "failures": 0, "errors": 0, "skipped": 0},
            failures=[],
            step_outcome="success",
            log_tail=None,
            latency_reports=[
                {
                    "suite": "OpenSimLiveSessionTest",
                    "testName": "ais3OutfitOperationsMeasureLatencyOrMarkUnsupported",
                    "status": "PASS",
                    "enforcementMode": "strict",
                    "totalElapsedMs": 420,
                    "lastPingRttMs": 12,
                    "packetLossRatio": 0.0,
                    "operations": [
                        {"name": "capabilities", "elapsedMs": 15},
                        {"name": "get_texture", "elapsedMs": 120, "p50Ms": 40, "p95Ms": 95},
                        {"name": "ais3_cof", "elapsedMs": 0, "status": "UNSUPPORTED"},
                    ],
                    "assets": None,
                    "budgetViolations": [],
                }
            ],
        )
        self.assertIn("capabilities=15, get_texture=120 (p50=40, p95=95), ais3_cof=UNSUPPORTED", md)

    def test_run_workload_profile_multi_sample_reuses_single_opensim_boot(self):
        with tempfile.TemporaryDirectory() as tmp:
            report_dir = os.path.join(tmp, "reports")
            args = live.build_arg_parser().parse_args([
                "--profile", "dense-pbr",
                "--samples", "3",
                "--report-dir", report_dir,
            ])
            self.assertEqual(args.samples, 3)

            gradle_calls = []

            def fake_gradle(*gargs, env=None):
                gradle_calls.append((gargs, env))
                if env and "OPENSIM_WORKLOAD_REPORT" in env:
                    idx = len([c for c in gradle_calls if c[1] and "OPENSIM_WORKLOAD_REPORT" in c[1]])
                    with open(env["OPENSIM_WORKLOAD_REPORT"], "w", encoding="utf-8") as fh:
                        fh.write(f'{{"profile":"dense-pbr","materialDecodeTotalMs":{100 + idx * 10}}}\n')
                return 0

            fake_sim = mock.MagicMock()
            fake_sim.logfile = os.path.join(tmp, "opensim.log")
            with mock.patch.object(live, "WORK", os.path.join(tmp, "work")), \
                 mock.patch.object(live, "gradle", side_effect=fake_gradle), \
                 mock.patch.object(live, "OpenSim", return_value=fake_sim) as mock_sim_cls:
                rc, report_path, report_data = live.run_workload_profile("dense-pbr", args)

            self.assertEqual(rc, 0)
            mock_sim_cls.assert_called_once()
            fake_sim.boot.assert_called_once()
            fake_sim.load_oar.assert_called_once()
            fake_sim.stop.assert_called_once()

            prewarm_calls = [c for c in gradle_calls if c[1] and c[1].get("OPENSIM_PBR_PREWARM_ONLY") == "1"]
            self.assertEqual(len(prewarm_calls), 1)
            self.assertNotIn("OPENSIM_WORKLOAD_REPORT", prewarm_calls[0][1])

            live_test_calls = [c for c in gradle_calls if c[1] and "OPENSIM_WORKLOAD_REPORT" in c[1]]
            self.assertEqual(len(live_test_calls), 3)
            for _, sample_env in live_test_calls:
                self.assertEqual(sample_env.get("OPENSIM_DENSE_PBR_REQUIRE_PRELOADED_BINDINGS"), "1")
                self.assertNotIn("OPENSIM_PBR_PREWARM_ONLY", sample_env)
            expected_dir = os.path.abspath(os.path.join(report_dir, "dense-pbr"))
            expected_paths = [
                os.path.join(expected_dir, f"sample-{idx}.json")
                for idx in range(1, 4)
            ]
            self.assertEqual([c[1]["OPENSIM_WORKLOAD_REPORT"] for c in live_test_calls], expected_paths)
            for path in expected_paths:
                self.assertTrue(os.path.isfile(path))
            self.assertEqual(report_path, expected_dir)
            self.assertEqual([item["materialDecodeTotalMs"] for item in report_data], [110, 120, 130])

        invalid_args = live.build_arg_parser().parse_args(["--profile", "dense-pbr", "--samples", "0"])
        with self.assertRaises(SystemExit) as ctx:
            live.run_workload_profile("dense-pbr", invalid_args)
        self.assertIn("--samples must be >= 1", str(ctx.exception))

    def test_run_workload_profile_isolates_per_sample_latency_reports_and_prewarm(self):
        with tempfile.TemporaryDirectory() as tmp:
            report_dir = os.path.join(tmp, "reports")
            latency_dir = os.path.join(tmp, "latency-reports")
            # Pre-seed a stale sample-6 directory to verify stale sample cleanup when samples > 1.
            stale_dir = os.path.join(latency_dir, "sample-6")
            os.makedirs(stale_dir, exist_ok=True)
            with open(os.path.join(stale_dir, "stale.json"), "w", encoding="utf-8") as fh:
                fh.write("{}\n")

            args = live.build_arg_parser().parse_args([
                "--profile", "sparse-baseline",
                "--samples", "5",
                "--report-dir", report_dir,
                "--latency-report-dir", latency_dir,
            ])
            self.assertEqual(args.latency_report_dir, latency_dir)

            sample_latency_dirs = []

            def fake_gradle(*gargs, env=None):
                if env and "OPENSIM_WORKLOAD_REPORT" in env:
                    with open(env["OPENSIM_WORKLOAD_REPORT"], "w", encoding="utf-8") as fh:
                        fh.write('{"profile":"sparse-baseline","totalAsset404Count":0}\n')
                    lat_dir = env.get("OPENSIM_LATENCY_REPORT_DIR")
                    sample_latency_dirs.append(lat_dir)
                    os.makedirs(lat_dir, exist_ok=True)
                    with open(
                        os.path.join(lat_dir, "OpenSimWorkloadBenchmarkTest-sparse-baseline.json"),
                        "w",
                        encoding="utf-8",
                    ) as fh:
                        fh.write(live.json.dumps({
                            "suite": "OpenSimWorkloadBenchmarkTest",
                            "testName": "sparse-baseline",
                            "operations": [{"name": "login", "elapsedMs": 80 + len(sample_latency_dirs)}],
                        }) + "\n")
                return 0

            fake_sim = mock.MagicMock()
            fake_sim.logfile = os.path.join(tmp, "opensim.log")
            with mock.patch.object(live, "WORK", os.path.join(tmp, "work")), \
                 mock.patch.object(live, "gradle", side_effect=fake_gradle), \
                 mock.patch.object(live, "OpenSim", return_value=fake_sim):
                rc, _, _ = live.run_workload_profile("sparse-baseline", args)

            self.assertEqual(rc, 0)
            self.assertFalse(os.path.exists(stale_dir))
            expected_dirs = [
                os.path.abspath(os.path.join(latency_dir, f"sample-{idx}"))
                for idx in range(1, 6)
            ]
            self.assertEqual(sample_latency_dirs, expected_dirs)
            for lat_dir in expected_dirs:
                self.assertTrue(
                    os.path.isfile(os.path.join(lat_dir, "OpenSimWorkloadBenchmarkTest-sparse-baseline.json"))
                )

            # Verify PBR pre-warm pass writes outside the measured latency directory.
            pbr_latency_dir = os.path.join(tmp, "pbr-latency-reports")
            pbr_args = live.build_arg_parser().parse_args([
                "--profile", "dense-pbr",
                "--samples", "3",
                "--report-dir", report_dir,
                "--latency-report-dir", pbr_latency_dir,
            ])
            prewarm_latency_dirs = []
            measured_pbr_latency_dirs = []

            def fake_pbr_gradle(*gargs, env=None):
                if env and env.get("OPENSIM_PBR_PREWARM_ONLY") == "1":
                    prewarm_latency_dirs.append(env.get("OPENSIM_LATENCY_REPORT_DIR"))
                elif env and "OPENSIM_WORKLOAD_REPORT" in env:
                    with open(env["OPENSIM_WORKLOAD_REPORT"], "w", encoding="utf-8") as fh:
                        fh.write('{"profile":"dense-pbr","totalAsset404Count":0}\n')
                    measured_pbr_latency_dirs.append(env.get("OPENSIM_LATENCY_REPORT_DIR"))
                return 0

            with mock.patch.object(live, "WORK", os.path.join(tmp, "work-pbr")), \
                 mock.patch.object(live, "gradle", side_effect=fake_pbr_gradle), \
                 mock.patch.object(live, "OpenSim", return_value=fake_sim):
                rc_pbr, _, _ = live.run_workload_profile("dense-pbr", pbr_args)

            self.assertEqual(rc_pbr, 0)
            self.assertEqual(len(prewarm_latency_dirs), 1)
            self.assertIsNotNone(prewarm_latency_dirs[0])
            self.assertNotIn(os.path.abspath(pbr_latency_dir), prewarm_latency_dirs[0])
            self.assertIn("prewarm-live-latency", prewarm_latency_dirs[0])
            self.assertEqual(
                measured_pbr_latency_dirs,
                [os.path.abspath(os.path.join(pbr_latency_dir, f"sample-{idx}")) for idx in range(1, 4)],
            )

            # Single-sample run writes directly into the requested --latency-report-dir.
            single_latency_dir = os.path.join(tmp, "single-sample-latency")
            single_args = live.build_arg_parser().parse_args([
                "--profile", "sparse-baseline",
                "--samples", "1",
                "--report-dir", report_dir,
                "--latency-report-dir", single_latency_dir,
            ])
            single_dirs = []

            def fake_single_gradle(*gargs, env=None):
                if env and "OPENSIM_WORKLOAD_REPORT" in env:
                    with open(env["OPENSIM_WORKLOAD_REPORT"], "w", encoding="utf-8") as fh:
                        fh.write('{"profile":"sparse-baseline","totalAsset404Count":0}\n')
                    single_dirs.append(env.get("OPENSIM_LATENCY_REPORT_DIR"))
                return 0

            with mock.patch.object(live, "WORK", os.path.join(tmp, "work-single")), \
                 mock.patch.object(live, "gradle", side_effect=fake_single_gradle), \
                 mock.patch.object(live, "OpenSim", return_value=fake_sim):
                rc_single, _, _ = live.run_workload_profile("sparse-baseline", single_args)

            self.assertEqual(rc_single, 0)
            self.assertEqual(single_dirs, [os.path.abspath(single_latency_dir)])

    def test_opensim_report_junit_wrapper_forwards_test_name_and_min_latency_samples(self):
        with tempfile.TemporaryDirectory() as tmp:
            junit_dir = os.path.join(tmp, "junit")
            os.makedirs(junit_dir)
            with open(os.path.join(junit_dir, "TEST-workload.xml"), "w", encoding="utf-8") as fh:
                fh.write('<testsuite name="OpenSimWorkloadBenchmarkTest" tests="1" failures="0" errors="0" skipped="0"><testcase classname="OpenSimWorkloadBenchmarkTest" name="sparse-baseline" time="1.0"/></testsuite>\n')

            lat_dir = os.path.join(tmp, "latency")
            for idx, login_ms in enumerate((80.0, 90.0), start=1):
                sample_dir = os.path.join(lat_dir, f"sample-{idx}")
                os.makedirs(sample_dir)
                with open(os.path.join(sample_dir, "OpenSimWorkloadBenchmarkTest-sparse-baseline.json"), "w", encoding="utf-8") as fh:
                    fh.write(live.json.dumps({
                        "suite": "OpenSimWorkloadBenchmarkTest",
                        "testName": "sparse-baseline",
                        "status": "PASS",
                        "totalElapsedMs": login_ms,
                        "lastPingRttMs": 12.0,
                        "packetLossRatio": 0.0,
                        "operations": [{"name": "login", "elapsedMs": login_ms}],
                    }) + "\n")

            baseline_path = os.path.join(tmp, "baseline.json")
            with open(baseline_path, "w", encoding="utf-8") as fh:
                fh.write(live.json.dumps({
                    "schemaVersion": 1,
                    "defaults": {
                        "softThresholdPct": 50.0,
                        "hardThresholdPct": 150.0,
                        "minDeltaMs": 250.0,
                        "minDeltaRelCap": 0.15,
                        "minAbsNoiseFloorMs": 1.0,
                    },
                    "metrics": {
                        "OpenSimWorkloadBenchmarkTest.sparse-baseline::login": {"elapsedMs": 85.0},
                        "OpenSimWorkloadBenchmarkTest.dense-pbr::login": {"elapsedMs": 120.0},
                    },
                    "telemetry": {
                        "OpenSimWorkloadBenchmarkTest.sparse-baseline": {
                            "lastPingRttMs": 12.0,
                            "packetLossRatio": 0.0,
                        },
                        "OpenSimWorkloadBenchmarkTest.dense-pbr": {
                            "lastPingRttMs": 15.0,
                            "packetLossRatio": 0.0,
                        },
                    },
                }) + "\n")

            pass_out = io.StringIO()
            pass_err = io.StringIO()
            with mock.patch.object(sys, "stdout", pass_out), mock.patch.object(sys, "stderr", pass_err):
                rc_pass = report_junit.main([
                    "--results-dir", junit_dir,
                    "--latency-dir", lat_dir,
                    "--latency-baseline", baseline_path,
                    "--test-name", "sparse-baseline",
                    "--min-latency-samples", "2",
                    "--fail-on-latency-regression",
                    "--fail-on-new",
                ])
            self.assertEqual(rc_pass, 0)

            fail_out = io.StringIO()
            fail_err = io.StringIO()
            with mock.patch.object(sys, "stdout", fail_out), mock.patch.object(sys, "stderr", fail_err):
                rc_fail = report_junit.main([
                    "--results-dir", junit_dir,
                    "--latency-dir", lat_dir,
                    "--latency-baseline", baseline_path,
                    "--test-name", "sparse-baseline",
                    "--min-latency-samples", "3",
                    "--fail-on-latency-regression",
                ])
            self.assertEqual(rc_fail, 1)
            self.assertIn("Insufficient Live Latency Samples", fail_out.getvalue())
            self.assertIn("below required minimum of 3", fail_err.getvalue())


if __name__ == "__main__":
    unittest.main()
