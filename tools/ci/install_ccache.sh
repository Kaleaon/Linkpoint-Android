#!/usr/bin/env bash
# Installs ccache on Linux CI runners and local Ubuntu environments.
#
# Usage:
#   ./tools/ci/install_ccache.sh --resolve
#       Resolves the pinned static Linux x86_64 ccache version, SHA-256 digest
#       from tools/ci/ccache.sha256, cache key, install directory, and binary
#       path, writing them to $GITHUB_OUTPUT when running in GitHub Actions.
#   ./tools/ci/install_ccache.sh --static
#       Restores or downloads the official archive, verifies SHA-256 against
#       tools/ci/ccache.sha256 before extraction on every invocation, extracts
#       the static ccache binary into the resolved directory, verifies
#       `ccache --version`, and writes a `.ccache-version` stamp file.
#   ./tools/ci/install_ccache.sh
#       Standalone fallback for local or non-cached Ubuntu environments:
#       installs ccache via noninteractive apt-get with Acquire::Retries and a
#       bounded exponential-backoff retry loop (max 3 attempts; 5s and 15s
#       delays). Short-circuits with zero network calls when `ccache` is
#       already on PATH.
#
# Restricts `apt-get update` to official Ubuntu archive sources when available
# (DEB822 ubuntu.sources or legacy sources.list) so third-party APT repository
# outages in /etc/apt/sources.list.d/ cannot block ccache installation.

set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
CCACHE_STATIC_VERSION="${CCACHE_STATIC_VERSION:-4.14.4}"
MANIFEST_FILE="${CCACHE_MANIFEST_FILE:-${SCRIPT_DIR}/ccache.sha256}"

MAX_ATTEMPTS=3
RETRY_DELAYS=(5 15)
APT_UBUNTU_SOURCES_FILE="${APT_UBUNTU_SOURCES_FILE-/etc/apt/sources.list.d/ubuntu.sources}"
APT_LEGACY_SOURCES_FILE="${APT_LEGACY_SOURCES_FILE-/etc/apt/sources.list}"

MODE="apt"
while [[ $# -gt 0 ]]; do
    case "$1" in
        --resolve)
            MODE="resolve"
            shift
            ;;
        --static)
            MODE="static"
            shift
            ;;
        -h|--help)
            echo "Usage: $0 [--resolve | --static]"
            exit 0
            ;;
        *)
            echo "[install_ccache] ERROR: Unknown argument: $1" >&2
            echo "Usage: $0 [--resolve | --static]" >&2
            exit 1
            ;;
    esac
done

verify_sha256_file() {
    local expected="$1"
    local file_path="$2"
    if command -v sha256sum >/dev/null 2>&1; then
        echo "${expected}  ${file_path}" | sha256sum -c -
    elif command -v shasum >/dev/null 2>&1; then
        echo "${expected}  ${file_path}" | shasum -a 256 -c -
    else
        echo "[install_ccache] ERROR: neither sha256sum nor shasum is available to verify ${file_path}." >&2
        return 1
    fi
}

