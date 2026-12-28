import hashlib
import http.server
import importlib.util
import os
import ssl
import stat
import subprocess
import tarfile
import tempfile
import threading
import unittest
import urllib.error
import zipfile
from unittest import mock

LIVE_PATH = os.path.join(os.path.dirname(os.path.abspath(__file__)), "live.py")


def load_live_module(module_name="opensim_live_test_mod"):
    spec = importlib.util.spec_from_file_location(module_name, LIVE_PATH)
    mod = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(mod)
    return mod


live = load_live_module("opensim_live")


def sha256_bytes(data: bytes) -> str:
    return hashlib.sha256(data).hexdigest()


class DownloadVerificationTests(unittest.TestCase):
    def test_reuses_valid_cached_file_without_downloading(self):
        payload = b"valid cached archive bytes"
        digest = sha256_bytes(payload)
        with tempfile.TemporaryDirectory() as tmp:
            dest = os.path.join(tmp, "archive.zip")
            with open(dest, "wb") as f:
                f.write(payload)

            with mock.patch.object(live.shutil, "which", return_value="/usr/bin/curl"), \
                 mock.patch.object(live.subprocess, "call") as mock_call, \
                 mock.patch.object(live.urllib.request, "urlopen") as mock_urlopen:
                result = live.download("https://example.invalid/archive.zip", dest, digest)

            self.assertEqual(result, dest)
            mock_call.assert_not_called()
            mock_urlopen.assert_not_called()

    def test_downloads_and_verifies_fresh_file(self):
        payload = b"fresh verified archive bytes"
        digest = sha256_bytes(payload)
        with tempfile.TemporaryDirectory() as tmp:
            dest = os.path.join(tmp, "sub", "archive.zip")

            def fake_curl(cmd):
                out_path = cmd[cmd.index("-o") + 1]
                with open(out_path, "wb") as f:
                    f.write(payload)
                return 0

            with mock.patch.object(live.shutil, "which", return_value="/usr/bin/curl"), \
                 mock.patch.object(live.subprocess, "call", side_effect=fake_curl) as mock_call:
                result = live.download("https://example.invalid/archive.zip", dest, digest.upper())

            self.assertEqual(result, dest)
            self.assertEqual(mock_call.call_count, 1)
            cmd = mock_call.call_args[0][0]
            self.assertEqual(
                cmd,
                [
                    "curl",
                    "-fsSL",
                    "--connect-timeout", "30",
                    "--speed-limit", "32768",
                    "--speed-time", "60",
                    "-m", "1800",
                    "--retry", "0",
                    "-o", dest + ".part",
                    "https://example.invalid/archive.zip",
                ],
            )
            with open(dest, "rb") as f:
                self.assertEqual(f.read(), payload)
            self.assertFalse(os.path.exists(dest + ".part"))

    def test_tampered_cache_is_deleted_with_stale_ids_and_redownloaded(self):
        good_payload = b"authentic upstream archive"
        good_digest = sha256_bytes(good_payload)
        with tempfile.TemporaryDirectory() as tmp:
            dest = os.path.join(tmp, "OAR-Furniture_Vault(1X1).tgz")
            ids_path = dest + ".ids"
            with open(dest, "wb") as f:
                f.write(b"corrupted cached bytes")
            with open(ids_path, "w") as f:
                f.write("stale-asset-id\n")

            def fake_curl(cmd):
                out_path = cmd[cmd.index("-o") + 1]
                with open(out_path, "wb") as f:
                    f.write(good_payload)
                return 0

            with mock.patch.object(live.shutil, "which", return_value="/usr/bin/curl"), \
                 mock.patch.object(live.subprocess, "call", side_effect=fake_curl) as mock_call:
                result = live.download("https://example.invalid/oar.tgz", dest, good_digest)

            self.assertEqual(result, dest)
            self.assertEqual(mock_call.call_count, 1)
            with open(dest, "rb") as f:
                self.assertEqual(f.read(), good_payload)
            self.assertFalse(os.path.exists(ids_path))

    def test_tampered_fresh_download_fails_closed(self):
        expected_digest = sha256_bytes(b"expected content")
        tampered_payload = b"tampered upstream content"
        actual_digest = sha256_bytes(tampered_payload)
        with tempfile.TemporaryDirectory() as tmp:
            dest = os.path.join(tmp, "archive.zip")

            def fake_curl(cmd):
                out_path = cmd[cmd.index("-o") + 1]
                with open(out_path, "wb") as f:
                    f.write(tampered_payload)
                return 0

            with mock.patch.object(live.shutil, "which", return_value="/usr/bin/curl"), \
                 mock.patch.object(live.subprocess, "call", side_effect=fake_curl) as mock_call:
                with self.assertRaises(SystemExit) as ctx:
                    live.download("https://example.invalid/archive.zip", dest, expected_digest)

            msg = str(ctx.exception)
            self.assertIn(expected_digest, msg)
            self.assertIn(actual_digest, msg)
            self.assertEqual(mock_call.call_count, 1)
            self.assertFalse(os.path.exists(dest))
            self.assertFalse(os.path.exists(dest + ".part"))

    def test_tampered_cache_and_tampered_redownload_fails_closed_after_one_retry(self):
        expected_digest = sha256_bytes(b"expected content")
        bad_payload = b"still bad after redownload"
        actual_digest = sha256_bytes(bad_payload)
        with tempfile.TemporaryDirectory() as tmp:
            dest = os.path.join(tmp, "archive.zip")
            with open(dest, "wb") as f:
                f.write(b"bad cached content")

            def fake_curl(cmd):
                out_path = cmd[cmd.index("-o") + 1]
                with open(out_path, "wb") as f:
                    f.write(bad_payload)
                return 0

            with mock.patch.object(live.shutil, "which", return_value="/usr/bin/curl"), \
                 mock.patch.object(live.subprocess, "call", side_effect=fake_curl) as mock_call:
                with self.assertRaises(SystemExit) as ctx:
                    live.download("https://example.invalid/archive.zip", dest, expected_digest)

            msg = str(ctx.exception)
            self.assertIn(expected_digest, msg)
            self.assertIn(actual_digest, msg)
            self.assertEqual(mock_call.call_count, 1)
            self.assertFalse(os.path.exists(dest))
            self.assertFalse(os.path.exists(dest + ".part"))

    def test_rejects_missing_or_malformed_expected_digest(self):
        with tempfile.TemporaryDirectory() as tmp:
            dest = os.path.join(tmp, "archive.zip")
            for bad_digest in ("", "not-a-sha256", "a" * 63, "g" * 64):
                with self.subTest(bad_digest=bad_digest):
                    with mock.patch.object(live.subprocess, "call") as mock_call:
                        with self.assertRaises(SystemExit):
                            live.download("https://example.invalid/archive.zip", dest, bad_digest)
                    mock_call.assert_not_called()

    def test_env_digest_overrides_and_custom_url_requirement(self):
        custom_dist_sha = "a" * 64
        custom_oar_sha = "b" * 64
        with mock.patch.dict(os.environ, {
            "OPENSIM_DIST_URL": "https://mirror.example/custom.zip",
            "OPENSIM_DIST_SHA256": custom_dist_sha,
            "OPENSIM_BIG_OAR_SHA256": custom_oar_sha,
        }, clear=False):
            mod = load_live_module("opensim_live_override")
            self.assertEqual(mod.DIST, "https://mirror.example/custom.zip")
            self.assertEqual(mod.DIST_SHA256, custom_dist_sha)
            self.assertEqual(mod.BIG_OAR_SHA256, custom_oar_sha)

        env_without_dist_sha = dict(os.environ)
        env_without_dist_sha["OPENSIM_DIST_URL"] = "https://mirror.example/custom.zip"
        env_without_dist_sha.pop("OPENSIM_DIST_SHA256", None)
        with mock.patch.dict(os.environ, env_without_dist_sha, clear=True):
            mod = load_live_module("opensim_live_custom_no_sha")
            self.assertEqual(mod.DIST_SHA256, "")
            with tempfile.TemporaryDirectory() as tmp:
                with self.assertRaises(SystemExit):
                    mod.download(mod.DIST, os.path.join(tmp, "opensim.zip"), mod.DIST_SHA256)

    def test_single_url_retries_once_on_curl_error_and_resumes_part(self):
        prefix = b"partial-first-chunk-"
        suffix = b"resumed-second-chunk"
        payload = prefix + suffix
        digest = sha256_bytes(payload)
        with tempfile.TemporaryDirectory() as tmp:
            dest = os.path.join(tmp, "archive.zip")
            cmds = []

            def fake_curl(cmd):
                cmds.append(list(cmd))
                out_path = cmd[cmd.index("-o") + 1]
                if len(cmds) == 1:
                    self.assertNotIn("-C", cmd)
                    with open(out_path, "wb") as f:
                        f.write(prefix)
                    return 28
                self.assertIn("-C", cmd)
                self.assertEqual(cmd[cmd.index("-C") + 1], "-")
                self.assertTrue(os.path.exists(out_path))
                with open(out_path, "rb") as f:
                    self.assertEqual(f.read(), prefix)
                with open(out_path, "ab") as f:
                    f.write(suffix)
                return 0

            with mock.patch.object(live.shutil, "which", return_value="/usr/bin/curl"), \
                 mock.patch.object(live.subprocess, "call", side_effect=fake_curl), \
                 mock.patch.object(live.time, "sleep") as mock_sleep, \
                 mock.patch.object(live, "log") as mock_log:
                result = live.download("https://example.invalid/archive.zip", dest, digest)

            self.assertEqual(result, dest)
            self.assertEqual(len(cmds), 2)
            mock_sleep.assert_called_once_with(live.DOWNLOAD_RETRY_BACKOFF_SECONDS)
            with open(dest, "rb") as f:
                self.assertEqual(f.read(), payload)
            self.assertFalse(os.path.exists(dest + ".part"))
            logged = " ".join(" ".join(map(str, call.args)) for call in mock_log.call_args_list)
            self.assertIn("curl exit 28", logged)
            self.assertIn("https://example.invalid/archive.zip", logged)

    def test_resume_exit_33_deletes_part_and_retries_cleanly_from_byte_zero(self):
        payload = b"clean-full-archive-after-exit-33"
        digest = sha256_bytes(payload)
        with tempfile.TemporaryDirectory() as tmp:
            dest = os.path.join(tmp, "archive.zip")
            cmds = []

            def fake_curl(cmd):
                cmds.append(list(cmd))
                out_path = cmd[cmd.index("-o") + 1]
                if len(cmds) == 1:
                    self.assertNotIn("-C", cmd)
                    with open(out_path, "wb") as f:
                        f.write(b"partial-bytes")
                    return 28
                if len(cmds) == 2:
                    self.assertIn("-C", cmd)
                    self.assertEqual(cmd[cmd.index("-C") + 1], "-")
                    self.assertTrue(os.path.exists(out_path))
                    return 33
                self.assertNotIn("-C", cmd)
                self.assertFalse(os.path.exists(out_path))
                with open(out_path, "wb") as f:
                    f.write(payload)
                return 0

            with mock.patch.object(live.shutil, "which", return_value="/usr/bin/curl"), \
                 mock.patch.object(live.subprocess, "call", side_effect=fake_curl), \
                 mock.patch.object(live.time, "sleep") as mock_sleep, \
                 mock.patch.object(live, "log") as mock_log:
                result = live.download("https://example.invalid/archive.zip", dest, digest)

            self.assertEqual(result, dest)
            self.assertEqual(len(cmds), 3)
            mock_sleep.assert_called_once_with(live.DOWNLOAD_RETRY_BACKOFF_SECONDS)
            with open(dest, "rb") as f:
                self.assertEqual(f.read(), payload)
            self.assertFalse(os.path.exists(dest + ".part"))
            logged = " ".join(" ".join(map(str, call.args)) for call in mock_log.call_args_list)
            self.assertIn("curl exit 33", logged)

    def test_resumed_sha256_mismatch_deletes_part_and_fails_closed(self):
        expected_digest = sha256_bytes(b"expected-resumed-archive")
        with tempfile.TemporaryDirectory() as tmp:
            dest = os.path.join(tmp, "archive.zip")
            cmds = []

            def fake_curl(cmd):
                cmds.append(list(cmd))
                out_path = cmd[cmd.index("-o") + 1]
                if len(cmds) == 1:
                    with open(out_path, "wb") as f:
                        f.write(b"partial-")
                    return 28
                self.assertIn("-C", cmd)
                with open(out_path, "ab") as f:
                    f.write(b"corrupted-tail")
                return 0

            with mock.patch.object(live.shutil, "which", return_value="/usr/bin/curl"), \
                 mock.patch.object(live.subprocess, "call", side_effect=fake_curl), \
                 mock.patch.object(live.time, "sleep") as mock_sleep:
                with self.assertRaises(SystemExit) as ctx:
                    live.download("https://example.invalid/archive.zip", dest, expected_digest)

            self.assertIn("SHA-256 mismatch", str(ctx.exception))
            self.assertEqual(len(cmds), 2)
            mock_sleep.assert_called_once_with(live.DOWNLOAD_RETRY_BACKOFF_SECONDS)
            self.assertFalse(os.path.exists(dest))
            self.assertFalse(os.path.exists(dest + ".part"))

    def test_single_url_total_failure_cleans_part(self):
        expected_digest = sha256_bytes(b"expected-archive")
        with tempfile.TemporaryDirectory() as tmp:
            dest = os.path.join(tmp, "archive.zip")
            calls = []

            def fake_curl(cmd):
                calls.append(list(cmd))
                out_path = cmd[cmd.index("-o") + 1]
                with open(out_path, "ab") as f:
                    f.write(b"chunk")
                return 28 if len(calls) == 1 else 56

            with mock.patch.object(live.shutil, "which", return_value="/usr/bin/curl"), \
                 mock.patch.object(live.subprocess, "call", side_effect=fake_curl), \
                 mock.patch.object(live.time, "sleep") as mock_sleep:
                with self.assertRaises(SystemExit) as ctx:
                    live.download("https://example.invalid/archive.zip", dest, expected_digest)

            msg = str(ctx.exception)
            self.assertIn("curl exit 28", msg)
            self.assertIn("curl exit 56", msg)
            self.assertEqual(len(calls), 2)
            mock_sleep.assert_called_once_with(live.DOWNLOAD_RETRY_BACKOFF_SECONDS)
            self.assertIn("-C", calls[1])
            self.assertFalse(os.path.exists(dest))
            self.assertFalse(os.path.exists(dest + ".part"))

    def test_download_max_time_env(self):
        self.assertEqual(live.DOWNLOAD_MAX_TIME, 1800)

        base_env = {
            k: v for k, v in os.environ.items()
            if k not in ("OPENSIM_DOWNLOAD_MAX_TIME", "OPENSIM_CURL_MAX_TIME")
        }
        with mock.patch.dict(os.environ, dict(base_env, OPENSIM_DOWNLOAD_MAX_TIME="900"), clear=True):
            mod = load_live_module("opensim_live_custom_timeout")
            self.assertEqual(mod.DOWNLOAD_MAX_TIME, 900)
            self.assertEqual(mod.CURL_DOWNLOAD_FLAGS[mod.CURL_DOWNLOAD_FLAGS.index("-m") + 1], "900")

        with mock.patch.dict(os.environ, dict(base_env, OPENSIM_DOWNLOAD_MAX_TIME="   "), clear=True):
            mod = load_live_module("opensim_live_blank_timeout")
            self.assertEqual(mod.DOWNLOAD_MAX_TIME, 1800)
            self.assertEqual(mod.CURL_DOWNLOAD_FLAGS[mod.CURL_DOWNLOAD_FLAGS.index("-m") + 1], "1800")

        for bad_val in ("0", "-5", "abc"):
            with self.subTest(bad_val=bad_val):
                with mock.patch.dict(os.environ, dict(base_env, OPENSIM_DOWNLOAD_MAX_TIME=bad_val), clear=True):
                    with self.assertRaises(SystemExit):
                        load_live_module("opensim_live_bad_timeout")

    def test_mirror_fallback_retries_each_url_before_advancing_on_curl_failure(self):
        payload = b"good fallback archive bytes"
        digest = sha256_bytes(payload)
        urls = [
            "https://mirror1.invalid/oar.tgz",
            "https://origin.invalid/oar.tgz",
        ]
        with tempfile.TemporaryDirectory() as tmp:
            dest = os.path.join(tmp, "oar.tgz")
            seen_urls = []

            def fake_curl(cmd):
                url = cmd[-1]
                seen_urls.append(url)
                out_path = cmd[cmd.index("-o") + 1]
                if url == urls[0]:
                    with open(out_path, "wb") as f:
                        f.write(b"partial-mirror1")
                    return 28
                self.assertNotIn("-C", cmd)
                self.assertFalse(os.path.exists(out_path))
                with open(out_path, "wb") as f:
                    f.write(payload)
                return 0

            with mock.patch.object(live.shutil, "which", return_value="/usr/bin/curl"), \
                 mock.patch.object(live.subprocess, "call", side_effect=fake_curl), \
                 mock.patch.object(live.time, "sleep") as mock_sleep, \
                 mock.patch.object(live, "log") as mock_log:
                result = live.download(urls, dest, digest)

            self.assertEqual(result, dest)
            self.assertEqual(seen_urls, [urls[0], urls[0], urls[1]])
            mock_sleep.assert_called_once_with(live.DOWNLOAD_RETRY_BACKOFF_SECONDS)
            with open(dest, "rb") as f:
                self.assertEqual(f.read(), payload)
            self.assertFalse(os.path.exists(dest + ".part"))
            logged = " ".join(" ".join(map(str, call.args)) for call in mock_log.call_args_list)
            self.assertIn("curl exit 28", logged)
            self.assertIn(urls[0], logged)

    def test_mirror_recovers_on_second_attempt_without_falling_back(self):
        prefix = b"recovered "
        suffix = b"mirror1 bytes"
        payload = prefix + suffix
        digest = sha256_bytes(payload)
        urls = [
            "https://mirror1.invalid/oar.tgz",
            "https://mirror2.invalid/oar.tgz",
        ]
        with tempfile.TemporaryDirectory() as tmp:
            dest = os.path.join(tmp, "oar.tgz")
            seen_urls = []

            def fake_curl(cmd):
                url = cmd[-1]
                seen_urls.append(url)
                out_path = cmd[cmd.index("-o") + 1]
                if len(seen_urls) == 1:
                    self.assertNotIn("-C", cmd)
                    with open(out_path, "wb") as f:
                        f.write(prefix)
                    return 56
                self.assertIn("-C", cmd)
                self.assertTrue(os.path.exists(out_path))
                with open(out_path, "ab") as f:
                    f.write(suffix)
                return 0

            with mock.patch.object(live.shutil, "which", return_value="/usr/bin/curl"), \
                 mock.patch.object(live.subprocess, "call", side_effect=fake_curl), \
                 mock.patch.object(live.time, "sleep") as mock_sleep:
                result = live.download(urls, dest, digest)

            self.assertEqual(result, dest)
            self.assertEqual(seen_urls, [urls[0], urls[0]])
            mock_sleep.assert_called_once_with(live.DOWNLOAD_RETRY_BACKOFF_SECONDS)
            with open(dest, "rb") as f:
                self.assertEqual(f.read(), payload)

    def test_tls_curl_error_fails_fast_and_advances_to_next_url(self):
        payload = b"verified fallback bytes"
        digest = sha256_bytes(payload)
        urls = [
            "https://expired-cert.invalid/oar.tgz",
            "https://github-release.invalid/oar.tgz",
        ]
        for tls_code in (60, 35):
            with self.subTest(tls_code=tls_code):
                with tempfile.TemporaryDirectory() as tmp:
                    dest = os.path.join(tmp, "oar.tgz")
                    seen_urls = []

                    def fake_curl(cmd):
                        url = cmd[-1]
                        seen_urls.append(url)
                        out_path = cmd[cmd.index("-o") + 1]
                        if url == urls[0]:
                            return tls_code
                        with open(out_path, "wb") as f:
                            f.write(payload)
                        return 0

                    with mock.patch.object(live.shutil, "which", return_value="/usr/bin/curl"), \
                         mock.patch.object(live.subprocess, "call", side_effect=fake_curl), \
                         mock.patch.object(live.time, "sleep") as mock_sleep, \
                         mock.patch.object(live, "log") as mock_log:
                        result = live.download(urls, dest, digest)

                    self.assertEqual(result, dest)
                    self.assertEqual(seen_urls, urls)
                    mock_sleep.assert_not_called()
                    logged = " ".join(" ".join(map(str, call.args)) for call in mock_log.call_args_list)
                    self.assertIn(f"non-retryable TLS curl exit {tls_code}", logged)
                    self.assertIn(urls[0], logged)

    def test_urllib_tls_error_fails_fast_without_retry(self):
        payload = b"verified fallback bytes via urllib"
        digest = sha256_bytes(payload)
        urls = [
            "https://expired-cert.invalid/oar.tgz",
            "https://github-release.invalid/oar.tgz",
        ]
        with tempfile.TemporaryDirectory() as tmp:
            dest = os.path.join(tmp, "oar.tgz")
            seen_urls = []

            class FakeResponse:
                def __init__(self, data):
                    self._pos = 0
                    self._data = data

                def read(self, n=-1):
                    if self._pos >= len(self._data):
                        return b""
                    if n < 0:
                        chunk = self._data[self._pos:]
                        self._pos = len(self._data)
                        return chunk
                    chunk = self._data[self._pos:self._pos + n]
                    self._pos += len(chunk)
                    return chunk

                def __enter__(self):
                    return self

                def __exit__(self, *args):
                    return False

            def fake_urlopen(url, timeout=None):
                seen_urls.append(url)
                if url == urls[0]:
                    raise urllib.error.URLError(ssl.SSLCertVerificationError("certificate has expired"))
                return FakeResponse(payload)

            with mock.patch.object(live.shutil, "which", return_value=None), \
                 mock.patch.object(live.urllib.request, "urlopen", side_effect=fake_urlopen), \
                 mock.patch.object(live.time, "sleep") as mock_sleep:
                result = live.download(urls, dest, digest)

            self.assertEqual(result, dest)
            self.assertEqual(seen_urls, urls)
            mock_sleep.assert_not_called()
            with open(dest, "rb") as f:
                self.assertEqual(f.read(), payload)

    def test_mirror_sha256_mismatch_cleans_part_and_falls_back(self):
        good_payload = b"authentic mirror 2 bytes"
        good_digest = sha256_bytes(good_payload)
        urls = [
            "https://mirror-bad.invalid/oar.tgz",
            "https://mirror-good.invalid/oar.tgz",
        ]
        with tempfile.TemporaryDirectory() as tmp:
            dest = os.path.join(tmp, "oar.tgz")
            seen_urls = []

            def fake_curl(cmd):
                url = cmd[-1]
                seen_urls.append(url)
                out_path = cmd[cmd.index("-o") + 1]
                self.assertFalse(os.path.exists(out_path))
                with open(out_path, "wb") as f:
                    f.write(b"corrupted mirror 1 bytes" if url == urls[0] else good_payload)
                return 0

            with mock.patch.object(live.shutil, "which", return_value="/usr/bin/curl"), \
                 mock.patch.object(live.subprocess, "call", side_effect=fake_curl), \
                 mock.patch.object(live, "log") as mock_log:
                result = live.download(urls, dest, good_digest)

            self.assertEqual(result, dest)
            self.assertEqual(seen_urls, urls)
            with open(dest, "rb") as f:
                self.assertEqual(f.read(), good_payload)
            self.assertFalse(os.path.exists(dest + ".part"))
            logged = " ".join(" ".join(map(str, call.args)) for call in mock_log.call_args_list)
            self.assertIn("SHA-256 mismatch", logged)
            self.assertIn(urls[0], logged)

    def test_total_failure_across_mirrors_exits_nonzero_and_cleans_part(self):
        expected_digest = sha256_bytes(b"expected oar")
        urls = [
            "https://mirror1.invalid/oar.tgz",
            "https://mirror2.invalid/oar.tgz",
        ]
        with tempfile.TemporaryDirectory() as tmp:
            dest = os.path.join(tmp, "oar.tgz")
            seen_urls = []

            def fake_curl(cmd):
                url = cmd[-1]
                seen_urls.append(url)
                out_path = cmd[cmd.index("-o") + 1]
                with open(out_path, "wb") as f:
                    f.write(b"junk")
                return 28 if url == urls[0] else 56

            with mock.patch.object(live.shutil, "which", return_value="/usr/bin/curl"), \
                 mock.patch.object(live.subprocess, "call", side_effect=fake_curl), \
                 mock.patch.object(live.time, "sleep") as mock_sleep:
                with self.assertRaises(SystemExit) as ctx:
                    live.download(urls, dest, expected_digest)

            msg = str(ctx.exception)
            self.assertEqual(seen_urls, [urls[0], urls[0], urls[1], urls[1]])
            self.assertEqual(mock_sleep.call_count, 2)
            self.assertIn("curl exit 28", msg)
            self.assertIn("curl exit 56", msg)
            self.assertIn(urls[0], msg)
            self.assertIn(urls[1], msg)
            self.assertFalse(os.path.exists(dest))
            self.assertFalse(os.path.exists(dest + ".part"))

    def test_default_big_oar_targets_github_release_and_curl_flags_support_env_overrides(self):
        self.assertEqual(
            live.DEFAULT_BIG_OAR,
            "https://github.com/Kaleaon/Linkpoint-Android/releases/download/"
            f"{live.DEFAULT_BIG_OAR_TAG}/{live.BIG_OAR_FILENAME}",
        )
        self.assertEqual(
            live.build_curl_download_flags({}),
            (
                "-fsSL",
                "--connect-timeout", "30",
                "--speed-limit", "32768",
                "--speed-time", "60",
                "-m", "1800",
                "--retry", "0",
            ),
        )
        override_env = {
            "OPENSIM_CURL_CONNECT_TIMEOUT": "45",
            "OPENSIM_CURL_SPEED_LIMIT": "16384",
            "OPENSIM_CURL_SPEED_TIME": "90",
            "OPENSIM_CURL_MAX_TIME": "2400",
        }
        with mock.patch.dict(os.environ, override_env, clear=False):
            mod = load_live_module("opensim_live_curl_overrides")
            self.assertEqual(
                mod.CURL_DOWNLOAD_FLAGS,
                (
                    "-fsSL",
                    "--connect-timeout", "45",
                    "--speed-limit", "16384",
                    "--speed-time", "90",
                    "-m", "2400",
                    "--retry", "0",
                ),
            )
        for bad_val in ("0", "-10", "abc"):
            with self.subTest(bad_val=bad_val):
                with self.assertRaises(SystemExit):
                    live.build_curl_download_flags({"OPENSIM_CURL_MAX_TIME": bad_val})

    def test_big_oar_mirror_urls_parsing_and_fail_closed_custom_url(self):
        base_env = {
            k: v for k, v in os.environ.items()
            if k not in ("OPENSIM_BIG_OAR_URL", "OPENSIM_BIG_OAR_SHA256", "OPENSIM_BIG_OAR_MIRROR_URLS")
        }

        # Ordered mirrors before DEFAULT_BIG_OAR, ignoring blank tokens and duplicates, verified by DEFAULT_BIG_OAR_SHA256.
        mirror_env = dict(
            base_env,
            OPENSIM_BIG_OAR_MIRROR_URLS=(
                " , https://mirror1.example/oar.tgz ,\n"
                "   https://mirror2.example/oar.tgz  \n"
                "https://mirror1.example/oar.tgz, , "
                + live.DEFAULT_BIG_OAR
            ),
        )
        with mock.patch.dict(os.environ, mirror_env, clear=True):
            mod = load_live_module("opensim_live_mirrors")
            self.assertEqual(
                mod.BIG_OAR_URLS,
                (
                    "https://mirror1.example/oar.tgz",
                    "https://mirror2.example/oar.tgz",
                    mod.DEFAULT_BIG_OAR,
                ),
            )
            self.assertEqual(mod.BIG_OAR_SHA256, mod.DEFAULT_BIG_OAR_SHA256)

        # Empty or blank OPENSIM_BIG_OAR_MIRROR_URLS falls back cleanly to DEFAULT_BIG_OAR.
        blank_env = dict(base_env, OPENSIM_BIG_OAR_MIRROR_URLS="  , \n ,  ")
        with mock.patch.dict(os.environ, blank_env, clear=True):
            mod = load_live_module("opensim_live_blank_mirrors")
            self.assertEqual(mod.BIG_OAR_MIRROR_URLS, ())
            self.assertEqual(mod.BIG_OAR_URLS, (mod.DEFAULT_BIG_OAR,))
            self.assertEqual(mod.BIG_OAR_SHA256, mod.DEFAULT_BIG_OAR_SHA256)

        # Custom OPENSIM_BIG_OAR_URL without OPENSIM_BIG_OAR_SHA256 still fails closed even when mirrors are set.
        custom_no_sha_env = dict(
            base_env,
            OPENSIM_BIG_OAR_URL="https://custom.example/other.oar",
            OPENSIM_BIG_OAR_MIRROR_URLS="https://mirror1.example/oar.tgz",
        )
        with mock.patch.dict(os.environ, custom_no_sha_env, clear=True):
            mod = load_live_module("opensim_live_custom_oar_no_sha")
            self.assertEqual(mod.BIG_OAR_URLS, ("https://custom.example/other.oar",))
            self.assertEqual(mod.BIG_OAR_SHA256, "")
            with tempfile.TemporaryDirectory() as tmp:
                with self.assertRaises(SystemExit):
                    mod.prepare_big_oar(cache=tmp)

    def test_preflight_404_and_410_fail_fast_and_failover_to_mirror(self):
        payload = b"verified mirror payload after preflight failover"
        digest = sha256_bytes(payload)
        for status_code in (404, 410):
            with self.subTest(status_code=status_code):
                urls = [
                    f"https://missing-{status_code}.invalid/OAR-Furniture_Vault(1X1).tgz",
                    "https://mirror-ok.invalid/OAR-Furniture_Vault(1X1).tgz",
                ]
                with tempfile.TemporaryDirectory() as tmp:
                    dest = os.path.join(tmp, live.BIG_OAR_FILENAME)
                    preflight_urls = []
                    download_urls = []

                    def fake_run(cmd, **kwargs):
                        url = cmd[-1]
                        preflight_urls.append(url)
                        code = str(status_code) if url == urls[0] else "200"
                        return subprocess.CompletedProcess(cmd, 0, stdout=code, stderr="")

                    def fake_curl(cmd):
                        url = cmd[-1]
                        download_urls.append(url)
                        out_path = cmd[cmd.index("-o") + 1]
                        with open(out_path, "wb") as f:
                            f.write(payload)
                        return 0

                    with mock.patch.object(live.shutil, "which", return_value="/usr/bin/curl"), \
                         mock.patch.object(live.subprocess, "run", side_effect=fake_run), \
                         mock.patch.object(live.subprocess, "call", side_effect=fake_curl), \
                         mock.patch.object(live.time, "sleep") as mock_sleep, \
                         mock.patch.object(live, "log") as mock_log:
                        result = live.download(urls, dest, digest)

                    self.assertEqual(result, dest)
                    self.assertEqual(preflight_urls, urls)
                    self.assertEqual(download_urls, [urls[1]])
                    mock_sleep.assert_not_called()
                    with open(dest, "rb") as f:
                        self.assertEqual(f.read(), payload)
                    logged = " ".join(" ".join(map(str, call.args)) for call in mock_log.call_args_list)
                    self.assertIn(f"non-retryable HTTP {status_code}", logged)
                    self.assertIn(urls[0], logged)

    def test_preflight_405_method_not_allowed_falls_through_to_download(self):
        payload = b"head rejected but get succeeded"
        digest = sha256_bytes(payload)
        url = "https://get-only.invalid/OAR-Furniture_Vault(1X1).tgz"
        with tempfile.TemporaryDirectory() as tmp:
            dest = os.path.join(tmp, live.BIG_OAR_FILENAME)

            def fake_run(cmd, **kwargs):
                return subprocess.CompletedProcess(cmd, 0, stdout="405", stderr="")

            def fake_curl(cmd):
                out_path = cmd[cmd.index("-o") + 1]
                with open(out_path, "wb") as f:
                    f.write(payload)
                return 0

            with mock.patch.object(live.shutil, "which", return_value="/usr/bin/curl"), \
                 mock.patch.object(live.subprocess, "run", side_effect=fake_run), \
                 mock.patch.object(live.subprocess, "call", side_effect=fake_curl) as mock_call:
                result = live.download(url, dest, digest)

            self.assertEqual(result, dest)
            self.assertEqual(mock_call.call_count, 1)

    def test_urllib_404_and_410_fail_fast_and_failover_to_mirror(self):
        payload = b"verified urllib mirror payload"
        digest = sha256_bytes(payload)
        for status_code in (404, 410):
            with self.subTest(status_code=status_code):
                urls = [
                    f"https://missing-{status_code}.invalid/oar.tgz",
                    "https://mirror-ok.invalid/oar.tgz",
                ]
                with tempfile.TemporaryDirectory() as tmp:
                    dest = os.path.join(tmp, live.BIG_OAR_FILENAME)
                    seen_urls = []

                    class FakeResponse:
                        def __init__(self, data):
                            self._pos = 0
                            self._data = data

                        def read(self, n=-1):
                            if self._pos >= len(self._data):
                                return b""
                            if n < 0:
                                chunk = self._data[self._pos:]
                                self._pos = len(self._data)
                                return chunk
                            chunk = self._data[self._pos:self._pos + n]
                            self._pos += len(chunk)
                            return chunk

                        def __enter__(self):
                            return self

                        def __exit__(self, *args):
                            return False

                    def fake_urlopen(url, timeout=None):
                        seen_urls.append(url)
                        if url == urls[0]:
                            raise urllib.error.HTTPError(url, status_code, "Missing", hdrs=None, fp=None)
                        return FakeResponse(payload)

                    with mock.patch.object(live.shutil, "which", return_value=None), \
                         mock.patch.object(live.urllib.request, "urlopen", side_effect=fake_urlopen), \
                         mock.patch.object(live.time, "sleep") as mock_sleep:
                        result = live.download(urls, dest, digest)

                    self.assertEqual(result, dest)
                    self.assertEqual(seen_urls, urls)
                    mock_sleep.assert_not_called()
                    with open(dest, "rb") as f:
                        self.assertEqual(f.read(), payload)

    def test_all_urls_failing_preflight_emits_actionable_error_with_statuses_and_var_name(self):
        expected_digest = sha256_bytes(b"expected oar")
        urls = [
            "https://mirror1.invalid/OAR-Furniture_Vault(1X1).tgz",
            "https://github.invalid/Kaleaon/Linkpoint-Android/releases/download/opensim-oar-furniture-vault-497ff7cb/OAR-Furniture_Vault(1X1).tgz",
        ]
        with tempfile.TemporaryDirectory() as tmp:
            dest = os.path.join(tmp, live.BIG_OAR_FILENAME)

            def fake_run(cmd, **kwargs):
                url = cmd[-1]
                code = "410" if url == urls[0] else "404"
                return subprocess.CompletedProcess(cmd, 0, stdout=code, stderr="")

            with mock.patch.object(live.shutil, "which", return_value="/usr/bin/curl"), \
                 mock.patch.object(live.subprocess, "run", side_effect=fake_run), \
                 mock.patch.object(live.subprocess, "call") as mock_call, \
                 mock.patch.object(live.time, "sleep") as mock_sleep:
                with self.assertRaises(SystemExit) as ctx:
                    live.download(urls, dest, expected_digest)

            msg = str(ctx.exception)
            mock_call.assert_not_called()
            mock_sleep.assert_not_called()
            self.assertIn(urls[0], msg)
            self.assertIn(urls[1], msg)
            self.assertIn("HTTP 410", msg)
            self.assertIn("HTTP 404", msg)
            self.assertIn("OPENSIM_BIG_OAR_MIRROR_URLS", msg)

    def test_real_http_server_404_preflight_skips_retries_and_fails_over(self):
        if not live.shutil.which("curl"):
            self.skipTest("curl is required for local HTTP server preflight test")

        payload = b"real-http-mirror-oar-payload"
        digest = sha256_bytes(payload)
        requests_log = []

        class OarHandler(http.server.BaseHTTPRequestHandler):
            def do_HEAD(self):
                requests_log.append(("HEAD", self.path))
                if self.path == "/missing.tgz":
                    self.send_response(404)
                    self.end_headers()
                elif self.path == "/mirror.tgz":
                    self.send_response(200)
                    self.send_header("Content-Length", str(len(payload)))
                    self.end_headers()
                else:
                    self.send_response(410)
                    self.end_headers()

            def do_GET(self):
                requests_log.append(("GET", self.path))
                if self.path == "/mirror.tgz":
                    self.send_response(200)
                    self.send_header("Content-Length", str(len(payload)))
                    self.end_headers()
                    self.wfile.write(payload)
                else:
                    self.send_response(404)
                    self.end_headers()

            def log_message(self, format, *args):
                pass

        server = http.server.ThreadingHTTPServer(("127.0.0.1", 0), OarHandler)
        thread = threading.Thread(target=server.serve_forever, daemon=True)
        thread.start()
        try:
            base = f"http://127.0.0.1:{server.server_port}"
            missing_url = f"{base}/missing.tgz"
            mirror_url = f"{base}/mirror.tgz"

            # 1) 404 primary skips GET/retry and fails over to 200 mirror.
            with tempfile.TemporaryDirectory() as tmp:
                dest = os.path.join(tmp, live.BIG_OAR_FILENAME)
                result = live.download([missing_url, mirror_url], dest, digest)
                self.assertEqual(result, dest)
                with open(dest, "rb") as f:
                    self.assertEqual(f.read(), payload)

            self.assertEqual(
                requests_log,
                [("HEAD", "/missing.tgz"), ("HEAD", "/mirror.tgz"), ("GET", "/mirror.tgz")],
            )

            # 2) Deliberate 404-only URL skips retry and prints HTTP 404 + OPENSIM_BIG_OAR_MIRROR_URLS.
            requests_log.clear()
            with tempfile.TemporaryDirectory() as tmp:
                dest = os.path.join(tmp, live.BIG_OAR_FILENAME)
                with self.assertRaises(SystemExit) as ctx:
                    live.download([missing_url], dest, digest)

            msg = str(ctx.exception)
            self.assertEqual(requests_log, [("HEAD", "/missing.tgz")])
            self.assertIn(missing_url, msg)
            self.assertIn("HTTP 404", msg)
            self.assertIn("OPENSIM_BIG_OAR_MIRROR_URLS", msg)
        finally:
            server.shutdown()
            server.server_close()
            thread.join(timeout=5)


