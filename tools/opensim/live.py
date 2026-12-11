#!/usr/bin/env python3
"""
Automated live tests against a REAL OpenSim, no manual steps.

    python3 tools/opensim/live.py                  # generated OAR: login, terrain, prims, mesh, sculpt, textures, particles
    python3 tools/opensim/live.py --include-probes # also run experimental simulator probes (e.g. MaterialIdsOpenSimLiveTest)
    python3 tools/opensim/live.py --big            # also downloads (cached) and loads a real-world OAR, then runs the big-content test
    python3 tools/opensim/live.py --keep           # leave OpenSim running afterwards (default port 9002), for poking at it
    python3 tools/opensim/live.py --oar PATH       # additionally load your own OAR (.oar / .tgz) and run the big-content test on it

What it does: downloads OpenSim 0.9.3.0 (cached in ~/.cache/linkpoint-opensim) and verifies its SHA-256 digest,
configures a standalone grid (default login port 9002 / UDP 9100 / neighbour UDP 9101), answers the first-run prompts,
creates the accounts "Linky Tester" and "Linky Friend", builds a test OAR with `./gradlew --no-daemon :mockgrid:runOar`,
loads it, runs the stable OpenSim live suites through Gradle, then stops OpenSim. Exit code = test result.

Needs: python3, java 17+, curl, unzip, .NET 8 runtime (`dotnet`) and libgdiplus
(Debian/Ubuntu: apt-get install -y dotnet-sdk-8.0 libgdiplus).
"""
import argparse, hashlib, os, re, shutil, subprocess, sys, tarfile, time, urllib.request, zipfile

ROOT = os.path.abspath(os.path.join(os.path.dirname(__file__), "..", ".."))
CACHE = os.path.expanduser("~/.cache/linkpoint-opensim")
WORK = os.environ.get("OPENSIM_WORK", "/tmp/linkpoint-opensim")
VERSION = "0.9.3.0"
DIST = os.environ.get("OPENSIM_DIST_URL", "https://github.com/opensim/opensim/releases/download/r04ca1d9/LastDotNetBuild.zip")
DIST_SHA256 = os.environ.get("OPENSIM_DIST_SHA256", "e224f9bb3009e5b4df1f01002c7e04925cec0777d8142784fbe861a227efe1ac")
BIG_OAR = os.environ.get("OPENSIM_BIG_OAR_URL", "https://www.outworldz.com/cgi/sculpt-save.plx?File=/Sculpts/cgi/files/OAR-Furniture_Vault(1X1).tgz")
BIG_OAR_SHA256 = os.environ.get("OPENSIM_BIG_OAR_SHA256", "497ff7cba7e5e2db0e40195ab0a80e5488839948848e6a6f32c8f4e618643b88")
LOGIN_PORT = int(os.environ.get("OPENSIM_LOGIN_PORT", "9002"))
UDP_PORT = int(os.environ.get("OPENSIM_UDP_PORT", "9100"))
NEIGHBOUR_UDP = int(os.environ.get("OPENSIM_NEIGHBOUR_UDP_PORT", "9101"))
REGION = "Test Isle"
NEIGHBOUR = "Neighbour Isle"  # east of REGION: real teleport and border-crossing tests
USER, PASSWORD = "Linky Tester", "testpass1"
USER2, PASSWORD2 = "Linky Friend", "testpass2"  # second avatar: IM, friend and teleport offers, radar
STABLE_LIVE_TESTS = [
    "app.linkpoint.core.OpenSimLiveTest",
    "app.linkpoint.core.OpenSimLiveSessionTest",
    "app.linkpoint.core.OpenSimLiveSocialTest",
]
PROBE_LIVE_TESTS = [
    "app.linkpoint.core.MaterialIdsOpenSimLiveTest",
]

def log(*a): print("[live]", *a, flush=True)

def need(cmd, hint):
    if not shutil.which(cmd): sys.exit(f"missing '{cmd}': {hint}")