resolve_static_metadata() {
    if [[ ! -f "${MANIFEST_FILE}" ]]; then
        echo "[install_ccache] ERROR: Checksum manifest not found at ${MANIFEST_FILE}" >&2
        exit 1
    fi

    ARCHIVE_NAME="ccache-${CCACHE_STATIC_VERSION}-linux-x86_64-musl-static.tar.gz"
    EXPECTED_SHA256="$(awk -v target="${ARCHIVE_NAME}" '
        /^[[:space:]]*#/ || /^[[:space:]]*$/ { next }
        $2 == target { print $1; exit }
    ' "${MANIFEST_FILE}")"

    if [[ -z "${EXPECTED_SHA256}" ]]; then
        cat >&2 <<EOF
[install_ccache] ERROR: No SHA-256 entry found for '${ARCHIVE_NAME}' in ${MANIFEST_FILE}.
To upgrade the pinned static ccache binary:
  1. Download ${ARCHIVE_NAME} from https://github.com/ccache/ccache/releases/tag/v${CCACHE_STATIC_VERSION}
     and add its verified SHA-256 digest to tools/ci/ccache.sha256.
  2. Update CCACHE_STATIC_VERSION in tools/ci/install_ccache.sh.
EOF
        exit 1
    fi

    if [[ ! "${EXPECTED_SHA256}" =~ ^[0-9a-f]{64}$ ]]; then
        echo "[install_ccache] ERROR: Invalid SHA-256 digest '${EXPECTED_SHA256}' for '${ARCHIVE_NAME}' in ${MANIFEST_FILE}" >&2
        exit 1
    fi

    CCACHE_DIR_INSTALL="${CCACHE_INSTALL_DIR:-${RUNNER_TEMP:-/tmp}/ccache-bin-${CCACHE_STATIC_VERSION}}"
    CCACHE_BIN="${CCACHE_DIR_INSTALL}/bin/ccache"
    STAMP_FILE="${CCACHE_DIR_INSTALL}/.ccache-version"
    ARCHIVE_CACHE_DIR="${CCACHE_ARCHIVE_CACHE_DIR:-${CCACHE_DIR_INSTALL}-archive}"
    CACHED_ARCHIVE="${ARCHIVE_CACHE_DIR}/${ARCHIVE_NAME}"
    CACHE_KEY="ccache-bin-linux-x86_64-${CCACHE_STATIC_VERSION}-${EXPECTED_SHA256:0:8}-archive-v1"
}

if [[ "${MODE}" == "resolve" ]]; then
    resolve_static_metadata
    if [[ -n "${GITHUB_OUTPUT:-}" ]]; then
        {
            echo "version=${CCACHE_STATIC_VERSION}"
            echo "archive=${ARCHIVE_NAME}"
            echo "archive_path=${CACHED_ARCHIVE}"
            echo "sha256=${EXPECTED_SHA256}"
            echo "cache_key=${CACHE_KEY}"
            echo "dir=${CCACHE_DIR_INSTALL}"
            echo "bin=${CCACHE_BIN}"
        } >> "${GITHUB_OUTPUT}"
    fi
    echo "version=${CCACHE_STATIC_VERSION}"
    echo "archive=${ARCHIVE_NAME}"
    echo "archive_path=${CACHED_ARCHIVE}"
    echo "sha256=${EXPECTED_SHA256}"
    echo "cache_key=${CACHE_KEY}"
    echo "dir=${CCACHE_DIR_INSTALL}"
    echo "bin=${CCACHE_BIN}"
    exit 0
fi