class SafeZipExtractionTests(unittest.TestCase):
    def test_extracts_valid_zip_with_dirs_and_executable_bit(self):
        with tempfile.TemporaryDirectory() as tmp:
            zpath = os.path.join(tmp, "good.zip")
            out = os.path.join(tmp, "work")
            with zipfile.ZipFile(zpath, "w") as z:
                dir_info = zipfile.ZipInfo("bin/")
                dir_info.external_attr = (stat.S_IFDIR | 0o755) << 16
                z.writestr(dir_info, b"")

                file_info = zipfile.ZipInfo("bin/OpenSim.dll")
                file_info.external_attr = (stat.S_IFREG | 0o644) << 16
                z.writestr(file_info, b"dll-bytes")

                exec_info = zipfile.ZipInfo("bin/run.sh")
                exec_info.external_attr = (stat.S_IFREG | 0o755) << 16
                z.writestr(exec_info, b"#!/bin/sh\necho ok\n")

            live.safe_extract_zip(zpath, out)

            with open(os.path.join(out, "bin", "OpenSim.dll"), "rb") as f:
                self.assertEqual(f.read(), b"dll-bytes")
            run_sh = os.path.join(out, "bin", "run.sh")
            self.assertTrue(os.path.isfile(run_sh))
            self.assertTrue(os.stat(run_sh).st_mode & 0o111)

    def test_rejects_zip_slip_paths_before_writing_any_files(self):
        bad_names = [
            "../escape.txt",
            "sub/../../escape.txt",
            "/etc/evil.txt",
            "\\evil.txt",
            "C:\\evil.txt",
            "sub\\..\\..\\escape.txt",
        ]
        for bad_name in bad_names:
            with self.subTest(bad_name=bad_name):
                with tempfile.TemporaryDirectory() as tmp:
                    zpath = os.path.join(tmp, "slip.zip")
                    out = os.path.join(tmp, "work")
                    with zipfile.ZipFile(zpath, "w") as z:
                        z.writestr("good.txt", b"should not be extracted")
                        z.writestr(bad_name, b"pwned")

                    with self.assertRaises(ValueError):
                        live.safe_extract_zip(zpath, out)

                    self.assertFalse(os.path.exists(os.path.join(out, "good.txt")))
                    self.assertFalse(os.path.exists(os.path.join(tmp, "escape.txt")))

    def test_rejects_zip_symlinks_before_writing_any_files(self):
        with tempfile.TemporaryDirectory() as tmp:
            zpath = os.path.join(tmp, "symlink.zip")
            out = os.path.join(tmp, "work")
            with zipfile.ZipFile(zpath, "w") as z:
                z.writestr("good.txt", b"should not be extracted")
                link_info = zipfile.ZipInfo("bin/evil-link")
                link_info.create_system = 3  # Unix
                link_info.external_attr = (stat.S_IFLNK | 0o777) << 16
                z.writestr(link_info, "/etc/passwd")

            with self.assertRaises(ValueError):
                live.safe_extract_zip(zpath, out)

            self.assertFalse(os.path.exists(os.path.join(out, "good.txt")))
            self.assertFalse(os.path.lexists(os.path.join(out, "bin", "evil-link")))

    def test_rejects_escape_through_preexisting_symlink_in_dest(self):
        with tempfile.TemporaryDirectory() as tmp:
            outside = os.path.join(tmp, "outside")
            os.makedirs(outside)
            out = os.path.join(tmp, "work")
            os.makedirs(out)
            os.symlink(outside, os.path.join(out, "linkdir"))

            zpath = os.path.join(tmp, "escape.zip")
            with zipfile.ZipFile(zpath, "w") as z:
                z.writestr("linkdir/pwned.txt", b"escaped")

            with self.assertRaises(ValueError):
                live.safe_extract_zip(zpath, out)

            self.assertFalse(os.path.exists(os.path.join(outside, "pwned.txt")))


