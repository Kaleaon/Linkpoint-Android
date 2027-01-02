#!/usr/bin/env python3
"""
Automated live tests against a REAL OpenSim, no manual steps.

    python3 tools/opensim/live.py                  # generated OAR: login, terrain, prims, mesh, sculpt, textures, particles
    python3 tools/opensim/live.py --profile dense-pbr  # run a deterministic self-contained workload profile benchmark
    python3 tools/opensim/live.py --all-profiles       # run all four canonical workload profiles sequentially
    python3 tools/opensim/live.py --include-probes # also run experimental simulator probes (e.g. MaterialIdsOpenSimLiveTest)
    python3 tools/opensim/live.py --big            # also downloads (cached) and loads a real-world OAR, then runs the big-content test
    python3 tools/opensim/live.py --resolve-dist     # print OpenSim distribution metadata (and write GITHUB_OUTPUT if set), then exit
    python3 tools/opensim/live.py --prepare-dist     # download and SHA-256 verify the OpenSim distribution archive, then exit
    python3 tools/opensim/live.py --prepare-big-oar  # download/verify the big real-world OAR and generate its .ids sidecar, then exit
    python3 tools/opensim/live.py --prefetch-big-oar # alias for --prepare-big-oar
    python3 tools/opensim/live.py --check-big-oar-source # verify cached big OAR or reachable mirror/part URLs, then exit
    python3 tools/opensim/live.py --keep           # leave OpenSim running afterwards (default port 9002), for poking at it
    python3 tools/opensim/live.py --oar PATH       # additionally load your own OAR (.oar / .tgz) and run the big-content test on it

What it does: downloads OpenSim 0.9.3.0 (cached in ~/.cache/linkpoint-opensim) and verifies its SHA-256 digest,
configures a standalone grid (default login port 9002 / UDP 9100 / neighbour UDP 9101), answers the first-run prompts,
creates the accounts "Linky Tester" and "Linky Friend", builds a test OAR with `./gradlew --no-daemon :mockgrid:runOar`,
loads it, runs the stable OpenSim live suites through Gradle, then stops OpenSim. Exit code = test result.

Needs: python3, java 17+, curl, unzip, .NET 8 runtime (`dotnet`) and libgdiplus
(Debian/Ubuntu: apt-get install -y dotnet-sdk-8.0 libgdiplus).
"""
import argparse, hashlib, json, os, re, shutil, ssl, stat, subprocess, sys, tarfile, time, urllib.error, urllib.request, zipfile

ROOT = os.path.abspath(os.path.join(os.path.dirname(__file__), "..", ".."))
CACHE = os.path.expanduser("~/.cache/linkpoint-opensim")
WORK = os.environ.get("OPENSIM_WORK", "/tmp/linkpoint-opensim")
VERSION = "0.9.3.0"
DEFAULT_DIST = "https://github.com/opensim/opensim/releases/download/rc4f120d/LastDotNetBuild.zip"
DEFAULT_DIST_SHA256 = "321efc23bbfa99b1b1d6ebaa7d75c86af681da09d477bdafa2b85be97a86d079"
DIST = os.environ.get("OPENSIM_DIST_URL", DEFAULT_DIST)
DIST_SHA256 = os.environ.get(
    "OPENSIM_DIST_SHA256",
    "" if "OPENSIM_DIST_URL" in os.environ and os.environ["OPENSIM_DIST_URL"] != DEFAULT_DIST else DEFAULT_DIST_SHA256,
)
def parse_url_list(raw):
    """Parse a comma-, whitespace-, or newline-separated URL list, ignoring empty tokens and duplicates."""
    if not raw:
        return []
    urls = []
    seen = set()
    for token in re.split(r"[\s,]+", raw.strip()):
        if token and token not in seen:
            seen.add(token)
            urls.append(token)
    return urls

DEFAULT_BIG_OAR_TAG = "opensim-oar-furniture-vault-497ff7cb"
DEFAULT_BIG_OAR = (
    f"https://github.com/Kaleaon/Linkpoint-Android/releases/download/"
    f"{DEFAULT_BIG_OAR_TAG}/OAR-Furniture_Vault(1X1).tgz"
)
DEFAULT_BIG_OAR_SHA256 = "497ff7cba7e5e2db0e40195ab0a80e5488839948848e6a6f32c8f4e618643b88"
BIG_OAR_FILENAME = "OAR-Furniture_Vault(1X1).tgz"
BIG_OAR = os.environ.get("OPENSIM_BIG_OAR_URL", DEFAULT_BIG_OAR)
BIG_OAR_MIRROR_URLS = tuple(parse_url_list(os.environ.get("OPENSIM_BIG_OAR_MIRROR_URLS", "")))
BIG_OAR_PART_URLS = tuple(parse_url_list(os.environ.get("OPENSIM_BIG_OAR_PART_URLS", "")))
BIG_OAR_SHA256 = os.environ.get(
    "OPENSIM_BIG_OAR_SHA256",
    "" if "OPENSIM_BIG_OAR_URL" in os.environ and os.environ["OPENSIM_BIG_OAR_URL"] != DEFAULT_BIG_OAR else DEFAULT_BIG_OAR_SHA256,
)

def resolve_big_oar_urls(big_oar=None, mirror_urls=None):
    """Return ordered download URLs for the big OAR, placing configured mirrors before DEFAULT_BIG_OAR."""
    target = BIG_OAR if big_oar is None else big_oar
    mirrors = BIG_OAR_MIRROR_URLS if mirror_urls is None else tuple(mirror_urls)
    if target != DEFAULT_BIG_OAR:
        return (target,)
    urls = list(mirrors)
    if target not in urls:
        urls.append(target)
    return tuple(urls)

def resolve_big_oar_part_urls(big_oar=None, part_urls=None):
    """Return ordered multi-part archive URLs for the big OAR when targeting DEFAULT_BIG_OAR."""
    target = BIG_OAR if big_oar is None else big_oar
    if target != DEFAULT_BIG_OAR:
        return ()
    parts = BIG_OAR_PART_URLS if part_urls is None else tuple(part_urls)
    return tuple(u.strip() for u in parts if isinstance(u, str) and u.strip())

BIG_OAR_URLS = resolve_big_oar_urls()
DEFAULT_CURL_CONNECT_TIMEOUT = 30
DEFAULT_CURL_SPEED_LIMIT = 32768
DEFAULT_CURL_SPEED_TIME = 60
DEFAULT_DOWNLOAD_MAX_TIME = 1800
DEFAULT_CURL_MAX_TIME = DEFAULT_DOWNLOAD_MAX_TIME
DEFAULT_PREFLIGHT_MAX_TIME = 30
DOWNLOAD_ATTEMPTS_PER_URL = 2
DOWNLOAD_RETRY_BACKOFF_SECONDS = 2.0
NON_RETRYABLE_TLS_CURL_EXIT_CODES = frozenset({35, 51, 58, 59, 60, 77, 83, 90, 91})
NON_RETRYABLE_HTTP_STATUS_CODES = frozenset({404, 410})
BIG_OAR_FAILURE_REMEDIATION = (
    f"Configure the OPENSIM_BIG_OAR_MIRROR_URLS repository variable (or environment variable) "
    f"with a verified mirror URL hosting {BIG_OAR_FILENAME} (SHA-256 {DEFAULT_BIG_OAR_SHA256}), "
    f"or configure OPENSIM_BIG_OAR_PART_URLS with ordered split archive parts (<= 2 GiB each, "
    f"since GitHub Releases enforces a 2 GiB per-asset limit) under GitHub Release tag '{DEFAULT_BIG_OAR_TAG}'."
)