if [[ "${MODE}" == "static" ]]; then
    resolve_static_metadata

    if [[ "${CCACHE_ALLOW_NON_X86_64:-0}" != "1" ]]; then
        HOST_OS="$(uname -s)"
        HOST_ARCH="$(uname -m)"
        if [[ "${HOST_OS}" != "Linux" || "${HOST_ARCH}" != "x86_64" ]]; then
            echo "[install_ccache] ERROR: Static ccache archive requires Linux x86_64 (found ${HOST_OS} ${HOST_ARCH})." >&2
            exit 1
        fi
    fi

    # Cache entries are untrusted. Only the pinned archive may be restored; never
    # execute an existing or restored binary, even with a matching version stamp.
    if [[ -L "${CCACHE_DIR_INSTALL}" || -L "${ARCHIVE_CACHE_DIR}" ]]; then
        echo "[install_ccache] ERROR: Refusing symlinked static ccache directories." >&2
        exit 1
    fi
    rm -rf "${CCACHE_DIR_INSTALL}/bin" "${STAMP_FILE}"
    mkdir -p "${ARCHIVE_CACHE_DIR}"

    DOWNLOAD_URL="${CCACHE_DOWNLOAD_URL:-https://github.com/ccache/ccache/releases/download/v${CCACHE_STATIC_VERSION}/${ARCHIVE_NAME}}"
    WORK_TMP="$(mktemp -d)"
    ARCHIVE_PATH="${WORK_TMP}/${ARCHIVE_NAME}"
    cleanup_static_tmp() {
        rm -rf "${WORK_TMP}"
    }
    trap cleanup_static_tmp EXIT

    archive_verified=false
    if [[ -f "${CACHED_ARCHIVE}" && ! -L "${CACHED_ARCHIVE}" ]]; then
        if cp -- "${CACHED_ARCHIVE}" "${ARCHIVE_PATH}" &&
            verify_sha256_file "${EXPECTED_SHA256}" "${ARCHIVE_PATH}"; then
            archive_verified=true
            echo "[install_ccache] Using checksum-verified cached official archive."
        else
            echo "[install_ccache] WARNING: Cached archive failed checksum; downloading official archive." >&2
            rm -f "${ARCHIVE_PATH}"
        fi
    fi

    last_rc=0
    for ((attempt = 1; attempt <= MAX_ATTEMPTS; attempt++)); do
        if [[ "${archive_verified}" == "true" ]]; then
            break
        fi
        echo "[install_ccache] Attempt ${attempt}/${MAX_ATTEMPTS}: downloading static ccache v${CCACHE_STATIC_VERSION} (${ARCHIVE_NAME})..."
        rm -f "${ARCHIVE_PATH}"
        rc=0
        curl -fsSL -o "${ARCHIVE_PATH}" "${DOWNLOAD_URL}" || rc=$?
        if [[ "${rc}" -eq 0 ]]; then
            verify_sha256_file "${EXPECTED_SHA256}" "${ARCHIVE_PATH}" || rc=$?
        fi
        if [[ "${rc}" -eq 0 ]]; then
            last_rc=0
            archive_verified=true
            break
        fi
        last_rc="${rc}"
        if [[ "${attempt}" -lt "${MAX_ATTEMPTS}" ]]; then
            delay="${RETRY_DELAYS[$((attempt - 1))]}"
            echo "[install_ccache] WARNING: static download/verify attempt ${attempt}/${MAX_ATTEMPTS} failed (exit ${rc}); retrying in ${delay}s..." >&2
            sleep "${delay}"
        else
            echo "[install_ccache] ERROR: static download/verify attempt ${attempt}/${MAX_ATTEMPTS} failed (exit ${rc}); no retries remaining." >&2
        fi
    done

    if [[ "${archive_verified}" != "true" ]]; then
        if [[ "${last_rc}" -eq 0 ]]; then
            exit 1
        fi
        exit "${last_rc}"
    fi

    # Store only the verified official archive under the cache path. The binary
    # is freshly extracted from the verified private copy every invocation.
    rm -f -- "${CACHED_ARCHIVE}"
    cp -- "${ARCHIVE_PATH}" "${CACHED_ARCHIVE}"

    EXTRACT_DIR="${WORK_TMP}/extract"
    mkdir -p "${EXTRACT_DIR}"
    tar -xzf "${ARCHIVE_PATH}" -C "${EXTRACT_DIR}"

    EXTRACTED_BIN="$(find "${EXTRACT_DIR}" -maxdepth 3 -type f -name ccache | head -n 1)"
    if [[ -z "${EXTRACTED_BIN}" || ! -f "${EXTRACTED_BIN}" ]]; then
        echo "[install_ccache] ERROR: Expected ccache executable inside ${ARCHIVE_NAME}." >&2
        exit 1
    fi

    rm -rf "${CCACHE_DIR_INSTALL}/bin" "${STAMP_FILE}"
    mkdir -p "${CCACHE_DIR_INSTALL}/bin"
    cp "${EXTRACTED_BIN}" "${CCACHE_BIN}"
    chmod +x "${CCACHE_BIN}"

    if ! "${CCACHE_BIN}" --version >/dev/null 2>&1; then
        echo "[install_ccache] ERROR: Installed static ccache binary failed 'ccache --version' at ${CCACHE_BIN}." >&2
        rm -rf "${CCACHE_DIR_INSTALL}/bin" "${STAMP_FILE}"
        exit 1
    fi

    printf '%s\n' "${CCACHE_STATIC_VERSION}" > "${STAMP_FILE}"
    echo "[install_ccache] OK: Installed verified static ccache v${CCACHE_STATIC_VERSION} at ${CCACHE_BIN}."
    exit 0