class OarAssetIdsTests(unittest.TestCase):
    def test_regenerates_stale_ids_file_when_oar_is_newer(self):
        with tempfile.TemporaryDirectory() as tmp:
            oar_path = os.path.join(tmp, "sample.tgz")
            asset_file = os.path.join(tmp, "asset.bin")
            with open(asset_file, "wb") as f:
                f.write(b"asset-bytes")
            with tarfile.open(oar_path, "w:gz") as t:
                t.add(asset_file, arcname="assets/11111111-2222-3333-4444-555555555555_texture.jp2")

            ids_path = oar_path + ".ids"
            with open(ids_path, "w") as f:
                f.write("stale-id\n")
            oar_mtime = os.path.getmtime(oar_path)
            os.utime(ids_path, (oar_mtime - 60, oar_mtime - 60))

            result = live.oar_asset_ids(oar_path)
            self.assertEqual(result, ids_path)
            with open(ids_path) as f:
                self.assertEqual(f.read().strip(), "11111111-2222-3333-4444-555555555555")


class PrefetchBigOarTests(unittest.TestCase):
    def _build_sample_oar_bytes(self, tmp, asset_names):
        oar_src = os.path.join(tmp, "source.tgz")
        asset_file = os.path.join(tmp, "asset.bin")
        with open(asset_file, "wb") as f:
            f.write(b"asset-bytes")
        with tarfile.open(oar_src, "w:gz") as t:
            for name in asset_names:
                t.add(asset_file, arcname=name)
        with open(oar_src, "rb") as f:
            return f.read()

    def test_prefetch_big_oar_downloads_verifies_and_indexes_assets(self):
        with tempfile.TemporaryDirectory() as tmp:
            cache_dir = os.path.join(tmp, "cache")
            oar_bytes = self._build_sample_oar_bytes(
                tmp,
                [
                    "assets/aaaaaaaa-1111-2222-3333-444444444444_mesh.llmesh",
                    "assets/bbbbbbbb-1111-2222-3333-444444444444_texture.jp2",
                    "objects/chair.xml",
                ],
            )
            expected_sha = sha256_bytes(oar_bytes)

            def fake_curl(cmd):
                out_path = cmd[cmd.index("-o") + 1]
                with open(out_path, "wb") as f:
                    f.write(oar_bytes)
                return 0

            with mock.patch.object(live, "BIG_OAR", "https://example.invalid/OAR-Furniture_Vault(1X1).tgz"), \
                 mock.patch.object(live, "BIG_OAR_SHA256", expected_sha), \
                 mock.patch.object(live.shutil, "which", return_value="/usr/bin/curl"), \
                 mock.patch.object(live.subprocess, "call", side_effect=fake_curl) as mock_call:
                oar_path, ids_path = live.prefetch_big_oar(cache=cache_dir)

            self.assertEqual(mock_call.call_count, 1)
            self.assertEqual(oar_path, os.path.join(cache_dir, live.BIG_OAR_FILENAME))
            self.assertEqual(ids_path, oar_path + ".ids")
            self.assertTrue(os.path.isfile(oar_path))
            with open(ids_path, encoding="utf-8") as f:
                self.assertEqual(
                    f.read().splitlines(),
                    [
                        "aaaaaaaa-1111-2222-3333-444444444444",
                        "bbbbbbbb-1111-2222-3333-444444444444",
                    ],
                )

            # Second call reuses the verified cached OAR and .ids without re-downloading.
            with mock.patch.object(live, "BIG_OAR", "https://example.invalid/OAR-Furniture_Vault(1X1).tgz"), \
                 mock.patch.object(live, "BIG_OAR_SHA256", expected_sha), \
                 mock.patch.object(live.shutil, "which", return_value="/usr/bin/curl"), \
                 mock.patch.object(live.subprocess, "call") as mock_call_again:
                oar_path2, ids_path2 = live.prefetch_big_oar(cache=cache_dir)

            self.assertEqual((oar_path2, ids_path2), (oar_path, ids_path))
            mock_call_again.assert_not_called()