def _env_positive_int(env, key, default):
    raw = (env.get(key) or "").strip()
    if not raw:
        return default
    try:
        value = int(raw)
    except ValueError:
        sys.exit(f"invalid {key}={raw!r}: must be a positive integer")
    if value <= 0:
        sys.exit(f"invalid {key}={raw!r}: must be a positive integer")
    return value

def _resolve_download_max_time(env=None):
    source = os.environ if env is None else env
    if (source.get("OPENSIM_CURL_MAX_TIME") or "").strip():
        return _env_positive_int(source, "OPENSIM_CURL_MAX_TIME", DEFAULT_CURL_MAX_TIME)
    return _env_positive_int(source, "OPENSIM_DOWNLOAD_MAX_TIME", DEFAULT_DOWNLOAD_MAX_TIME)

def build_curl_download_flags(env=None):
    source = os.environ if env is None else env
    connect_timeout = _env_positive_int(source, "OPENSIM_CURL_CONNECT_TIMEOUT", DEFAULT_CURL_CONNECT_TIMEOUT)
    speed_limit = _env_positive_int(source, "OPENSIM_CURL_SPEED_LIMIT", DEFAULT_CURL_SPEED_LIMIT)
    speed_time = _env_positive_int(source, "OPENSIM_CURL_SPEED_TIME", DEFAULT_CURL_SPEED_TIME)
    max_time = _resolve_download_max_time(source)
    return (
        "-fsSL",
        "--connect-timeout", str(connect_timeout),
        "--speed-limit", str(speed_limit),
        "--speed-time", str(speed_time),
        "-m", str(max_time),
        "--retry", "0",
    )

def build_curl_preflight_flags(env=None):
    source = os.environ if env is None else env
    connect_timeout = _env_positive_int(source, "OPENSIM_CURL_CONNECT_TIMEOUT", DEFAULT_CURL_CONNECT_TIMEOUT)
    max_time = min(_resolve_download_max_time(source), DEFAULT_PREFLIGHT_MAX_TIME)
    return (
        "-sS",
        "-I",
        "-L",
        "--connect-timeout", str(connect_timeout),
        "-m", str(max_time),
        "-o", os.devnull,
        "-w", "%{http_code}",
    )

DOWNLOAD_MAX_TIME = _resolve_download_max_time()
CURL_DOWNLOAD_FLAGS = build_curl_download_flags()
CURL_PREFLIGHT_FLAGS = build_curl_preflight_flags()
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
WORKLOAD_BENCHMARK_TEST = "app.linkpoint.core.OpenSimWorkloadBenchmarkTest"
DEFAULT_WORKLOAD_SEED = 1337
CANONICAL_WORKLOADS_PATH = os.path.join(ROOT, "tools", "ci", "canonical_workloads.json")
CANONICAL_WORKLOADS_SCHEMA_VERSION = 1
EXECUTION_MODE_HEADLESS_JVM_PROTOCOL = "headless-jvm-protocol"
EXECUTION_MODE_ANDROID_DEVICE_FRAME_TIMING = "android-device-frame-timing"

_CANONICAL_REGION_TEMPLATES = (
    (REGION, "11111111-2222-3333-4444-aaaaaaaaaaaa"),
    (NEIGHBOUR, "11111111-2222-3333-4444-bbbbbbbbbbbb"),
    ("Churn Isle", "11111111-2222-3333-4444-cccccccccccc"),
)


def load_canonical_workloads(path=None):
    manifest_path = CANONICAL_WORKLOADS_PATH if path is None else path
    with open(manifest_path, encoding="utf-8") as fh:
        data = json.load(fh)
    if not isinstance(data, dict) or data.get("schemaVersion") != CANONICAL_WORKLOADS_SCHEMA_VERSION:
        raise ValueError(
            f"invalid canonical workloads manifest {manifest_path!r}: "
            f"expected schemaVersion={CANONICAL_WORKLOADS_SCHEMA_VERSION}"
        )
    tiers = data.get("tiers")
    if not isinstance(tiers, list) or not tiers:
        raise ValueError(f"canonical workloads manifest {manifest_path!r} must define a non-empty 'tiers' list")
    for tier in tiers:
        if not isinstance(tier, dict) or not isinstance(tier.get("id"), str) or not tier["id"].strip():
            raise ValueError(f"canonical workloads manifest {manifest_path!r} contains a tier missing a valid 'id'")
        dims = tier.get("textureDimensions")
        if (
            not isinstance(dims, list)
            or not dims
            or any(isinstance(d, bool) or not isinstance(d, int) or d <= 0 or (d & (d - 1)) != 0 for d in dims)
            or dims != sorted(set(dims))
        ):
            raise ValueError(
                f"canonical workloads tier {tier['id']!r} in {manifest_path!r} must define strictly ascending "
                f"positive power-of-two 'textureDimensions' (got {dims!r})"
            )
        transition_mode = tier.get("transitionMode", "none")
        if not isinstance(transition_mode, str) or transition_mode not in ("none", "border-crossing"):
            raise ValueError(
                f"canonical workloads tier {tier['id']!r} in {manifest_path!r} has unsupported "
                f"'transitionMode' (got {transition_mode!r})"
            )
        crossing_cycles = tier.get("crossingCycles", 0)
        crossing_budget_ms = tier.get("crossingBudgetMs", 0)
        if isinstance(crossing_cycles, bool) or not isinstance(crossing_cycles, int) or crossing_cycles < 0:
            raise ValueError(
                f"canonical workloads tier {tier['id']!r} in {manifest_path!r} must define non-negative "
                f"integer 'crossingCycles' (got {crossing_cycles!r})"
            )
        if isinstance(crossing_budget_ms, bool) or not isinstance(crossing_budget_ms, int) or crossing_budget_ms < 0:
            raise ValueError(
                f"canonical workloads tier {tier['id']!r} in {manifest_path!r} must define non-negative "
                f"integer 'crossingBudgetMs' (got {crossing_budget_ms!r})"
            )
        if transition_mode == "border-crossing":
            region_count = tier.get("regionCount")
            if isinstance(region_count, bool) or not isinstance(region_count, int) or region_count < 2:
                raise ValueError(
                    f"canonical workloads tier {tier['id']!r} in {manifest_path!r} with transitionMode='border-crossing' "
                    f"requires regionCount >= 2 (got {region_count!r})"
                )
            if crossing_cycles < 1 or crossing_budget_ms <= 0:
                raise ValueError(
                    f"canonical workloads tier {tier['id']!r} in {manifest_path!r} with transitionMode='border-crossing' "
                    f"requires crossingCycles >= 1 and crossingBudgetMs > 0 "
                    f"(got cycles={crossing_cycles!r}, budgetMs={crossing_budget_ms!r})"
                )
    return data


def compute_tier_fingerprints(manifest=None):
    data = load_canonical_workloads() if manifest is None else manifest
    fingerprints = {}
    for tier in data["tiers"]:
        canonical = json.dumps(tier, sort_keys=True, separators=(",", ":"), ensure_ascii=True)
        fingerprints[tier["id"]] = hashlib.sha256(canonical.encode("utf-8")).hexdigest()
    return fingerprints


