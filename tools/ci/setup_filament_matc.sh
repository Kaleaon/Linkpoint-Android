#!/usr/bin/env bash
# Resolves and installs the Linux Filament `matc` toolchain pinned by
# gradle/libs.versions.toml, verified against tools/ci/filament_matc.sha256.
#
# Usage:
#   ./tools/ci/setup_filament_matc.sh --resolve
#       Prints resolved version, sha256, cache_key, and dir, and writes them to
#       $GITHUB_OUTPUT when running in GitHub Actions.
#   ./tools/ci/setup_filament_matc.sh
#       Downloads, verifies SHA-256, extracts `matc` into the resolved dir, and
#       writes a companion `.filament-version` stamp file.

set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(cd "${SCRIPT_DIR}/../.." && pwd)"
VERSIONS_TOML="${VERSIONS_TOML:-${REPO_ROOT}/gradle/libs.versions.toml}"
MANIFEST_FILE="${MANIFEST_FILE:-${SCRIPT_DIR}/filament_matc.sha256}"

MODE="install"
while [[ $# -gt 0 ]]; do
    case "$1" in
        --resolve)
            MODE="resolve"
            shift
            ;;
        -h|--help)
            echo "Usage: $0 [--resolve]"
            exit 0
            ;;
        *)
            echo "ERROR: Unknown argument: $1" >&2
            echo "Usage: $0 [--resolve]" >&2
            exit 1
            ;;
    esac
done

if [[ ! -f "${VERSIONS_TOML}" ]]; then
    echo "ERROR: Version catalog not found at ${VERSIONS_TOML}" >&2
    exit 1
fi

if [[ ! -f "${MANIFEST_FILE}" ]]; then
    echo "ERROR: Checksum manifest not found at ${MANIFEST_FILE}" >&2
    exit 1
fi

FILAMENT_VERSION="$(sed -nE 's/^[[:space:]]*filament[[:space:]]*=[[:space:]]*"([0-9]+\.[0-9]+\.[0-9]+)".*/\1/p' "${VERSIONS_TOML}" | head -n 1)"
if [[ -z "${FILAMENT_VERSION}" ]]; then
    echo "ERROR: Could not parse filament version (major.minor.patch) from ${VERSIONS_TOML}" >&2
    exit 1
fi

ARCHIVE_NAME="filament-v${FILAMENT_VERSION}-linux.tgz"
EXPECTED_SHA256="$(awk -v target="${ARCHIVE_NAME}" '
    /^[[:space:]]*#/ || /^[[:space:]]*$/ { next }
    $2 == target { print $1; exit }
' "${MANIFEST_FILE}")"

if [[ -z "${EXPECTED_SHA256}" ]]; then
    cat >&2 <<EOF
ERROR: No SHA-256 entry found for '${ARCHIVE_NAME}' in ${MANIFEST_FILE}.
gradle/libs.versions.toml pins filament = "${FILAMENT_VERSION}".
To complete this Filament upgrade:
  1. Download ${ARCHIVE_NAME} from https://github.com/google/filament/releases/tag/v${FILAMENT_VERSION}
     and add its SHA-256 digest to tools/ci/filament_matc.sha256.
  2. Recompile all .filamat assets with:
       ./tools/ci/setup_filament_matc.sh
       MATC="\${RUNNER_TEMP:-/tmp}/filament-${FILAMENT_VERSION}/filament/bin/matc" ./tools/compile_materials.sh
  3. Commit the updated manifest and app/src/main/assets/materials/*.filamat files.
EOF
    exit 1
fi

if [[ ! "${EXPECTED_SHA256}" =~ ^[0-9a-f]{64}$ ]]; then
    echo "ERROR: Invalid SHA-256 digest '${EXPECTED_SHA256}' for '${ARCHIVE_NAME}' in ${MANIFEST_FILE}" >&2
    exit 1
fi

FILAMENT_DIR="${FILAMENT_INSTALL_DIR:-${RUNNER_TEMP:-/tmp}/filament-${FILAMENT_VERSION}}"
CACHE_KEY="filament-matc-linux-${FILAMENT_VERSION}-${EXPECTED_SHA256:0:8}"
MATC_BIN="${FILAMENT_DIR}/filament/bin/matc"
STAMP_FILE="${FILAMENT_DIR}/.filament-version"

if [[ "${MODE}" == "resolve" ]]; then
    if [[ -n "${GITHUB_OUTPUT:-}" ]]; then
        {
            echo "version=${FILAMENT_VERSION}"
            echo "sha256=${EXPECTED_SHA256}"
            echo "cache_key=${CACHE_KEY}"
            echo "dir=${FILAMENT_DIR}"
        } >> "${GITHUB_OUTPUT}"
    fi
    echo "version=${FILAMENT_VERSION}"
    echo "sha256=${EXPECTED_SHA256}"
    echo "cache_key=${CACHE_KEY}"
    echo "dir=${FILAMENT_DIR}"
    exit 0
fi

if [[ -x "${MATC_BIN}" && -f "${STAMP_FILE}" ]]; then
    EXISTING_VERSION="$(tr -d '[:space:]' < "${STAMP_FILE}")"
    if [[ "${EXISTING_VERSION}" == "${FILAMENT_VERSION}" ]]; then
        echo "Filament v${FILAMENT_VERSION} matc already installed at ${MATC_BIN}"
        exit 0
    fi
fi

FILAMENT_URL="https://github.com/google/filament/releases/download/v${FILAMENT_VERSION}/${ARCHIVE_NAME}"
FILAMENT_TGZ="${FILAMENT_DIR}/${ARCHIVE_NAME}"

mkdir -p "${FILAMENT_DIR}"
cleanup_archive() {
    rm -f "${FILAMENT_TGZ}"
}
trap cleanup_archive EXIT

echo "Downloading Filament v${FILAMENT_VERSION} (${ARCHIVE_NAME})..."
curl -fsSL -o "${FILAMENT_TGZ}" "${FILAMENT_URL}"
echo "${EXPECTED_SHA256}  ${FILAMENT_TGZ}" | sha256sum -c -
tar -xzf "${FILAMENT_TGZ}" -C "${FILAMENT_DIR}"
rm -f "${FILAMENT_TGZ}"

if [[ ! -x "${MATC_BIN}" ]]; then
    echo "ERROR: Expected executable matc at ${MATC_BIN} after extracting ${ARCHIVE_NAME}" >&2
    exit 1
fi

printf '%s\n' "${FILAMENT_VERSION}" > "${STAMP_FILE}"
echo "Installed Filament v${FILAMENT_VERSION} matc at ${MATC_BIN}"