class MultipartBigOarAndPreflightTests(unittest.TestCase):
    def test_big_oar_part_urls_parsing_and_custom_url_precedence(self):
        base_env = {
            k: v for k, v in os.environ.items()
            if k not in (
                "OPENSIM_BIG_OAR_URL",
                "OPENSIM_BIG_OAR_SHA256",
                "OPENSIM_BIG_OAR_MIRROR_URLS",
                "OPENSIM_BIG_OAR_PART_URLS",
            )
        }
        part_env = dict(
            base_env,
            OPENSIM_BIG_OAR_PART_URLS=(
                " , https://example.invalid/part-aa ,\n"
                "  https://example.invalid/part-ab  \n"
                "https://example.invalid/part-aa, https://example.invalid/part-ac "
            ),
        )
        with mock.patch.dict(os.environ, part_env, clear=True):
            mod = load_live_module("opensim_live_parts")
            self.assertEqual(
                mod.BIG_OAR_PART_URLS,
                (
                    "https://example.invalid/part-aa",
                    "https://example.invalid/part-ab",
                    "https://example.invalid/part-ac",
                ),
            )
            self.assertEqual(mod.resolve_big_oar_part_urls(), mod.BIG_OAR_PART_URLS)
            self.assertIn("OPENSIM_BIG_OAR_PART_URLS", mod.BIG_OAR_FAILURE_REMEDIATION)
            self.assertIn("OPENSIM_BIG_OAR_MIRROR_URLS", mod.BIG_OAR_FAILURE_REMEDIATION)
            self.assertIn("2 GiB", mod.BIG_OAR_FAILURE_REMEDIATION)

        blank_env = dict(base_env, OPENSIM_BIG_OAR_PART_URLS=" , \n  ")
        with mock.patch.dict(os.environ, blank_env, clear=True):
            mod = load_live_module("opensim_live_parts_blank")
            self.assertEqual(mod.BIG_OAR_PART_URLS, ())
            self.assertEqual(mod.resolve_big_oar_part_urls(), ())

        custom_env = dict(
            base_env,
            OPENSIM_BIG_OAR_URL="https://custom.example/other.oar",
            OPENSIM_BIG_OAR_PART_URLS="https://example.invalid/part-aa,https://example.invalid/part-ab",
        )
        with mock.patch.dict(os.environ, custom_env, clear=True):
            mod = load_live_module("opensim_live_parts_custom")
            self.assertEqual(mod.resolve_big_oar_part_urls(), ())

    def test_download_multipart_reassembles_ordered_parts_verifies_sha256_and_removes_stale_ids(self):
        parts = [b"chunk-one-", b"chunk-two-", b"chunk-three"]
        full_payload = b"".join(parts)
        expected_sha = sha256_bytes(full_payload)
        part_urls = [
            "https://example.invalid/oar.tgz.part.aa",
            "https://example.invalid/oar.tgz.part.ab",
            "https://example.invalid/oar.tgz.part.ac",
        ]
        url_to_bytes = dict(zip(part_urls, parts))

        with tempfile.TemporaryDirectory() as tmp:
            dest = os.path.join(tmp, live.BIG_OAR_FILENAME)
            ids_path = dest + ".ids"
            with open(dest, "wb") as f:
                f.write(b"stale-corrupted-cache")
            with open(ids_path, "w", encoding="utf-8") as f:
                f.write("stale-id\n")

            preflighted = []
            downloaded = []

            def fake_run(cmd, **kwargs):
                url = cmd[-1]
                preflighted.append(url)
                return subprocess.CompletedProcess(cmd, 0, stdout="200", stderr="")

            def fake_curl(cmd):
                url = cmd[-1]
                downloaded.append(url)
                out_path = cmd[cmd.index("-o") + 1]
                with open(out_path, "wb") as f:
                    f.write(url_to_bytes[url])
                return 0

            with mock.patch.object(live.shutil, "which", return_value="/usr/bin/curl"), \
                 mock.patch.object(live.subprocess, "run", side_effect=fake_run), \
                 mock.patch.object(live.subprocess, "call", side_effect=fake_curl):
                result = live.download_multipart(part_urls, dest, expected_sha)

            self.assertEqual(result, dest)
            self.assertEqual(preflighted, part_urls)
            self.assertEqual(downloaded, part_urls)
            with open(dest, "rb") as f:
                self.assertEqual(f.read(), full_payload)
            self.assertFalse(os.path.exists(ids_path))
            self.assertEqual(os.listdir(tmp), [live.BIG_OAR_FILENAME])

            # Warm cache reuse skips preflight and download.
            with mock.patch.object(live.shutil, "which", return_value="/usr/bin/curl"), \
                 mock.patch.object(live.subprocess, "run") as mock_run_again, \
                 mock.patch.object(live.subprocess, "call") as mock_call_again:
                result2 = live.download_multipart(part_urls, dest, expected_sha)
            self.assertEqual(result2, dest)
            mock_run_again.assert_not_called()
            mock_call_again.assert_not_called()

    def test_download_multipart_urllib_fallback_reassembles_and_verifies(self):
        parts = [b"urllib-part-1-", b"urllib-part-2"]
        full_payload = b"".join(parts)
        expected_sha = sha256_bytes(full_payload)
        part_urls = [
            "https://example.invalid/part-1",
            "https://example.invalid/part-2",
        ]
        url_to_bytes = dict(zip(part_urls, parts))

        class FakeResponse:
            def __init__(self, data):
                self._pos = 0
                self._data = data

            def read(self, n=-1):
                if self._pos >= len(self._data):
                    return b""
                if n < 0:
                    chunk = self._data[self._pos:]
                    self._pos = len(self._data)
                    return chunk
                chunk = self._data[self._pos:self._pos + n]
                self._pos += len(chunk)
                return chunk

            def __enter__(self):
                return self

            def __exit__(self, *args):
                return False

        with tempfile.TemporaryDirectory() as tmp:
            dest = os.path.join(tmp, live.BIG_OAR_FILENAME)
            with mock.patch.object(live.shutil, "which", return_value=None), \
                 mock.patch.object(
                     live.urllib.request,
                     "urlopen",
                     side_effect=lambda url, timeout=None: FakeResponse(url_to_bytes[url]),
                 ):
                result = live.download_multipart(part_urls, dest, expected_sha)

            self.assertEqual(result, dest)
            with open(dest, "rb") as f:
                self.assertEqual(f.read(), full_payload)
            self.assertEqual(os.listdir(tmp), [live.BIG_OAR_FILENAME])

    def test_download_multipart_preflight_405_falls_through_to_get_download(self):
        parts = [b"part-200-", b"part-405"]
        full_payload = b"".join(parts)
        expected_sha = sha256_bytes(full_payload)
        part_urls = [
            "https://example.invalid/part-1",
            "https://get-only.invalid/part-2",
        ]
        url_to_bytes = dict(zip(part_urls, parts))

        with tempfile.TemporaryDirectory() as tmp:
            dest = os.path.join(tmp, live.BIG_OAR_FILENAME)

            def fake_run(cmd, **kwargs):
                code = "405" if cmd[-1] == part_urls[1] else "200"
                return subprocess.CompletedProcess(cmd, 0, stdout=code, stderr="")

            def fake_curl(cmd):
                out_path = cmd[cmd.index("-o") + 1]
                with open(out_path, "wb") as f:
                    f.write(url_to_bytes[cmd[-1]])
                return 0

            with mock.patch.object(live.shutil, "which", return_value="/usr/bin/curl"), \
                 mock.patch.object(live.subprocess, "run", side_effect=fake_run), \
                 mock.patch.object(live.subprocess, "call", side_effect=fake_curl) as mock_call:
                result = live.download_multipart(part_urls, dest, expected_sha)

            self.assertEqual(result, dest)
            self.assertEqual(mock_call.call_count, 2)
            with open(dest, "rb") as f:
                self.assertEqual(f.read(), full_payload)

    def test_download_multipart_preflight_404_fails_fast_without_downloading_and_leaves_no_temp_files(self):
        expected_sha = sha256_bytes(b"expected-multipart-oar")
        part_urls = [
            "https://example.invalid/part-aa",
            "https://example.invalid/part-ab-missing",
        ]
        with tempfile.TemporaryDirectory() as tmp:
            dest = os.path.join(tmp, live.BIG_OAR_FILENAME)

            def fake_run(cmd, **kwargs):
                code = "404" if cmd[-1] == part_urls[1] else "200"
                return subprocess.CompletedProcess(cmd, 0, stdout=code, stderr="")

            with mock.patch.object(live.shutil, "which", return_value="/usr/bin/curl"), \
                 mock.patch.object(live.subprocess, "run", side_effect=fake_run), \
                 mock.patch.object(live.subprocess, "call") as mock_call:
                with self.assertRaises(SystemExit) as ctx:
                    live.download_multipart(part_urls, dest, expected_sha)

            msg = str(ctx.exception)
            mock_call.assert_not_called()
            self.assertIn("HTTP 404", msg)
            self.assertIn(part_urls[1], msg)
            self.assertIn("OPENSIM_BIG_OAR_PART_URLS", msg)
            self.assertEqual(os.listdir(tmp), [])

    def test_download_multipart_sha256_mismatch_cleans_staging_and_part_files(self):
        expected_sha = sha256_bytes(b"expected-archive-bytes")
        part_urls = [
            "https://example.invalid/part-aa",
            "https://example.invalid/part-ab",
        ]
        with tempfile.TemporaryDirectory() as tmp:
            dest = os.path.join(tmp, live.BIG_OAR_FILENAME)

            def fake_run(cmd, **kwargs):
                return subprocess.CompletedProcess(cmd, 0, stdout="200", stderr="")

            def fake_curl(cmd):
                out_path = cmd[cmd.index("-o") + 1]
                with open(out_path, "wb") as f:
                    f.write(b"tampered-chunk")
                return 0

            with mock.patch.object(live.shutil, "which", return_value="/usr/bin/curl"), \
                 mock.patch.object(live.subprocess, "run", side_effect=fake_run), \
                 mock.patch.object(live.subprocess, "call", side_effect=fake_curl):
                with self.assertRaises(SystemExit) as ctx:
                    live.download_multipart(part_urls, dest, expected_sha)

            self.assertIn("SHA-256 mismatch", str(ctx.exception))
            self.assertFalse(os.path.exists(dest))
            self.assertEqual(os.listdir(tmp), [])

    def test_download_multipart_mid_download_failure_cleans_earlier_part_files(self):
        expected_sha = sha256_bytes(b"expected-archive-bytes")
        part_urls = [
            "https://example.invalid/part-aa",
            "https://example.invalid/part-ab",
        ]
        with tempfile.TemporaryDirectory() as tmp:
            dest = os.path.join(tmp, live.BIG_OAR_FILENAME)

            def fake_run(cmd, **kwargs):
                return subprocess.CompletedProcess(cmd, 0, stdout="200", stderr="")

            def fake_curl(cmd):
                out_path = cmd[cmd.index("-o") + 1]
                if cmd[-1] == part_urls[0]:
                    with open(out_path, "wb") as f:
                        f.write(b"good-first-part")
                    return 0
                with open(out_path, "wb") as f:
                    f.write(b"partial-second-part")
                return 28

            with mock.patch.object(live.shutil, "which", return_value="/usr/bin/curl"), \
                 mock.patch.object(live.subprocess, "run", side_effect=fake_run), \
                 mock.patch.object(live.subprocess, "call", side_effect=fake_curl), \
                 mock.patch.object(live.time, "sleep"):
                with self.assertRaises(SystemExit) as ctx:
                    live.download_multipart(part_urls, dest, expected_sha)

            self.assertIn("curl exit 28", str(ctx.exception))
            self.assertFalse(os.path.exists(dest))
            self.assertEqual(os.listdir(tmp), [])

    def test_check_big_oar_source_passes_for_cache_mirror_405_and_all_parts(self):
        payload = b"cached-big-oar"
        digest = sha256_bytes(payload)

        # 1) Verified cached file passes without any network preflight.
        with tempfile.TemporaryDirectory() as tmp:
            dest = os.path.join(tmp, live.BIG_OAR_FILENAME)
            with open(dest, "wb") as f:
                f.write(payload)
            with mock.patch.object(live, "BIG_OAR_SHA256", digest), \
                 mock.patch.object(live, "preflight_url_status") as mock_preflight:
                self.assertTrue(live.check_big_oar_source(cache=tmp))
            mock_preflight.assert_not_called()

        # 2) Cold cache with reachable mirror (200) or HEAD-blocking mirror (405) passes.
        for status_code in (200, 405):
            with self.subTest(mirror_status=status_code), tempfile.TemporaryDirectory() as tmp:
                mirror = "https://mirror.invalid/OAR-Furniture_Vault(1X1).tgz"
                with mock.patch.object(live, "BIG_OAR", live.DEFAULT_BIG_OAR), \
                     mock.patch.object(live, "BIG_OAR_MIRROR_URLS", (mirror,)), \
                     mock.patch.object(live, "BIG_OAR_PART_URLS", ()), \
                     mock.patch.object(live, "BIG_OAR_SHA256", digest), \
                     mock.patch.object(live, "preflight_url_status", return_value=status_code) as mock_preflight:
                    self.assertTrue(live.check_big_oar_source(cache=tmp))
                mock_preflight.assert_called_once_with(mirror)

        # 3) Cold cache with all configured part URLs passing preflight (200 / 405) passes.
        with tempfile.TemporaryDirectory() as tmp:
            parts = (
                "https://example.invalid/part-aa",
                "https://example.invalid/part-ab",
            )
            statuses = {parts[0]: 200, parts[1]: 405}
            with mock.patch.object(live, "BIG_OAR", live.DEFAULT_BIG_OAR), \
                 mock.patch.object(live, "BIG_OAR_MIRROR_URLS", ()), \
                 mock.patch.object(live, "BIG_OAR_PART_URLS", parts), \
                 mock.patch.object(live, "BIG_OAR_SHA256", digest), \
                 mock.patch.object(live, "preflight_url_status", side_effect=lambda u: statuses[u]) as mock_preflight:
                self.assertTrue(live.check_big_oar_source(cache=tmp))
            self.assertEqual([c.args[0] for c in mock_preflight.call_args_list], list(parts))

    def test_check_big_oar_source_fails_fast_with_remediation_when_unreachable_or_part_missing(self):
        digest = sha256_bytes(b"expected-big-oar")

        # 1) Cold cache and HTTP 404 on default release URL fails fast with remediation.
        with tempfile.TemporaryDirectory() as tmp:
            with mock.patch.object(live, "BIG_OAR", live.DEFAULT_BIG_OAR), \
                 mock.patch.object(live, "BIG_OAR_MIRROR_URLS", ()), \
                 mock.patch.object(live, "BIG_OAR_PART_URLS", ()), \
                 mock.patch.object(live, "BIG_OAR_SHA256", digest), \
                 mock.patch.object(live, "preflight_url_status", return_value=404):
                with self.assertRaises(SystemExit) as ctx:
                    live.check_big_oar_source(cache=tmp)
            msg = str(ctx.exception)
            self.assertIn("HTTP 404", msg)
            self.assertIn(live.BIG_OAR_FAILURE_REMEDIATION, msg)

        # 2) Cold cache with one missing part URL and unreachable default fails fast.
        with tempfile.TemporaryDirectory() as tmp:
            parts = (
                "https://example.invalid/part-aa",
                "https://example.invalid/part-ab-missing",
            )
            statuses = {
                parts[0]: 200,
                parts[1]: 404,
                live.DEFAULT_BIG_OAR: 404,
            }
            with mock.patch.object(live, "BIG_OAR", live.DEFAULT_BIG_OAR), \
                 mock.patch.object(live, "BIG_OAR_MIRROR_URLS", ()), \
                 mock.patch.object(live, "BIG_OAR_PART_URLS", parts), \
                 mock.patch.object(live, "BIG_OAR_SHA256", digest), \
                 mock.patch.object(live, "preflight_url_status", side_effect=lambda u: statuses[u]):
                with self.assertRaises(SystemExit) as ctx:
                    live.check_big_oar_source(cache=tmp)
            msg = str(ctx.exception)
            self.assertIn(parts[1], msg)
            self.assertIn("HTTP 404", msg)
            self.assertIn(live.BIG_OAR_FAILURE_REMEDIATION, msg)

        # 3) Corrupted cached archive with unreachable remote fails fast.
        with tempfile.TemporaryDirectory() as tmp:
            dest = os.path.join(tmp, live.BIG_OAR_FILENAME)
            with open(dest, "wb") as f:
                f.write(b"corrupted-cache-bytes")
            with mock.patch.object(live, "BIG_OAR", live.DEFAULT_BIG_OAR), \
                 mock.patch.object(live, "BIG_OAR_MIRROR_URLS", ()), \
                 mock.patch.object(live, "BIG_OAR_PART_URLS", ()), \
                 mock.patch.object(live, "BIG_OAR_SHA256", digest), \
                 mock.patch.object(live, "preflight_url_status", return_value=None):
                with self.assertRaises(SystemExit) as ctx:
                    live.check_big_oar_source(cache=tmp)
            msg = str(ctx.exception)
            self.assertIn("unreachable", msg)
            self.assertIn(live.BIG_OAR_FAILURE_REMEDIATION, msg)