def compute_manifest_sha256(manifest=None):
    data = load_canonical_workloads() if manifest is None else manifest
    canonical = json.dumps(data, sort_keys=True, separators=(",", ":"), ensure_ascii=True)
    return hashlib.sha256(canonical.encode("utf-8")).hexdigest()


def _canonical_tiers_by_id(manifest=None):
    data = load_canonical_workloads() if manifest is None else manifest
    return {tier["id"]: tier for tier in data["tiers"]}


CANONICAL_WORKLOAD_PROFILES = tuple(tier["id"] for tier in load_canonical_workloads()["tiers"])

def default_regions(udp_port=UDP_PORT, neighbour_udp=NEIGHBOUR_UDP):
    return [
        {
            "name": REGION,
            "uuid": "11111111-2222-3333-4444-aaaaaaaaaaaa",
            "location": "1000,1000",
            "udp_port": udp_port,
            "region_index": 0,
        },
        {
            "name": NEIGHBOUR,
            "uuid": "11111111-2222-3333-4444-bbbbbbbbbbbb",
            "location": "1001,1000",
            "udp_port": neighbour_udp,
            "region_index": 1,
        },
    ]

def default_accounts():
    return [
        (USER, PASSWORD, "linky@example.com"),
        (USER2, PASSWORD2, "friend@example.com"),
    ]


def _build_profile_regions(region_count, udp_port=UDP_PORT, neighbour_udp=NEIGHBOUR_UDP):
    if region_count < 1:
        raise ValueError(f"region_count must be >= 1 (got {region_count!r})")
    base_regions = default_regions(udp_port, neighbour_udp)
    regions = []
    next_extra_udp = max(udp_port, neighbour_udp) + 1
    for idx in range(region_count):
        if idx < len(base_regions):
            regions.append(dict(base_regions[idx]))
        else:
            if idx < len(_CANONICAL_REGION_TEMPLATES):
                name, region_uuid = _CANONICAL_REGION_TEMPLATES[idx]
            else:
                name = f"Workload Isle {idx}"
                region_uuid = f"11111111-2222-3333-4444-{idx + 1:012x}"
            regions.append({
                "name": name,
                "uuid": region_uuid,
                "location": f"{1000 + idx},1000",
                "udp_port": next_extra_udp,
                "region_index": idx,
            })
            next_extra_udp += 1
    return regions


def _build_profile_accounts(account_count):
    if account_count < 1:
        raise ValueError(f"account_count must be >= 1 (got {account_count!r})")
    accounts = list(default_accounts())[:account_count]
    for crowd_idx in range(1, max(0, account_count - len(accounts)) + 1):
        pass_idx = len(accounts) + 1
        accounts.append((f"Linky Crowd{crowd_idx}", f"testpass{pass_idx}", f"crowd{crowd_idx}@example.com"))
    return accounts


def resolve_profile_spec(profile_name, udp_port=UDP_PORT, neighbour_udp=NEIGHBOUR_UDP, manifest=None):
    tiers = _canonical_tiers_by_id(manifest)
    if profile_name not in tiers:
        sys.exit(
            f"unknown workload profile {profile_name!r}; expected one of: {', '.join(tiers.keys())}"
        )
    tier = tiers[profile_name]
    return {
        "name": profile_name,
        "regions": _build_profile_regions(int(tier["regionCount"]), udp_port=udp_port, neighbour_udp=neighbour_udp),
        "accounts": _build_profile_accounts(int(tier["opensimAccountCount"])),
        "tier": dict(tier),
    }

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

def _remove_if_exists(path):
    if os.path.exists(path):
        try:
            os.remove(path)
        except OSError:
            pass

def preflight_url_status(url):
    """Run a lightweight curl HEAD request and return the final HTTP status code, or None if inconclusive."""
    if not isinstance(url, str) or not url.lower().startswith(("http://", "https://")):
        return None
    try:
        res = subprocess.run(
            ["curl", *CURL_PREFLIGHT_FLAGS, url],
            capture_output=True,
            text=True,
            check=False,
        )
    except OSError:
        return None
    raw_code = (res.stdout or "").strip()
    if re.fullmatch(r"\d{3}", raw_code):
        code = int(raw_code)
        if code > 0:
            return code
    return None

def _format_download_failure(dest, url_list, errors, remediation=None):
    if remediation is None and not os.path.basename(dest).startswith("opensim-"):
        remediation = BIG_OAR_FAILURE_REMEDIATION
    if len(errors) == 1:
        base = errors[0]
    else:
        base = f"all download attempts failed for {dest} (checked {', '.join(url_list)}): " + "; ".join(errors)
    if remediation:
        return f"{base}. Remediation: {remediation}"
    return base

