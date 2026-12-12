#!/usr/bin/env python3
"""
Automated live tests against a REAL OpenSim, no manual steps.

    python3 tools/opensim/live.py            # generated OAR: login, terrain, prims, mesh, sculpt, textures, particles
    python3 tools/opensim/live.py --big      # also downloads (cached, 770 MB) and loads a real-world OAR, then runs the big-content test
    python3 tools/opensim/live.py --keep     # leave OpenSim running afterwards (port 9002), for poking at it
    python3 tools/opensim/live.py --oar PATH # additionally load your own OAR (.oar / .tgz) and run the big-content test on it

What it does: downloads OpenSim 0.9.3.0 (cached in ~/.cache/linkpoint-opensim), configures a standalone grid on login
port 9002 / UDP 9100, answers the first-run prompts, creates the account "Linky Tester" / "testpass1", builds a test OAR with
`./gradlew :mockgrid:runOar`, loads it, runs `OpenSimLiveTest` through Gradle, then stops OpenSim. Exit code = test result.

Needs: python3, java 17+, curl, unzip, .NET 8 runtime (`dotnet`) and libgdiplus
(Debian/Ubuntu: apt-get install -y dotnet-sdk-8.0 libgdiplus).
"""
import argparse, hashlib, os, re, shutil, stat, subprocess, sys, tarfile, time, urllib.request, zipfile

ROOT = os.path.abspath(os.path.join(os.path.dirname(__file__), "..", ".."))
CACHE = os.path.expanduser("~/.cache/linkpoint-opensim")
WORK = os.environ.get("OPENSIM_WORK", "/tmp/linkpoint-opensim")
VERSION = "0.9.3.0"
DEFAULT_DIST = "https://github.com/opensim/opensim/releases/download/r04ca1d9/LastDotNetBuild.zip"
DEFAULT_DIST_SHA256 = "e224f9bb3009e5b4df1f01002c7e04925cec0777d8142784fbe861a227efe1ac"
DIST = os.environ.get("OPENSIM_DIST_URL", DEFAULT_DIST)
DIST_SHA256 = os.environ.get(
    "OPENSIM_DIST_SHA256",
    "" if "OPENSIM_DIST_URL" in os.environ and os.environ["OPENSIM_DIST_URL"] != DEFAULT_DIST else DEFAULT_DIST_SHA256,
)
BIG_OAR = "https://www.outworldz.com/cgi/sculpt-save.plx?File=/Sculpts/cgi/files/OAR-Furniture_Vault(1X1).tgz"
BIG_OAR_SHA256 = os.environ.get("OPENSIM_BIG_OAR_SHA256", "497ff7cba7e5e2db0e40195ab0a80e5488839948848e6a6f32c8f4e618643b88")
LOGIN_PORT, UDP_PORT, REGION = 9002, 9100, "Test Isle"
NEIGHBOUR, NEIGHBOUR_UDP = "Neighbour Isle", 9101  # east of REGION: real teleport and border-crossing tests
USER, PASSWORD = "Linky Tester", "testpass1"
USER2, PASSWORD2 = "Linky Friend", "testpass2"  # second avatar: IM, friend and teleport offers, radar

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

def download(url, dest, expected_sha256):
    expected = (expected_sha256 or "").strip().lower()
    if not re.fullmatch(r"[0-9a-f]{64}", expected):
        sys.exit(f"missing or invalid expected SHA-256 for {url}: {expected_sha256!r} (set OPENSIM_DIST_SHA256 / OPENSIM_BIG_OAR_SHA256)")
    if os.path.exists(dest):
        actual = sha256_file(dest) if os.path.getsize(dest) > 0 else ""
        if actual == expected:
            return dest
        log(f"SHA-256 mismatch for cached {dest}: expected {expected}, got {actual or 'empty'}; removing and re-downloading")
        os.remove(dest)
        ids_path = dest + ".ids"
        if os.path.exists(ids_path):
            os.remove(ids_path)
    os.makedirs(os.path.dirname(os.path.abspath(dest)), exist_ok=True)
    log("downloading", url); tmp = dest + ".part"
    # curl honours the proxy settings of sandboxes and CI (urllib can ignore them and hang).
    if shutil.which("curl"):
        if subprocess.call(["curl", "-fsSL", "--retry", "3", "-m", "1800", "-o", tmp, url]) != 0:
            if os.path.exists(tmp):
                os.remove(tmp)
            sys.exit(f"download failed: {url}")
    else:
        with urllib.request.urlopen(url, timeout=120) as r, open(tmp, "wb") as f:
            shutil.copyfileobj(r, f, 1 << 20)
    actual = sha256_file(tmp)
    if actual != expected:
        os.remove(tmp)
        sys.exit(f"SHA-256 mismatch for {dest} ({url}): expected {expected}, got {actual}")
    os.replace(tmp, dest); return dest