def sha256_file(path):
    h = hashlib.sha256()
    with open(path, "rb") as f:
        while True:
            chunk = f.read(1 << 20)
            if not chunk:
                break
            h.update(chunk)
    return h.hexdigest()

def verify_sha256(path, expected_sha256):
    actual = sha256_file(path)
    if actual.lower() != expected_sha256.lower():
        try:
            os.remove(path)
        except OSError:
            pass
        sys.exit(f"checksum mismatch for {path}: expected {expected_sha256}, got {actual} (corrupted file removed)")
    log(f"verified SHA-256 ({actual[:12]}...) for {os.path.basename(path)}")

def download(url, dest, expected_sha256=None):
    if os.path.exists(dest) and os.path.getsize(dest) > 0:
        if expected_sha256:
            verify_sha256(dest, expected_sha256)
        return dest
    os.makedirs(os.path.dirname(dest), exist_ok=True)
    log("downloading", url); tmp = dest + ".part"
    # curl honours the proxy settings of sandboxes and CI (urllib can ignore them and hang).
    try:
        if shutil.which("curl"):
            if subprocess.call(["curl", "-fsSL", "--retry", "3", "-m", "1800", "-o", tmp, url]) != 0:
                sys.exit(f"download failed: {url}")
        else:
            with urllib.request.urlopen(url, timeout=120) as r, open(tmp, "wb") as f:
                shutil.copyfileobj(r, f, 1 << 20)
        if expected_sha256:
            verify_sha256(tmp, expected_sha256)
        os.rename(tmp, dest)
    except BaseException:
        if os.path.exists(tmp):
            try:
                os.remove(tmp)
            except OSError:
                pass
        raise
    return dest

def _replace_ini(text, pattern, repl, label, count=0, flags=0):
    updated, n = re.subn(pattern, repl, text, count=count, flags=flags)
    if n == 0:
        raise RuntimeError(f"OpenSim config template mismatch: expected pattern for {label} ({pattern!r})")
    return updated

def validate_ports(login_port, udp_port, neighbour_udp):
    for name, port in (("login port", login_port), ("UDP port", udp_port), ("neighbour UDP port", neighbour_udp)):
        if not (1 <= port <= 65535):
            sys.exit(f"invalid {name}: {port} (must be 1..65535)")
    if udp_port == neighbour_udp:
        sys.exit(f"UDP port and neighbour UDP port must differ (both {udp_port})")

def resolve_test_selection(tests_arg, include_probes):
    if tests_arg:
        selected = list(tests_arg)
    else:
        selected = list(STABLE_LIVE_TESTS)
        if include_probes:
            selected.extend(PROBE_LIVE_TESTS)
    enable_material_probe = include_probes or any("MaterialIds" in t for t in selected)
    return selected, enable_material_probe