def download(url, dest, expected_sha256, remediation=None):
    if isinstance(url, str):
        url_list = [url.strip()] if url.strip() else []
    else:
        url_list = [u.strip() for u in url if isinstance(u, str) and u.strip()]
    if not url_list:
        sys.exit(f"no download URLs provided for {dest}")
    url_desc = url_list[0] if len(url_list) == 1 else ", ".join(url_list)
    expected = (expected_sha256 or "").strip().lower()
    if not re.fullmatch(r"[0-9a-f]{64}", expected):
        sys.exit(f"missing or invalid expected SHA-256 for {url_desc}: {expected_sha256!r} (set OPENSIM_DIST_SHA256 / OPENSIM_BIG_OAR_SHA256)")
    if os.path.exists(dest):
        actual = sha256_file(dest) if os.path.getsize(dest) > 0 else ""
        if actual == expected:
            log(f"verified SHA-256 ({actual[:12]}...) for {os.path.basename(dest)}")
            return dest
        log(f"SHA-256 mismatch for cached {dest}: expected {expected}, got {actual or 'empty'}; removing and re-downloading")
        os.remove(dest)
        _remove_if_exists(dest + ".ids")
    os.makedirs(os.path.dirname(os.path.abspath(dest)), exist_ok=True)
    tmp = dest + ".part"
    attempts_per_url = max(2, DOWNLOAD_ATTEMPTS_PER_URL)
    errors = []
    # curl honours the proxy settings of sandboxes and CI (urllib can ignore them and hang).
    use_curl = bool(shutil.which("curl"))
    try:
        for candidate_url in url_list:
            _remove_if_exists(tmp)
            if use_curl:
                preflight_status = preflight_url_status(candidate_url)
                if preflight_status in NON_RETRYABLE_HTTP_STATUS_CODES:
                    err = f"preflight failed (non-retryable HTTP {preflight_status}): {candidate_url}"
                    log(err)
                    errors.append(err)
                    continue
            allow_resume = True
            for attempt in range(1, attempts_per_url + 1):
                resuming = use_curl and allow_resume and os.path.exists(tmp) and os.path.getsize(tmp) > 0
                if not resuming:
                    _remove_if_exists(tmp)
                log("resuming" if resuming else "downloading", candidate_url)
                if use_curl:
                    cmd = ["curl", *CURL_DOWNLOAD_FLAGS]
                    if resuming:
                        cmd.extend(["-C", "-"])
                    cmd.extend(["-o", tmp, candidate_url])
                    rc = subprocess.call(cmd)
                    if rc == 33 and resuming:
                        log(f"server rejected byte-range resume (curl exit 33), retrying from byte 0: {candidate_url}")
                        _remove_if_exists(tmp)
                        allow_resume = False
                        cmd = ["curl", *CURL_DOWNLOAD_FLAGS, "-o", tmp, candidate_url]
                        rc = subprocess.call(cmd)
                    if rc != 0:
                        if rc == 33:
                            _remove_if_exists(tmp)
                            allow_resume = False
                        if rc in NON_RETRYABLE_TLS_CURL_EXIT_CODES:
                            _remove_if_exists(tmp)
                            err = f"download failed (non-retryable TLS curl exit {rc}): {candidate_url}"
                            log(err)
                            errors.append(err)
                            break
                        err = f"download failed (curl exit {rc}): {candidate_url}"
                        log(err)
                        errors.append(err)
                        if attempt < attempts_per_url and DOWNLOAD_RETRY_BACKOFF_SECONDS > 0:
                            time.sleep(DOWNLOAD_RETRY_BACKOFF_SECONDS)
                        continue
                else:
                    try:
                        with urllib.request.urlopen(candidate_url, timeout=120) as r, open(tmp, "wb") as f:
                            shutil.copyfileobj(r, f, 1 << 20)
                    except OSError as exc:
                        _remove_if_exists(tmp)
                        if isinstance(exc, urllib.error.HTTPError) and exc.code in NON_RETRYABLE_HTTP_STATUS_CODES:
                            err = f"download failed (non-retryable HTTP {exc.code}): {candidate_url}"
                            log(err)
                            errors.append(err)
                            break
                        is_tls_error = isinstance(exc, ssl.SSLError) or (
                            isinstance(exc, urllib.error.URLError) and isinstance(exc.reason, ssl.SSLError)
                        )
                        if is_tls_error:
                            err = f"download failed (non-retryable TLS error: {exc}): {candidate_url}"
                            log(err)
                            errors.append(err)
                            break
                        err = f"download failed ({exc}): {candidate_url}"
                        log(err)
                        errors.append(err)
                        if attempt < attempts_per_url and DOWNLOAD_RETRY_BACKOFF_SECONDS > 0:
                            time.sleep(DOWNLOAD_RETRY_BACKOFF_SECONDS)
                        continue
                actual = sha256_file(tmp)
                if actual != expected:
                    _remove_if_exists(tmp)
                    err = f"SHA-256 mismatch for {dest} ({candidate_url}): expected {expected}, got {actual}"
                    log(err)
                    errors.append(err)
                    break
                log(f"verified SHA-256 ({actual[:12]}...) for {os.path.basename(dest)}")
                os.replace(tmp, dest)
                _remove_if_exists(dest + ".ids")
                return dest
        _remove_if_exists(tmp)
    except BaseException:
        _remove_if_exists(tmp)
        raise
    sys.exit(_format_download_failure(dest, url_list, errors, remediation=remediation))

def _preflight_status_is_reachable(status):
    """Return True when an HTTP preflight status indicates a reachable resource (including 405 HEAD fallback)."""
    return status is not None and ((200 <= status < 400) or status == 405)

def download_multipart(part_urls, dest, expected_sha256, remediation=None):
    """Download ordered archive parts, concatenate into a staging file, verify SHA-256, and atomically replace dest."""
    if isinstance(part_urls, str):
        url_list = parse_url_list(part_urls)
    else:
        url_list = [u.strip() for u in part_urls if isinstance(u, str) and u.strip()]
    if not url_list:
        sys.exit(f"no download part URLs provided for {dest}")
    url_desc = ", ".join(url_list)
    expected = (expected_sha256 or "").strip().lower()
    if not re.fullmatch(r"[0-9a-f]{64}", expected):
        sys.exit(f"missing or invalid expected SHA-256 for {url_desc}: {expected_sha256!r} (set OPENSIM_DIST_SHA256 / OPENSIM_BIG_OAR_SHA256)")
    if os.path.exists(dest):
        actual = sha256_file(dest) if os.path.getsize(dest) > 0 else ""
        if actual == expected:
            log(f"verified SHA-256 ({actual[:12]}...) for {os.path.basename(dest)}")
            return dest
        log(f"SHA-256 mismatch for cached {dest}: expected {expected}, got {actual or 'empty'}; removing and re-downloading")
        os.remove(dest)
        _remove_if_exists(dest + ".ids")
    os.makedirs(os.path.dirname(os.path.abspath(dest)), exist_ok=True)
    use_curl = bool(shutil.which("curl"))
    if use_curl:
        preflight_errors = []
        for part_url in url_list:
            preflight_status = preflight_url_status(part_url)
            if preflight_status in NON_RETRYABLE_HTTP_STATUS_CODES:
                err = f"preflight failed (non-retryable HTTP {preflight_status}): {part_url}"
                log(err)
                preflight_errors.append(err)
        if preflight_errors:
            sys.exit(_format_download_failure(dest, url_list, preflight_errors, remediation=remediation))
    staging = dest + ".part"
    part_files = [f"{dest}.part.{idx:03d}" for idx in range(len(url_list))]
    attempts_per_url = max(2, DOWNLOAD_ATTEMPTS_PER_URL)
    try:
        _remove_if_exists(staging)
        for part_path in part_files:
            _remove_if_exists(part_path)
        for idx, part_url in enumerate(url_list):
            part_path = part_files[idx]
            part_errors = []
            downloaded = False
            allow_resume = True
            for attempt in range(1, attempts_per_url + 1):
                resuming = use_curl and allow_resume and os.path.exists(part_path) and os.path.getsize(part_path) > 0
                if not resuming:
                    _remove_if_exists(part_path)
                log(
                    f"{'resuming' if resuming else 'downloading'} part {idx + 1}/{len(url_list)}",
                    part_url,
                )
                if use_curl:
                    cmd = ["curl", *CURL_DOWNLOAD_FLAGS]
                    if resuming:
                        cmd.extend(["-C", "-"])
                    cmd.extend(["-o", part_path, part_url])
                    rc = subprocess.call(cmd)
                    if rc == 33 and resuming:
                        log(f"server rejected byte-range resume (curl exit 33), retrying from byte 0: {part_url}")
                        _remove_if_exists(part_path)
                        allow_resume = False
                        cmd = ["curl", *CURL_DOWNLOAD_FLAGS, "-o", part_path, part_url]
                        rc = subprocess.call(cmd)
                    if rc != 0:
                        if rc == 33:
                            _remove_if_exists(part_path)
                            allow_resume = False
                        if rc in NON_RETRYABLE_TLS_CURL_EXIT_CODES:
                            _remove_if_exists(part_path)
                            err = f"download failed (non-retryable TLS curl exit {rc}): {part_url}"
                            log(err)
                            part_errors.append(err)
                            break
                        err = f"download failed (curl exit {rc}): {part_url}"
                        log(err)
                        part_errors.append(err)
                        if attempt < attempts_per_url and DOWNLOAD_RETRY_BACKOFF_SECONDS > 0:
                            time.sleep(DOWNLOAD_RETRY_BACKOFF_SECONDS)
                        continue
                else:
                    try:
                        with urllib.request.urlopen(part_url, timeout=120) as r, open(part_path, "wb") as f:
                            shutil.copyfileobj(r, f, 1 << 20)
                    except OSError as exc:
                        _remove_if_exists(part_path)
                        if isinstance(exc, urllib.error.HTTPError) and exc.code in NON_RETRYABLE_HTTP_STATUS_CODES:
                            err = f"download failed (non-retryable HTTP {exc.code}): {part_url}"
                            log(err)
                            part_errors.append(err)
                            break
                        is_tls_error = isinstance(exc, ssl.SSLError) or (
                            isinstance(exc, urllib.error.URLError) and isinstance(exc.reason, ssl.SSLError)
                        )
                        if is_tls_error:
                            err = f"download failed (non-retryable TLS error: {exc}): {part_url}"
                            log(err)
                            part_errors.append(err)
                            break
                        err = f"download failed ({exc}): {part_url}"
                        log(err)
                        part_errors.append(err)
                        if attempt < attempts_per_url and DOWNLOAD_RETRY_BACKOFF_SECONDS > 0:
                            time.sleep(DOWNLOAD_RETRY_BACKOFF_SECONDS)
                        continue
                downloaded = True
                break
            if not downloaded:
                sys.exit(_format_download_failure(dest, url_list, part_errors, remediation=remediation))
        log(f"reassembling {len(part_files)} parts into {os.path.basename(dest)}")
        with open(staging, "wb") as out_f:
            for part_path in part_files:
                with open(part_path, "rb") as in_f:
                    shutil.copyfileobj(in_f, out_f, 1 << 20)
                _remove_if_exists(part_path)
        actual = sha256_file(staging)
        if actual != expected:
            err = f"SHA-256 mismatch for {dest} (reassembled from {len(url_list)} parts): expected {expected}, got {actual}"
            log(err)
            sys.exit(_format_download_failure(dest, url_list, [err], remediation=remediation))
        log(f"verified SHA-256 ({actual[:12]}...) for {os.path.basename(dest)}")
        os.replace(staging, dest)
        _remove_if_exists(dest + ".ids")
        return dest
    finally:
        _remove_if_exists(staging)
        for part_path in part_files:
            _remove_if_exists(part_path)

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