fi

if command -v ccache >/dev/null 2>&1; then
    echo "[install_ccache] ccache is already installed at $(command -v ccache); skipping apt-get."
    exit 0
fi

if [[ "$(id -u)" -eq 0 ]]; then
    APT_PREFIX=(env DEBIAN_FRONTEND=noninteractive)
elif command -v sudo >/dev/null 2>&1; then
    APT_PREFIX=(sudo env DEBIAN_FRONTEND=noninteractive)
else
    echo "[install_ccache] ERROR: root privileges or sudo are required to install ccache." >&2
    exit 1
fi

APT_UPDATE_ARGS=(-o Acquire::Retries=3)
if [[ -n "${APT_UBUNTU_SOURCES_FILE}" && -f "${APT_UBUNTU_SOURCES_FILE}" && -s "${APT_UBUNTU_SOURCES_FILE}" ]]; then
    APT_UPDATE_ARGS+=(
        -o "Dir::Etc::sourcelist=${APT_UBUNTU_SOURCES_FILE}"
        -o "Dir::Etc::sourceparts=-"
        -o "APT::Get::List-Cleanup=0"
    )
    echo "[install_ccache] Isolating apt-get update to ${APT_UBUNTU_SOURCES_FILE}."
elif [[ -n "${APT_LEGACY_SOURCES_FILE}" && -f "${APT_LEGACY_SOURCES_FILE}" && -s "${APT_LEGACY_SOURCES_FILE}" ]] \
    && grep -Eq '^[[:space:]]*deb([[:space:]]|\[)' "${APT_LEGACY_SOURCES_FILE}" 2>/dev/null; then
    APT_UPDATE_ARGS+=(
        -o "Dir::Etc::sourcelist=${APT_LEGACY_SOURCES_FILE}"
        -o "Dir::Etc::sourceparts=-"
        -o "APT::Get::List-Cleanup=0"
    )
    echo "[install_ccache] Isolating apt-get update to ${APT_LEGACY_SOURCES_FILE}."
else
    echo "[install_ccache] No official Ubuntu APT source file found; falling back to default apt-get sources."
fi

last_rc=0
for ((attempt = 1; attempt <= MAX_ATTEMPTS; attempt++)); do
    echo "[install_ccache] Attempt ${attempt}/${MAX_ATTEMPTS}: running apt-get update and installing ccache..."

    rc=0
    "${APT_PREFIX[@]}" apt-get "${APT_UPDATE_ARGS[@]}" update || rc=$?
    if [[ "${rc}" -eq 0 ]]; then
        "${APT_PREFIX[@]}" apt-get -o Acquire::Retries=3 install -y --no-install-recommends --fix-missing ccache || rc=$?
    fi

    if [[ "${rc}" -eq 0 ]]; then
        last_rc=0
        break
    fi

    last_rc="${rc}"
    if [[ "${attempt}" -lt "${MAX_ATTEMPTS}" ]]; then
        delay="${RETRY_DELAYS[$((attempt - 1))]}"
        echo "[install_ccache] WARNING: attempt ${attempt}/${MAX_ATTEMPTS} failed with exit code ${rc}; retrying in ${delay}s..." >&2
        sleep "${delay}"
    else
        echo "[install_ccache] ERROR: attempt ${attempt}/${MAX_ATTEMPTS} failed with exit code ${rc}; no retries remaining." >&2
    fi
done

if [[ "${last_rc}" -ne 0 ]]; then
    echo "[install_ccache] ERROR: failed to install ccache after ${MAX_ATTEMPTS} attempts (last exit code: ${last_rc})." >&2
    exit "${last_rc}"
fi

if ! command -v ccache >/dev/null 2>&1; then
    echo "[install_ccache] ERROR: apt-get install succeeded, but 'ccache' is still not on PATH." >&2
    exit 1
fi

echo "[install_ccache] OK: ccache is installed at $(command -v ccache)."