class OpenSim:
    def __init__(self, work=WORK, cache=CACHE, login_port=LOGIN_PORT, udp_port=UDP_PORT, neighbour_udp=NEIGHBOUR_UDP):
        self.work = work
        self.cache = cache
        self.login_port = login_port
        self.udp_port = udp_port
        self.neighbour_udp = neighbour_udp
        self.bin = os.path.join(self.work, "opensim", "bin")
        self.logfile = os.path.join(self.work, "opensim.log")
        self.proc = None
        self._log_fp = None
        self.pos = 0

    def configure(self):
        archive = download(DIST, os.path.join(self.cache, f"opensim-{VERSION}.zip"), expected_sha256=DIST_SHA256)
        with zipfile.ZipFile(archive) as z:
            z.extractall(self.work)
        if not os.path.exists(self.bin) and os.path.exists(os.path.join(self.work, "bin")):
            self.bin = os.path.join(self.work, "bin")
        b = self.bin
        shutil.copy(f"{b}/OpenSim.ini.example", f"{b}/OpenSim.ini")
        shutil.copy(f"{b}/config-include/StandaloneCommon.ini.example", f"{b}/config-include/StandaloneCommon.ini")
        with open(f"{b}/OpenSim.ini", encoding="utf-8") as f:
            ini = f.read()
        ini = _replace_ini(
            ini,
            r'^\s*;*\s*Include-Architecture = "config-include/Standalone\.ini"',
            '    Include-Architecture = "config-include/Standalone.ini"',
            "Include-Architecture",
            flags=re.M,
        )
        ini = _replace_ini(
            ini,
            r'PublicPort = "9000"',
            f'PublicPort = "{self.login_port}"',
            "PublicPort",
        )
        ini = _replace_ini(
            ini,
            r'^\s*;*\s*http_listener_port = 9000',
            f'    http_listener_port = {self.login_port}',
            "http_listener_port",
            flags=re.M,
        )
        # Profiles: without a profile service OpenSim never answers AvatarPropertiesRequest.
        ini = _replace_ini(
            ini,
            r'^\s*;+\s*ProfileServiceURL = .*$',
            f'  ProfileServiceURL = "http://127.0.0.1:{self.login_port}"',
            "ProfileServiceURL",
            count=1,
            flags=re.M,
        )
        with open(f"{b}/OpenSim.ini", "w", encoding="utf-8") as f:
            f.write(ini)
        with open(f"{b}/config-include/StandaloneCommon.ini", encoding="utf-8") as f:
            common = f.read()
        # A default region is what gives new accounts a home ("Unable to set home for account" otherwise): teleport home needs one.
        common = _replace_ini(
            common,
            r'^\s*Region_Welcome_Area = .*$',
            f'    Region_{REGION.replace(" ", "_")} = "DefaultRegion, DefaultHGRegion, FallbackRegion"',
            "Region_Welcome_Area",
            count=1,
            flags=re.M,
        )
        common = _replace_ini(
            common,
            r'(\[UserProfilesService\]\s*(?:;[^\n]*\n\s*)*)Enabled = false',
            r'\1Enabled = true',
            "UserProfilesService Enabled",
            count=1,
        )
        with open(f"{b}/config-include/StandaloneCommon.ini", "w", encoding="utf-8") as f:
            f.write(common)
        os.makedirs(f"{b}/Regions", exist_ok=True)
        with open(f"{b}/Regions/Regions.ini", "w", encoding="utf-8") as f:
            f.write(
                f"[{REGION}]\nRegionUUID = 11111111-2222-3333-4444-aaaaaaaaaaaa\nLocation = 1000,1000\nSizeX = 256\nSizeY = 256\n"
                f"InternalAddress = 0.0.0.0\nInternalPort = {self.udp_port}\nAllowAlternatePorts = False\nExternalHostName = 127.0.0.1\n\n"
                f"[{NEIGHBOUR}]\nRegionUUID = 11111111-2222-3333-4444-bbbbbbbbbbbb\nLocation = 1001,1000\nSizeX = 256\nSizeY = 256\n"
                f"InternalAddress = 0.0.0.0\nInternalPort = {self.neighbour_udp}\nAllowAlternatePorts = False\nExternalHostName = 127.0.0.1\n")

    def start(self):
        self._log_fp = open(self.logfile, "w", encoding="utf-8")
        try:
            self.proc = subprocess.Popen(
                ["dotnet", "OpenSim.dll", "-console=basic"],
                cwd=self.bin,
                stdin=subprocess.PIPE,
                stdout=self._log_fp,
                stderr=subprocess.STDOUT,
                text=True,
                bufsize=1,
            )
        except Exception:
            self._log_fp.close()
            self._log_fp = None
            raise

    def text(self):
        with open(self.logfile, encoding="utf-8", errors="replace") as f:
            return f.read()

    def send(self, line): self.proc.stdin.write(line + "\n"); self.proc.stdin.flush()

    # Answers to the console's interactive prompts, matched against the end of the log.
    PROMPTS = [(r"existing estate \(yes/no\)\? \[.*\]: $", "yes"), (r"[Nn]ame of estate to join.*: $", "Test Estate"),
               (r"New estate name \[.*\]: $", "Test Estate"), (r"Estate owner first name \[.*\]: $", "Test"),
               (r"Estate owner last name \[.*\]: $", "Owner"), (r"Password: $", "ownerpass"), (r"Email: $", "owner@example.com"),
               (r"User ID \(.*\) ?\[.*\]: $", ""), (r"User ID \[.*\]: $", ""), (r"Model name \[.*\]: $", ""), (r"Estate name to join \[.*\]: $", "Test Estate")]

    def wait(self, pattern, timeout=300, what=None):
        """Wait for a regex in new log output, answering known prompts as they appear."""
        end = time.time() + timeout; rx = re.compile(pattern)
        while time.time() < end:
            if self.proc.poll() is not None: sys.exit(f"OpenSim exited early (code {self.proc.returncode}); see {self.logfile}\n" + self.text()[-1500:])
            t = self.text()[self.pos:]
            m = rx.search(t)
            if m: self.pos += m.end(); return
            for p, ans in self.PROMPTS:
                if re.search(p, t[-200:]):
                    self.pos += len(t)  # consume exactly the prompt just answered; later output stays unread
                    self.send(ans); time.sleep(0.3)
                    break
            time.sleep(0.3)
        sys.exit(f"timed out waiting for {what or pattern}; see {self.logfile}\n" + self.text()[-1500:])

    def boot(self):
        self.start(); self.wait(r"Region \((?:%s|%s|root)\) # " % (re.escape(REGION), re.escape(NEIGHBOUR)), 300, "OpenSim console")
        log("OpenSim is up")
        self.send(f"create user {USER} {PASSWORD} linky@example.com"); self.wait(r"created successfully", 60, "account creation")
        log("account created:", USER)
        self.send(f"create user {USER2} {PASSWORD2} friend@example.com"); self.wait(r"created successfully", 60, "second account creation")
        log("account created:", USER2)

    def load_oar(self, path, merge):
        flags = "--merge --force-parcels" if merge else "--force-terrain --force-parcels"  # parcels carry the music/media settings
        self.send(f'change region "{REGION}"'); self.send(f'load oar {flags} "{path}"')
        self.wait(r"Successfully loaded archive", 900, "OAR load")
        m = re.findall(r"Loaded (\d+) scene objects", self.text()); log("OAR loaded:", path, f"({m[-1]} objects)" if m else "")
        time.sleep(3)

    def stop(self):
        try:
            if self.proc and self.proc.poll() is None:
                try:
                    self.send("quit")
                    self.proc.wait(30)
                except Exception:
                    self.proc.kill()
                    self.proc.wait(5)
        finally:
            if self.proc and self.proc.stdin and not self.proc.stdin.closed:
                try:
                    self.proc.stdin.close()
                except OSError:
                    pass
            if self._log_fp is not None:
                try:
                    self._log_fp.close()
                except OSError:
                    pass
                self._log_fp = None