def _replace_ini(text, pattern, repl, label, count=0, flags=0):
    updated, n = re.subn(pattern, repl, text, count=count, flags=flags)
    if n == 0:
        raise RuntimeError(f"OpenSim config template mismatch: expected pattern for {label} ({pattern!r})")
    return updated

def validate_ports(login_port, udp_port, neighbour_udp, extra_udp_ports=()):
    for name, port in (("login port", login_port), ("UDP port", udp_port), ("neighbour UDP port", neighbour_udp)):
        if not (1 <= port <= 65535):
            sys.exit(f"invalid {name}: {port} (must be 1..65535)")
    if udp_port == neighbour_udp:
        sys.exit(f"UDP port and neighbour UDP port must differ (both {udp_port})")
    seen_udp = {udp_port, neighbour_udp}
    for port in extra_udp_ports:
        if not (1 <= port <= 65535):
            sys.exit(f"invalid region UDP port: {port} (must be 1..65535)")
        if port in seen_udp:
            sys.exit(f"duplicate region UDP port: {port}")
        seen_udp.add(port)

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
    def __init__(self, work=WORK, cache=CACHE, login_port=LOGIN_PORT, udp_port=UDP_PORT, neighbour_udp=NEIGHBOUR_UDP, regions=None, accounts=None):
        self.work = work
        self.cache = cache
        self.login_port = login_port
        self.udp_port = udp_port
        self.neighbour_udp = neighbour_udp
        self.regions = list(regions) if regions is not None else default_regions(udp_port, neighbour_udp)
        self.accounts = list(accounts) if accounts is not None else default_accounts()
        self.bin = os.path.join(self.work, "opensim", "bin")
        self.logfile = os.path.join(self.work, "opensim.log")
        self.proc = None
        self._log_fp = None
        self.pos = 0

    def configure(self):
        archive = download(DIST, dist_archive_path(cache=self.cache), expected_sha256=DIST_SHA256)
        safe_extract_zip(archive, self.work)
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
        primary_region = self.regions[0]["name"]
        # A default region is what gives new accounts a home ("Unable to set home for account" otherwise): teleport home needs one.
        common = _replace_ini(
            common,
            r'^\s*Region_Welcome_Area = .*$',
            f'    Region_{primary_region.replace(" ", "_")} = "DefaultRegion, DefaultHGRegion, FallbackRegion"',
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
        region_blocks = []
        for r in self.regions:
            region_blocks.append(
                f"[{r['name']}]\nRegionUUID = {r['uuid']}\nLocation = {r['location']}\nSizeX = 256\nSizeY = 256\n"
                f"InternalAddress = 0.0.0.0\nInternalPort = {r['udp_port']}\nAllowAlternatePorts = False\nExternalHostName = 127.0.0.1\n"
            )
        with open(f"{b}/Regions/Regions.ini", "w", encoding="utf-8") as f:
            f.write("\n".join(region_blocks))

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
        region_alt = "|".join(re.escape(r["name"]) for r in self.regions)
        self.start(); self.wait(rf"Region \((?:{region_alt}|root)\) # ", 300, "OpenSim console")
        log("OpenSim is up")
        for username, password, email in self.accounts:
            self.send(f"create user {username} {password} {email}"); self.wait(r"created successfully", 60, f"account creation ({username})")
            log("account created:", username)

    def load_oar(self, path, merge, region=None):
        target_region = region or self.regions[0]["name"]
        flags = "--merge --force-parcels" if merge else "--force-terrain --force-parcels"  # parcels carry the music/media settings
        self.send(f'change region "{target_region}"'); self.send(f'load oar {flags} "{path}"')
        self.wait(r"Successfully loaded archive", 900, f"OAR load ({target_region})")
        m = re.findall(r"Loaded (\d+) scene objects", self.text()); log("OAR loaded:", f"[{target_region}]", path, f"({m[-1]} objects)" if m else "")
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
    return subprocess.call([os.path.join(ROOT, "gradlew"), "--no-daemon", "-Plinkpoint.jvmOnly=true", *args], cwd=ROOT, env=dict(os.environ, **(env or {})))

def oar_asset_ids(path, verified=False):
    """Ids of assets a .tgz/.oar actually contains (archives often omit assets they reference); cached next to the file."""
    out = path + ".ids"
    if os.path.exists(out):
        if os.path.getsize(out) == 0:
            os.remove(out)
        elif not verified and os.path.getmtime(out) < os.path.getmtime(path):
            os.remove(out)
    if not os.path.exists(out):
        log("indexing archive assets (once)"); ids = set()
        with tarfile.open(path, "r:gz") as t:
            for m in t:
                if m.name.startswith("assets/"): ids.add(os.path.basename(m.name).split("_")[0])
        tmp = out + ".part"
        try:
            with open(tmp, "w", encoding="utf-8") as f:
                f.write("\n".join(sorted(ids)))
            os.replace(tmp, out)
        except BaseException:
            if os.path.exists(tmp):
                try:
                    os.remove(tmp)
                except OSError:
                    pass
            raise
    return out

def download_big_oar(cache=None):
    """Download and SHA-256 verify the big real-world OAR using configured mirrors, multi-part URLs, or default URL."""
    cache_dir = CACHE if cache is None else cache
    dest = os.path.join(cache_dir, BIG_OAR_FILENAME)
    part_urls = resolve_big_oar_part_urls()
    if part_urls:
        mirrors = BIG_OAR_MIRROR_URLS if BIG_OAR == DEFAULT_BIG_OAR else ()
        if mirrors:
            try:
                return download(
                    mirrors,
                    dest,
                    expected_sha256=BIG_OAR_SHA256,
                    remediation=BIG_OAR_FAILURE_REMEDIATION,
                )
            except SystemExit as exc:
                log(f"mirror download failed ({exc}); falling back to {len(part_urls)} multi-part URL(s)")
        return download_multipart(
            part_urls,
            dest,
            expected_sha256=BIG_OAR_SHA256,
            remediation=BIG_OAR_FAILURE_REMEDIATION,
        )
    return download(
        resolve_big_oar_urls(),
        dest,
        expected_sha256=BIG_OAR_SHA256,
        remediation=BIG_OAR_FAILURE_REMEDIATION,
    )

def check_big_oar_source(cache=None):
    """Verify that either a valid cached big OAR or a reachable remote source (mirror or all parts) exists."""
    cache_dir = CACHE if cache is None else cache
    dest = os.path.join(cache_dir, BIG_OAR_FILENAME)
    expected = (BIG_OAR_SHA256 or "").strip().lower()
    if not re.fullmatch(r"[0-9a-f]{64}", expected):
        sys.exit(
            f"missing or invalid expected SHA-256 for big OAR: {BIG_OAR_SHA256!r} "
            f"(set OPENSIM_BIG_OAR_SHA256). Remediation: {BIG_OAR_FAILURE_REMEDIATION}"
        )
    if os.path.exists(dest) and os.path.getsize(dest) > 0:
        actual = sha256_file(dest)
        if actual == expected:
            log(f"big OAR source check OK: verified cached archive {dest} ({actual[:12]}...)")
            return True
        log(f"cached big OAR {dest} failed SHA-256 check (expected {expected}, got {actual}); checking remote sources")
    errors = []
    part_urls = resolve_big_oar_part_urls()
    if part_urls:
        part_errors = []
        for part_url in part_urls:
            status = preflight_url_status(part_url)
            if not _preflight_status_is_reachable(status):
                desc = f"HTTP {status}" if status is not None else "unreachable"
                part_errors.append(f"preflight failed ({desc}): {part_url}")
        if not part_errors:
            log(f"big OAR source check OK: all {len(part_urls)} part URL(s) passed preflight")
            return True
        errors.extend(part_errors)
    urls = resolve_big_oar_urls()
    for candidate_url in urls:
        status = preflight_url_status(candidate_url)
        if _preflight_status_is_reachable(status):
            log(f"big OAR source check OK: {candidate_url} passed preflight (HTTP {status})")
            return True
        desc = f"HTTP {status}" if status is not None else "unreachable"
        errors.append(f"preflight failed ({desc}): {candidate_url}")
    all_checked = list(part_urls) + list(urls)
    sys.exit(_format_download_failure(dest, all_checked, errors, remediation=BIG_OAR_FAILURE_REMEDIATION))

def dist_archive_path(cache=None):
    """Return the canonical cached archive path for the pinned OpenSim distribution."""
    target_cache = CACHE if cache is None else cache
    return os.path.join(target_cache, f"opensim-{VERSION}.zip")

def resolve_dist_metadata(cache=None, dist_url=None, dist_sha256=None):
    """Resolve version, SHA-256, cache key, and archive path for the OpenSim distribution."""
    url = DIST if dist_url is None else dist_url
    expected = (DIST_SHA256 if dist_sha256 is None else dist_sha256).strip().lower()
    if not re.fullmatch(r"[0-9a-f]{64}", expected):
        sys.exit(
            f"missing or invalid expected SHA-256 for {url}: {dist_sha256 if dist_sha256 is not None else DIST_SHA256!r} "
            "(set OPENSIM_DIST_SHA256)"
        )
    match = re.search(r"/releases/download/([^/]+)/", url)
    raw_tag = match.group(1) if match else "custom"
    release_tag = re.sub(r"[^A-Za-z0-9._-]+", "-", raw_tag).strip("-") or "custom"
    cache_key = f"opensim-dist-{VERSION}-{release_tag}-{expected[:8]}"
    return {
        "version": VERSION,
        "sha256": expected,
        "cache_key": cache_key,
        "archive_path": dist_archive_path(cache=cache),
    }

def resolve_dist(cache=None, github_output=None):
    """Print OpenSim distribution metadata and append it to GITHUB_OUTPUT when configured."""
    meta = resolve_dist_metadata(cache=cache)
    lines = [
        f"version={meta['version']}",
        f"sha256={meta['sha256']}",
        f"cache_key={meta['cache_key']}",
        f"archive_path={meta['archive_path']}",
    ]
    out_path = os.environ.get("GITHUB_OUTPUT", "") if github_output is None else github_output
    if out_path:
        with open(out_path, "a", encoding="utf-8") as fh:
            for line in lines:
                fh.write(line + "\n")
    for line in lines:
        print(line, flush=True)
    return meta

def prepare_dist(cache=None):
    """Download and SHA-256 verify the pinned OpenSim distribution archive."""
    archive = download(DIST, dist_archive_path(cache=cache), expected_sha256=DIST_SHA256)
    log(f"OpenSim {VERSION} distribution ready: {archive}")
    return archive

def prepare_big_oar(cache=None):
    """Download, SHA-256 verify, and build the .ids asset index for the big real-world OAR."""
    oar_path = download_big_oar(cache=cache)
    ids_path = oar_asset_ids(oar_path, verified=True)
    log(f"big OAR ready: {oar_path} (index {ids_path})")
    return oar_path, ids_path

def prefetch_big_oar(cache=None):
    """Alias for prepare_big_oar() retained for --prefetch-big-oar callers."""
    return prepare_big_oar(cache=cache)

def build_arg_parser():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--tests", action="append", help="Gradle --tests pattern to run; may be repeated (default: stable OpenSim live suites)")
    ap.add_argument("--profile", choices=CANONICAL_WORKLOAD_PROFILES, help="run a deterministic self-contained OAR reference workload profile benchmark")
    ap.add_argument("--all-profiles", action="store_true", help="run all four canonical OAR reference workload profiles sequentially")
    ap.add_argument("--seed", type=int, default=DEFAULT_WORKLOAD_SEED, help=f"deterministic seed for workload OAR generation (default: {DEFAULT_WORKLOAD_SEED})")
    ap.add_argument("--samples", type=int, default=1, help="number of workload benchmark samples to run against one booted OpenSim instance (default: 1)")
    ap.add_argument("--report-dir", default=None, help="directory for JSON workload benchmark reports (default: <work>/reports)")
    ap.add_argument(
        "--latency-report-dir",
        default=None,
        help="directory for per-sample LiveLatencyReport JSON files (workload samples > 1 write under sample-1..sample-N)",
    )
    ap.add_argument("--strict-budgets", action="store_true", help="enforce strict LiveLatencyBudgets (sets OPENSIM_BUDGET_MODE=strict for :core:liveTest)")
    ap.add_argument("--include-probes", action="store_true", help="include experimental simulator probes (such as MaterialIdsOpenSimLiveTest) and set OPENSIM_PROBE_MATERIALS=1")
    ap.add_argument("--no-tests", action="store_true", help="only boot and populate OpenSim (implies --keep), for poking at it by hand")
    ap.add_argument("--resolve-dist", action="store_true", help="print OpenSim distribution metadata (and write GITHUB_OUTPUT if set), then exit without booting OpenSim")
    ap.add_argument("--prepare-dist", action="store_true", help="download and SHA-256 verify the OpenSim distribution archive, then exit without booting OpenSim")
    ap.add_argument("--prepare-big-oar", action="store_true", help="download/verify the big real-world OAR and generate its .ids sidecar, then exit")
    ap.add_argument("--check-big-oar-source", action="store_true", help="verify cached big OAR or reachable mirror/part URLs, then exit without booting OpenSim")
    ap.add_argument("--big", action="store_true")
    ap.add_argument("--prefetch-big-oar", action="store_true", help="download, SHA-256 verify, and index the big real-world OAR, then exit without starting OpenSim")
    ap.add_argument("--keep", action="store_true")
    ap.add_argument("--oar")
    ap.add_argument("--login-port", type=int, default=LOGIN_PORT, help=f"OpenSim HTTP login port (default: {LOGIN_PORT}, env OPENSIM_LOGIN_PORT)")
    ap.add_argument("--udp-port", type=int, default=UDP_PORT, help=f"Primary region UDP port (default: {UDP_PORT}, env OPENSIM_UDP_PORT)")
    ap.add_argument("--neighbour-udp-port", type=int, default=NEIGHBOUR_UDP, help=f"Neighbour region UDP port (default: {NEIGHBOUR_UDP}, env OPENSIM_NEIGHBOUR_UDP_PORT)")
    ap.add_argument("--meshes", default="1200")
    ap.add_argument("--textures", default="400")
    ap.add_argument("--sculpts", default="100")
    return ap

BUDGET_PASSTHROUGH_ENV_KEYS = (
    "OPENSIM_BUDGET_MODE",
    "OPENSIM_LATENCY_BUDGET_MODE",
    "OPENSIM_STRICT_BUDGETS",
)


def apply_budget_env(env, strict_budgets=False, source_env=None):
    """Apply budget mode environment variables to :core:liveTest, defaulting to strict unless overridden."""
    src = os.environ if source_env is None else source_env
    if strict_budgets:
        env["OPENSIM_BUDGET_MODE"] = "strict"
        env["OPENSIM_STRICT_BUDGETS"] = "1"
        return env
    for key in BUDGET_PASSTHROUGH_ENV_KEYS:
        val = src.get(key)
        if val is not None and str(val).strip():
            env[key] = str(val).strip()
    if not any(k in env for k in BUDGET_PASSTHROUGH_ENV_KEYS):
        env["OPENSIM_BUDGET_MODE"] = "strict"
    return env


def run_workload_profile(profile_name, args, work_dir=None):
    samples = getattr(args, "samples", 1)
    if samples is None:
        samples = 1
    if isinstance(samples, bool) or not isinstance(samples, int) or samples < 1:
        sys.exit(f"--samples must be >= 1 (got {samples!r})")
    spec = resolve_profile_spec(profile_name, udp_port=args.udp_port, neighbour_udp=args.neighbour_udp_port)
    extra_ports = [r["udp_port"] for r in spec["regions"][2:]]
    validate_ports(args.login_port, args.udp_port, args.neighbour_udp_port, extra_udp_ports=extra_ports)
    target_work = work_dir or WORK
    shutil.rmtree(target_work, ignore_errors=True)
    os.makedirs(target_work, exist_ok=True)
    report_dir = os.path.abspath(args.report_dir) if args.report_dir else os.path.join(WORK, "reports")
    os.makedirs(report_dir, exist_ok=True)
    if samples > 1:
        if os.path.basename(os.path.normpath(report_dir)) == profile_name:
            profile_report_dir = report_dir
        else:
            profile_report_dir = os.path.join(report_dir, profile_name)
        os.makedirs(profile_report_dir, exist_ok=True)
        for existing in os.listdir(profile_report_dir):
            if existing.endswith(".json"):
                os.remove(os.path.join(profile_report_dir, existing))
        sample_report_paths = [
            os.path.join(profile_report_dir, f"sample-{idx}.json")
            for idx in range(1, samples + 1)
        ]
        report_path = profile_report_dir
    else:
        report_path = os.path.join(report_dir, f"{profile_name}.json")
        sample_report_paths = [report_path]

    latency_report_dir_arg = getattr(args, "latency_report_dir", None)
    sample_latency_dirs = None
    if latency_report_dir_arg:
        latency_base_dir = os.path.abspath(latency_report_dir_arg)
        os.makedirs(latency_base_dir, exist_ok=True)
        if samples > 1:
            for existing in os.listdir(latency_base_dir):
                existing_path = os.path.join(latency_base_dir, existing)
                if re.fullmatch(r"sample-\d+", existing) and os.path.isdir(existing_path):
                    shutil.rmtree(existing_path, ignore_errors=True)
            sample_latency_dirs = []
            for idx in range(1, samples + 1):
                sample_latency_dir = os.path.join(latency_base_dir, f"sample-{idx}")
                os.makedirs(sample_latency_dir, exist_ok=True)
                sample_latency_dirs.append(sample_latency_dir)
        else:
            sample_latency_dirs = [latency_base_dir]

    region_oars = []
    for r in spec["regions"]:
        oar_path = os.path.join(target_work, f"linkpoint-{profile_name}-r{r['region_index']}.oar")
        oar_args = f"--profile {profile_name} --seed {args.seed} --region-index {r['region_index']} --output {oar_path}"
        if gradle("-q", ":mockgrid:runOar", f"--args={oar_args}") != 0:
            sys.exit(f"could not build workload OAR for profile {profile_name} (region {r['name']})")
        region_oars.append((r, oar_path))

    sim = OpenSim(
        work=target_work,
        cache=CACHE,
        login_port=args.login_port,
        udp_port=args.udp_port,
        neighbour_udp=args.neighbour_udp_port,
        regions=spec["regions"],
        accounts=spec["accounts"],
    )
    sim.configure()
    rc = 1
    primary_user, primary_pass, _ = spec["accounts"][0]
    env = {
        "OPENSIM_LOGIN_URL": f"http://127.0.0.1:{args.login_port}/",
        "OPENSIM_USER": primary_user,
        "OPENSIM_PASSWORD": primary_pass,
        "OPENSIM_REGION": spec["regions"][0]["name"],
        "OPENSIM_PROFILES": "1",
        "OPENSIM_HOME": "1",
        "OPENSIM_WORKLOAD_PROFILE": profile_name,
        "OPENSIM_WORKLOAD_SEED": str(args.seed),
        "OPENSIM_WORKLOAD_REPORT": sample_report_paths[0],
        "OPENSIM_REGIONS": ",".join(r["name"] for r in spec["regions"]),
        "OPENSIM_ACCOUNTS": ";".join(f"{u}:{p}" for u, p, _ in spec["accounts"]),
    }
    if len(spec["regions"]) > 1:
        env["OPENSIM_NEIGHBOUR"] = spec["regions"][1]["name"]
    if len(spec["accounts"]) > 1:
        env["OPENSIM_USER2"] = spec["accounts"][1][0]
        env["OPENSIM_PASSWORD2"] = spec["accounts"][1][1]
    apply_budget_env(env, strict_budgets=getattr(args, "strict_budgets", False))

    try:
        sim.boot()
        for r, oar_path in region_oars:
            sim.load_oar(oar_path, merge=False, region=r["name"])
        if args.no_tests:
            rc = 0
        else:
            rc = 0
            uses_pbr = int(spec.get("tier", {}).get("pbrMaterialCount", 0)) > 0
            if uses_pbr:
                log(f"running untimed PBR material pre-warm pass ({profile_name}) before measured samples")
                prewarm_env = {k: v for k, v in env.items() if k != "OPENSIM_WORKLOAD_REPORT"}
                prewarm_env["OPENSIM_PBR_PREWARM_ONLY"] = "1"
                prewarm_env["OPENSIM_LATENCY_REPORT_DIR"] = os.path.join(target_work, "prewarm-live-latency")
                rc = gradle(":core:liveTest", "--rerun", "--tests", WORKLOAD_BENCHMARK_TEST, "-i", env=prewarm_env)
            if rc == 0:
                for idx, sample_path in enumerate(sample_report_paths, start=1):
                    if samples > 1:
                        log(f"running workload sample {idx}/{samples} ({profile_name}) -> {sample_path}")
                    sample_env = dict(env, OPENSIM_WORKLOAD_REPORT=sample_path)
                    if sample_latency_dirs is not None:
                        sample_env["OPENSIM_LATENCY_REPORT_DIR"] = sample_latency_dirs[idx - 1]
                    if uses_pbr:
                        sample_env["OPENSIM_DENSE_PBR_REQUIRE_PRELOADED_BINDINGS"] = "1"
                    sample_rc = gradle(":core:liveTest", "--rerun", "--tests", WORKLOAD_BENCHMARK_TEST, "-i", env=sample_env)
                    if sample_rc != 0:
                        rc = sample_rc
                        break
    finally:
        if args.keep or args.no_tests:
            log(f"leaving OpenSim running ({profile_name}): login http://127.0.0.1:{args.login_port}/  user '{primary_user}' / '{primary_pass}'  log {sim.logfile}")
        else:
            sim.stop()

    report_data = None
    if samples > 1:
        loaded_samples = []
        for sample_path in sample_report_paths:
            if os.path.isfile(sample_path):
                with open(sample_path, encoding="utf-8") as fh:
                    loaded_samples.append(json.load(fh))
        if loaded_samples:
            report_data = loaded_samples
            log(f"workload reports ({profile_name}, {len(loaded_samples)}/{samples} samples) -> {report_path}")
            print(json.dumps(loaded_samples[-1], indent=2), flush=True)
    elif os.path.isfile(report_path):
        with open(report_path, encoding="utf-8") as fh:
            report_data = json.load(fh)
        log(f"workload report ({profile_name}) -> {report_path}")
        print(json.dumps(report_data, indent=2), flush=True)
    log(f"PROFILE {profile_name}:", "PASS" if rc == 0 else "FAIL")
    return rc, report_path, report_data

def main(argv=None):
    a = build_arg_parser().parse_args(argv)
    if a.resolve_dist:
        resolve_dist()
        return 0
    if a.prepare_dist:
        prepare_dist()
        return 0
    if a.check_big_oar_source:
        check_big_oar_source()
        return 0
    if a.prepare_big_oar:
        prepare_big_oar()
        return 0
    if a.prefetch_big_oar:
        prefetch_big_oar(cache=CACHE)
        return 0
    if a.profile and a.all_profiles:
        sys.exit("cannot combine --profile and --all-profiles")
    validate_ports(a.login_port, a.udp_port, a.neighbour_udp_port)
    need("dotnet", ".NET 8 runtime, e.g. apt-get install -y dotnet-sdk-8.0"); need("java", "JDK 17+")
    if sys.platform.startswith("linux"):
        if subprocess.run("PATH=$PATH:/usr/sbin ldconfig -p | grep -q gdiplus", shell=True).returncode != 0:
            sys.exit("missing libgdiplus (apt-get install -y libgdiplus); OpenSim cannot start without it")
    if a.profile:
        rc, _, _ = run_workload_profile(a.profile, a)
        sys.exit(rc)
    if a.all_profiles:
        report_dir = os.path.abspath(a.report_dir) if a.report_dir else os.path.join(WORK, "reports")
        os.makedirs(report_dir, exist_ok=True)
        manifest = load_canonical_workloads()
        summary = {
            "manifestVersion": manifest["schemaVersion"],
            "manifestSha256": compute_manifest_sha256(manifest),
            "executionMode": EXECUTION_MODE_HEADLESS_JVM_PROTOCOL,
            "seed": a.seed,
            "profiles": {},
        }
        overall_rc = 0
        for profile_name in CANONICAL_WORKLOAD_PROFILES:
            profile_args = argparse.Namespace(**vars(a))
            if getattr(a, "latency_report_dir", None):
                profile_args.latency_report_dir = os.path.join(
                    os.path.abspath(a.latency_report_dir),
                    profile_name,
                )
            rc, report_path, report_data = run_workload_profile(
                profile_name,
                profile_args,
                work_dir=os.path.join(WORK, f"profile-{profile_name}"),
            )
            summary["profiles"][profile_name] = {
                "status": "PASS" if rc == 0 else "FAIL",
                "report_path": report_path,
                "metrics": report_data,
            }
            if rc != 0:
                overall_rc = rc
        summary_path = os.path.join(report_dir, "summary.json")
        with open(summary_path, "w", encoding="utf-8") as fh:
            json.dump(summary, fh, indent=2)
            fh.write("\n")
        log(f"combined workload summary -> {summary_path}")
        log("RESULT:", "PASS" if overall_rc == 0 else "FAIL")
        sys.exit(overall_rc)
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
    apply_budget_env(env, strict_budgets=getattr(a, "strict_budgets", False))
    try:
        sim.boot(); sim.load_oar(gen, merge=True)
        rc = 0 if a.no_tests else gradle(":core:liveTest", "--rerun", *[x for t in selected_tests for x in ("--tests", t)], "-i", env=env)  # prints LIVE lines
        big = a.oar
        big_verified = False
        if a.big and not big:
            big = download_big_oar(cache=CACHE)
            big_verified = True
        if big and rc == 0:
            sim.load_oar(big, merge=False)
            ids = oar_asset_ids(big, verified=big_verified) if big.endswith((".tgz", ".gz", ".oar")) else None
            e2 = dict(env, OPENSIM_BIG="1", MESHES=a.meshes, TEXTURES=a.textures, SCULPTS=a.sculpts, **({"OPENSIM_ASSET_IDS": ids} if ids else {}))
            rc = gradle(":core:liveTest", "--rerun", "--tests", "app.linkpoint.core.OpenSimLiveTest.realWorldContentSummary", "-i", env=e2)
    finally:
        if a.keep or a.no_tests: log(f"leaving OpenSim running: login http://127.0.0.1:{a.login_port}/  user '{USER}' / '{PASSWORD}'  log {sim.logfile}")
        else: sim.stop()
    log("RESULT:", "PASS" if rc == 0 else "FAIL"); sys.exit(rc)

if __name__ == "__main__": main()