def safe_extract_zip(zip_path, dest_dir):
    """Extract a ZIP archive into dest_dir after validating every entry against path traversal and symlinks."""
    dest_real = os.path.realpath(dest_dir)
    with zipfile.ZipFile(zip_path) as z:
        entries = []
        for info in z.infolist():
            mode = info.external_attr >> 16
            ftype = stat.S_IFMT(mode)
            if stat.S_ISLNK(mode):
                raise ValueError(f"refusing to extract symlink entry from ZIP: {info.filename!r}")
            if ftype not in (0, stat.S_IFREG, stat.S_IFDIR):
                raise ValueError(f"refusing to extract non-regular entry from ZIP: {info.filename!r} (mode {oct(mode)})")
            raw = info.filename
            if not raw or "\x00" in raw:
                raise ValueError(f"refusing to extract invalid ZIP entry name: {raw!r}")
            if raw.startswith(("/", "\\")) or re.match(r"^[A-Za-z]:", raw):
                raise ValueError(f"refusing to extract absolute path from ZIP: {raw!r}")
            parts = re.split(r"[/\\]", raw)
            if ".." in parts:
                raise ValueError(f"refusing to extract parent directory traversal from ZIP: {raw!r}")
            norm_rel = os.path.normpath(raw.replace("\\", "/"))
            if norm_rel in ("", "."):
                if info.is_dir():
                    continue
                raise ValueError(f"refusing to extract invalid ZIP entry path: {raw!r}")
            target = os.path.realpath(os.path.join(dest_real, norm_rel))
            if os.path.commonpath([dest_real, target]) != dest_real or (not info.is_dir() and target == dest_real):
                raise ValueError(f"refusing to extract ZIP entry outside target directory: {raw!r}")
            entries.append((info, target, mode))
        os.makedirs(dest_real, exist_ok=True)
        for info, target, mode in entries:
            if info.is_dir():
                os.makedirs(target, exist_ok=True)
                continue
            os.makedirs(os.path.dirname(target), exist_ok=True)
            with z.open(info, "r") as src, open(target, "wb") as dst:
                shutil.copyfileobj(src, dst, 1 << 20)
            if mode and (stat.S_IMODE(mode) & 0o111):
                os.chmod(target, 0o755)

class OpenSim:
    def __init__(self):
        self.bin = os.path.join(WORK, "opensim", "bin")
        self.logfile = os.path.join(WORK, "opensim.log")
        self.proc = None
        self.pos = 0

    def configure(self):
        safe_extract_zip(download(DIST, os.path.join(CACHE, f"opensim-{VERSION}.zip"), DIST_SHA256), WORK)
        if not os.path.exists(self.bin) and os.path.exists(os.path.join(WORK, "bin")):
            self.bin = os.path.join(WORK, "bin")
        b = self.bin
        shutil.copy(f"{b}/OpenSim.ini.example", f"{b}/OpenSim.ini")
        shutil.copy(f"{b}/config-include/StandaloneCommon.ini.example", f"{b}/config-include/StandaloneCommon.ini")
        ini = open(f"{b}/OpenSim.ini").read()
        ini = re.sub(r'^;\s*Include-Architecture = "config-include/Standalone.ini"', '    Include-Architecture = "config-include/Standalone.ini"', ini, flags=re.M)
        ini = ini.replace('PublicPort = "9000"', f'PublicPort = "{LOGIN_PORT}"')
        ini = re.sub(r'^\s*;*\s*http_listener_port = 9000', f'    http_listener_port = {LOGIN_PORT}', ini, flags=re.M)
        # Profiles: without a profile service OpenSim never answers AvatarPropertiesRequest.
        ini = re.sub(r'^\s*;+\s*ProfileServiceURL = .*$', f'  ProfileServiceURL = "http://127.0.0.1:{LOGIN_PORT}"', ini, count=1, flags=re.M)
        open(f"{b}/OpenSim.ini", "w").write(ini)
        common = open(f"{b}/config-include/StandaloneCommon.ini").read()
        # A default region is what gives new accounts a home ("Unable to set home for account" otherwise): teleport home needs one.
        common = re.sub(r'^\s*Region_Welcome_Area = .*$', f'    Region_{REGION.replace(" ", "_")} = "DefaultRegion, DefaultHGRegion, FallbackRegion"', common, count=1, flags=re.M)
        common = re.sub(r'(\[UserProfilesService\]\s*(?:;[^\n]*\n\s*)*)Enabled = false', r'\1Enabled = true', common, count=1)
        open(f"{b}/config-include/StandaloneCommon.ini", "w").write(common)
        os.makedirs(f"{b}/Regions", exist_ok=True)
        open(f"{b}/Regions/Regions.ini", "w").write(
            f"[{REGION}]\nRegionUUID = 11111111-2222-3333-4444-aaaaaaaaaaaa\nLocation = 1000,1000\nSizeX = 256\nSizeY = 256\n"
            f"InternalAddress = 0.0.0.0\nInternalPort = {UDP_PORT}\nAllowAlternatePorts = False\nExternalHostName = 127.0.0.1\n\n"
            f"[{NEIGHBOUR}]\nRegionUUID = 11111111-2222-3333-4444-bbbbbbbbbbbb\nLocation = 1001,1000\nSizeX = 256\nSizeY = 256\n"
            f"InternalAddress = 0.0.0.0\nInternalPort = {NEIGHBOUR_UDP}\nAllowAlternatePorts = False\nExternalHostName = 127.0.0.1\n")

    def start(self):
        self.proc = subprocess.Popen(["dotnet", "OpenSim.dll", "-console=basic"], cwd=self.bin, stdin=subprocess.PIPE,
                                     stdout=open(self.logfile, "w"), stderr=subprocess.STDOUT, text=True, bufsize=1)

    def text(self): return open(self.logfile, errors="replace").read()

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
        if self.proc and self.proc.poll() is None:
            try: self.send("quit"); self.proc.wait(30)
            except Exception: self.proc.kill()