def gradle(*args, env=None):
    return subprocess.call([os.path.join(ROOT, "gradlew"), "--no-daemon", *args], cwd=ROOT, env=dict(os.environ, **(env or {})))

def oar_asset_ids(path):
    """Ids of assets a .tgz/.oar actually contains (archives often omit assets they reference); cached next to the file."""
    out = path + ".ids"
    if not os.path.exists(out):
        log("indexing archive assets (once)"); ids = set()
        with tarfile.open(path, "r:gz") as t:
            for m in t:
                if m.name.startswith("assets/"): ids.add(os.path.basename(m.name).split("_")[0])
        with open(out, "w", encoding="utf-8") as f:
            f.write("\n".join(sorted(ids)))
    return out

def build_arg_parser():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--tests", action="append", help="Gradle --tests pattern to run; may be repeated (default: stable OpenSim live suites)")
    ap.add_argument("--include-probes", action="store_true", help="include experimental simulator probes (such as MaterialIdsOpenSimLiveTest) and set OPENSIM_PROBE_MATERIALS=1")
    ap.add_argument("--no-tests", action="store_true", help="only boot and populate OpenSim (implies --keep), for poking at it by hand")
    ap.add_argument("--big", action="store_true")
    ap.add_argument("--keep", action="store_true")
    ap.add_argument("--oar")
    ap.add_argument("--login-port", type=int, default=LOGIN_PORT, help=f"OpenSim HTTP login port (default: {LOGIN_PORT}, env OPENSIM_LOGIN_PORT)")
    ap.add_argument("--udp-port", type=int, default=UDP_PORT, help=f"Primary region UDP port (default: {UDP_PORT}, env OPENSIM_UDP_PORT)")
    ap.add_argument("--neighbour-udp-port", type=int, default=NEIGHBOUR_UDP, help=f"Neighbour region UDP port (default: {NEIGHBOUR_UDP}, env OPENSIM_NEIGHBOUR_UDP_PORT)")
    ap.add_argument("--meshes", default="1200")
    ap.add_argument("--textures", default="400")
    ap.add_argument("--sculpts", default="100")
    return ap