class WorkloadSamplesTests(unittest.TestCase):
    def test_samples_cli_defaults_to_one_and_rejects_non_positive_values(self):
        default_args = live.build_arg_parser().parse_args(["--profile", "sparse-baseline"])
        self.assertEqual(default_args.samples, 1)

        multi_args = live.build_arg_parser().parse_args(["--profile", "sparse-baseline", "--samples", "3"])
        self.assertEqual(multi_args.samples, 3)

        with self.assertRaises(SystemExit):
            live.build_arg_parser().parse_args(["--profile", "sparse-baseline", "--samples", "abc"])

        for bad in (0, -1, True):
            with self.subTest(bad=bad):
                bad_args = live.build_arg_parser().parse_args(["--profile", "sparse-baseline"])
                bad_args.samples = bad
                with self.assertRaises(SystemExit):
                    live.run_workload_profile("sparse-baseline", bad_args)

    def test_run_workload_profile_boots_opensim_once_and_writes_per_sample_reports(self):
        with tempfile.TemporaryDirectory() as tmp:
            work_dir = os.path.join(tmp, "work")
            report_dir = os.path.join(tmp, "reports")
            args = live.build_arg_parser().parse_args([
                "--profile", "sparse-baseline",
                "--samples", "3",
                "--report-dir", report_dir,
            ])

            fake_sim = mock.MagicMock()
            fake_sim.logfile = os.path.join(work_dir, "opensim.log")
            live_test_reports = []

            def fake_gradle(*gargs, env=None):
                if ":mockgrid:runOar" in gargs:
                    return 0
                if ":core:liveTest" in gargs:
                    report_path = env["OPENSIM_WORKLOAD_REPORT"]
                    live_test_reports.append(report_path)
                    sample_idx = len(live_test_reports)
                    with open(report_path, "w", encoding="utf-8") as fh:
                        fh.write(
                            f'{{"profile": "sparse-baseline", "heapDeltaMb": {1.0 + sample_idx}}}\n'
                        )
                    return 0
                raise AssertionError(f"Unexpected gradle invocation: {gargs}")

            with mock.patch.object(live, "OpenSim", return_value=fake_sim) as mock_opensim, \
                 mock.patch.object(live, "gradle", side_effect=fake_gradle):
                rc, report_path, reports_data = live.run_workload_profile(
                    "sparse-baseline",
                    args,
                    work_dir=work_dir,
                )

            self.assertEqual(rc, 0)
            mock_opensim.assert_called_once()
            fake_sim.boot.assert_called_once()
            fake_sim.stop.assert_called_once()
            expected_dir = os.path.join(report_dir, "sparse-baseline")
            expected_paths = [
                os.path.join(expected_dir, f"sample-{idx}.json")
                for idx in range(1, 4)
            ]
            self.assertEqual(live_test_reports, expected_paths)
            self.assertEqual(report_path, expected_dir)
            self.assertEqual([d["heapDeltaMb"] for d in reports_data], [2.0, 3.0, 4.0])
            for path in expected_paths:
                self.assertTrue(os.path.isfile(path))
            self.assertFalse(os.path.exists(os.path.join(report_dir, "sparse-baseline.json")))

    def test_run_workload_profile_single_sample_preserves_legacy_filename_and_stops_on_failure(self):
        with tempfile.TemporaryDirectory() as tmp:
            work_dir = os.path.join(tmp, "work-single")
            report_dir = os.path.join(tmp, "reports-single")
            args = live.build_arg_parser().parse_args([
                "--profile", "sparse-baseline",
                "--report-dir", report_dir,
            ])

            fake_sim = mock.MagicMock()
            fake_sim.logfile = os.path.join(work_dir, "opensim.log")
            live_test_reports = []

            def fake_gradle(*gargs, env=None):
                if ":mockgrid:runOar" in gargs:
                    return 0
                report_path = env["OPENSIM_WORKLOAD_REPORT"]
                live_test_reports.append(report_path)
                with open(report_path, "w", encoding="utf-8") as fh:
                    fh.write('{"profile": "sparse-baseline", "heapDeltaMb": 2.5}\n')
                return 0

            with mock.patch.object(live, "OpenSim", return_value=fake_sim), \
                 mock.patch.object(live, "gradle", side_effect=fake_gradle):
                rc, report_path, report_data = live.run_workload_profile(
                    "sparse-baseline",
                    args,
                    work_dir=work_dir,
                )

            expected_path = os.path.join(report_dir, "sparse-baseline.json")
            self.assertEqual(rc, 0)
            self.assertEqual(live_test_reports, [expected_path])
            self.assertEqual(report_path, expected_path)
            self.assertEqual(report_data, {"profile": "sparse-baseline", "heapDeltaMb": 2.5})

        # Failure on sample 2 stops early without running sample 3.
        with tempfile.TemporaryDirectory() as tmp:
            work_dir = os.path.join(tmp, "work-fail")
            report_dir = os.path.join(tmp, "reports-fail")
            args = live.build_arg_parser().parse_args([
                "--profile", "sparse-baseline",
                "--samples", "3",
                "--report-dir", report_dir,
            ])

            fake_sim = mock.MagicMock()
            fake_sim.logfile = os.path.join(work_dir, "opensim.log")
            calls = []

            def fake_gradle_fail(*gargs, env=None):
                if ":mockgrid:runOar" in gargs:
                    return 0
                calls.append(env["OPENSIM_WORKLOAD_REPORT"])
                return 0 if len(calls) == 1 else 2

            with mock.patch.object(live, "OpenSim", return_value=fake_sim), \
                 mock.patch.object(live, "gradle", side_effect=fake_gradle_fail):
                rc, _, _ = live.run_workload_profile("sparse-baseline", args, work_dir=work_dir)

            self.assertEqual(rc, 2)
            self.assertEqual(len(calls), 2)
            fake_sim.boot.assert_called_once()
            fake_sim.stop.assert_called_once()