def gradle(*args, env=None):
    return subprocess.call([os.path.join(ROOT, "gradlew"), *args], cwd=ROOT, env=dict(os.environ, **(env or {})))

def oar_asset_ids(path):
    """Ids of assets a .tgz/.oar actually contains (archives often omit assets they reference); cached next to the file."""
    out = path + ".ids"
    if os.path.exists(out) and os.path.getmtime(out) < os.path.getmtime(path):
        os.remove(out)
    if not os.path.exists(out):
        log("indexing archive assets (once)"); ids = set()
        with tarfile.open(path, "r:gz") as t:
            for m in t:
                if m.name.startswith("assets/"): ids.add(os.path.basename(m.name).split("_")[0])
        with open(out, "w") as f:
            f.write("\n".join(sorted(ids)))
    return out

def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--tests", action="append", help="Gradle --tests pattern to run; may be repeated (default: all live tests)")
    ap.add_argument("--no-tests", action="store_true", help="only boot and populate OpenSim (implies --keep), for poking at it by hand")
    ap.add_argument("--big", action="store_true"); ap.add_argument("--keep", action="store_true"); ap.add_argument("--oar")
    ap.add_argument("--meshes", default="1200"); ap.add_argument("--textures", default="400"); ap.add_argument("--sculpts", default="100")
    a = ap.parse_args()
    need("dotnet", ".NET 8 runtime, e.g. apt-get install -y dotnet-sdk-8.0"); need("java", "JDK 17+")
    if subprocess.run("PATH=$PATH:/usr/sbin ldconfig -p | grep -q gdiplus", shell=True).returncode != 0:
        sys.exit("missing libgdiplus (apt-get install -y libgdiplus); OpenSim cannot start without it")
    shutil.rmtree(WORK, ignore_errors=True); os.makedirs(WORK)
    gen = os.path.join(WORK, "linkpoint-test.oar")
    if gradle("-q", ":mockgrid:runOar", f"--args={gen}") != 0: sys.exit("could not build the test OAR")
    sim = OpenSim(); sim.configure(); rc = 1
    env = {"OPENSIM_LOGIN_URL": f"http://127.0.0.1:{LOGIN_PORT}/", "OPENSIM_USER": USER, "OPENSIM_PASSWORD": PASSWORD, "OPENSIM_REGION": REGION, "OPENSIM_NEIGHBOUR": NEIGHBOUR, "OPENSIM_PROFILES": "1", "OPENSIM_HOME": "1", "OPENSIM_USER2": USER2, "OPENSIM_PASSWORD2": PASSWORD2}
    try:
        sim.boot(); sim.load_oar(gen, merge=True)
        rc = 0 if a.no_tests else gradle(":core:test", *[x for t in (a.tests or ["*OpenSimLive*"]) for x in ("--tests", t)], "--rerun-tasks", "-i", env=env)  # prints LIVE lines
        big = a.oar
        if a.big and not big: big = download(BIG_OAR, os.path.join(CACHE, "OAR-Furniture_Vault(1X1).tgz"), BIG_OAR_SHA256)
        if big and rc == 0:
            sim.load_oar(big, merge=False)
            ids = oar_asset_ids(big) if big.endswith((".tgz", ".gz", ".oar")) else None
            e2 = dict(env, OPENSIM_BIG="1", MESHES=a.meshes, TEXTURES=a.textures, SCULPTS=a.sculpts, **({"OPENSIM_ASSET_IDS": ids} if ids else {}))
            rc = gradle(":core:test", "--tests", "*OpenSimLiveTest.realWorld*", "--rerun-tasks", "-i", env=e2)
    finally:
        if a.keep or a.no_tests: log(f"leaving OpenSim running: login http://127.0.0.1:{LOGIN_PORT}/  user '{USER}' / '{PASSWORD}'  log {sim.logfile}")
        else: sim.stop()
    log("RESULT:", "PASS" if rc == 0 else "FAIL"); sys.exit(rc)

if __name__ == "__main__": main()