def main(argv=None):
    a = build_arg_parser().parse_args(argv)
    validate_ports(a.login_port, a.udp_port, a.neighbour_udp_port)
    need("dotnet", ".NET 8 runtime, e.g. apt-get install -y dotnet-sdk-8.0"); need("java", "JDK 17+")
    if sys.platform.startswith("linux"):
        if subprocess.run("PATH=$PATH:/usr/sbin ldconfig -p | grep -q gdiplus", shell=True).returncode != 0:
            sys.exit("missing libgdiplus (apt-get install -y libgdiplus); OpenSim cannot start without it")
    shutil.rmtree(WORK, ignore_errors=True); os.makedirs(WORK)
    gen = os.path.join(WORK, "linkpoint-test.oar")
    if gradle("-q", ":mockgrid:runOar", f"--args={gen}") != 0: sys.exit("could not build the test OAR")
    sim = OpenSim(work=WORK, cache=CACHE, login_port=a.login_port, udp_port=a.udp_port, neighbour_udp=a.neighbour_udp_port)
    sim.configure(); rc = 1
    selected_tests, enable_material_probe = resolve_test_selection(a.tests, a.include_probes)
    env = {
        "OPENSIM_LOGIN_URL": f"http://127.0.0.1:{a.login_port}/",
        "OPENSIM_USER": USER,
        "OPENSIM_PASSWORD": PASSWORD,
        "OPENSIM_REGION": REGION,
        "OPENSIM_NEIGHBOUR": NEIGHBOUR,
        "OPENSIM_PROFILES": "1",
        "OPENSIM_HOME": "1",
        "OPENSIM_USER2": USER2,
        "OPENSIM_PASSWORD2": PASSWORD2,
    }
    if enable_material_probe:
        env["OPENSIM_PROBE_MATERIALS"] = "1"
    try:
        sim.boot(); sim.load_oar(gen, merge=True)
        rc = 0 if a.no_tests else gradle(":core:test", "--rerun", *[x for t in selected_tests for x in ("--tests", t)], "-i", env=env)  # prints LIVE lines
        big = a.oar
        if a.big and not big:
            big = download(BIG_OAR, os.path.join(CACHE, "OAR-Furniture_Vault(1X1).tgz"), expected_sha256=BIG_OAR_SHA256)
        if big and rc == 0:
            sim.load_oar(big, merge=False)
            ids = oar_asset_ids(big) if big.endswith((".tgz", ".gz", ".oar")) else None
            e2 = dict(env, OPENSIM_BIG="1", MESHES=a.meshes, TEXTURES=a.textures, SCULPTS=a.sculpts, **({"OPENSIM_ASSET_IDS": ids} if ids else {}))
            rc = gradle(":core:test", "--rerun", "--tests", "app.linkpoint.core.OpenSimLiveTest.realWorldContentSummary", "-i", env=e2)
    finally:
        if a.keep or a.no_tests: log(f"leaving OpenSim running: login http://127.0.0.1:{a.login_port}/  user '{USER}' / '{PASSWORD}'  log {sim.logfile}")
        else: sim.stop()
    log("RESULT:", "PASS" if rc == 0 else "FAIL"); sys.exit(rc)

if __name__ == "__main__": main()