class OpenSimDistSetupTests(unittest.TestCase):
    def test_resolve_dist_prints_and_writes_github_output(self):
        with tempfile.TemporaryDirectory() as tmp:
            github_output = os.path.join(tmp, "github_output.txt")
            stdout_lines = []
            with mock.patch.object(live, "CACHE", tmp), \
                 mock.patch.dict(os.environ, {"GITHUB_OUTPUT": github_output}), \
                 mock.patch("builtins.print", side_effect=lambda *args, **kwargs: stdout_lines.append(" ".join(str(a) for a in args))):
                rc = live.main(["--resolve-dist"])

            self.assertEqual(rc, 0)
            expected_archive = os.path.join(tmp, f"opensim-{live.VERSION}.zip")
            expected_lines = [
                f"version={live.VERSION}",
                f"sha256={live.DEFAULT_DIST_SHA256}",
                f"cache_key=opensim-dist-{live.VERSION}-r04ca1d9-{live.DEFAULT_DIST_SHA256[:8]}",
                f"archive_path={expected_archive}",
            ]
            self.assertEqual(stdout_lines, expected_lines)
            with open(github_output, encoding="utf-8") as fh:
                self.assertEqual(fh.read().splitlines(), expected_lines)

    def test_resolve_dist_rejects_invalid_sha256(self):
        with self.assertRaises(SystemExit) as ctx:
            live.resolve_dist_metadata(dist_sha256="not-a-valid-sha256")
        self.assertIn("missing or invalid expected SHA-256", str(ctx.exception))

    def test_prepare_dist_verifies_cache_hit_without_downloading(self):
        payload = b"valid cached opensim zip bytes"
        digest = sha256_bytes(payload)
        with tempfile.TemporaryDirectory() as tmp:
            archive = os.path.join(tmp, f"opensim-{live.VERSION}.zip")
            with open(archive, "wb") as fh:
                fh.write(payload)

            with mock.patch.object(live, "CACHE", tmp), \
                 mock.patch.object(live, "DIST_SHA256", digest), \
                 mock.patch.object(live.shutil, "which", return_value="/usr/bin/curl"), \
                 mock.patch.object(live.subprocess, "call") as mock_call, \
                 mock.patch.object(live.urllib.request, "urlopen") as mock_urlopen, \
                 mock.patch.object(live, "need") as mock_need:
                rc = live.main(["--prepare-dist"])

            self.assertEqual(rc, 0)
            mock_call.assert_not_called()
            mock_urlopen.assert_not_called()
            mock_need.assert_not_called()

    def test_prepare_dist_downloads_on_cache_miss(self):
        payload = b"fresh opensim dist archive"
        digest = sha256_bytes(payload)
        with tempfile.TemporaryDirectory() as tmp:
            archive = os.path.join(tmp, f"opensim-{live.VERSION}.zip")

            def fake_curl(cmd):
                out_path = cmd[cmd.index("-o") + 1]
                with open(out_path, "wb") as fh:
                    fh.write(payload)
                return 0

            with mock.patch.object(live, "CACHE", tmp), \
                 mock.patch.object(live, "DIST_SHA256", digest), \
                 mock.patch.object(live.shutil, "which", return_value="/usr/bin/curl"), \
                 mock.patch.object(live, "preflight_url_status", return_value=200), \
                 mock.patch.object(live.subprocess, "call", side_effect=fake_curl) as mock_call, \
                 mock.patch.object(live, "need") as mock_need:
                rc = live.main(["--prepare-dist"])

            self.assertEqual(rc, 0)
            self.assertEqual(mock_call.call_count, 1)
            mock_need.assert_not_called()
            with open(archive, "rb") as fh:
                self.assertEqual(fh.read(), payload)

    def test_prepare_dist_redownloads_on_sha256_mismatch(self):
        good_payload = b"authentic opensim dist archive"
        good_digest = sha256_bytes(good_payload)
        with tempfile.TemporaryDirectory() as tmp:
            archive = os.path.join(tmp, f"opensim-{live.VERSION}.zip")
            with open(archive, "wb") as fh:
                fh.write(b"corrupted cached opensim zip")

            def fake_curl(cmd):
                out_path = cmd[cmd.index("-o") + 1]
                with open(out_path, "wb") as fh:
                    fh.write(good_payload)
                return 0

            with mock.patch.object(live, "CACHE", tmp), \
                 mock.patch.object(live, "DIST_SHA256", good_digest), \
                 mock.patch.object(live.shutil, "which", return_value="/usr/bin/curl"), \
                 mock.patch.object(live, "preflight_url_status", return_value=200), \
                 mock.patch.object(live.subprocess, "call", side_effect=fake_curl) as mock_call:
                result = live.prepare_dist(cache=tmp)

            self.assertEqual(result, archive)
            self.assertEqual(mock_call.call_count, 1)
            with open(archive, "rb") as fh:
                self.assertEqual(fh.read(), good_payload)


if __name__ == "__main__":
    unittest.main()
