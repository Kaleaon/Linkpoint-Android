#!/usr/bin/env bash
set -euo pipefail

# Compiles all Filament .mat shader sources in materials/ into mobile OpenGL + Vulkan .filamat
# bundles under app/src/main/assets/materials/.
#
# Required binary: Filament `matc` matching the project's Filament runtime version in
# gradle/libs.versions.toml.
# Download from: https://github.com/google/filament/releases/tag/v<version>
#   - Linux:   filament-v<version>-linux.tgz   -> filament/bin/matc (or run ./tools/ci/setup_filament_matc.sh)
#   - macOS:   filament-v<version>-mac.tgz     -> filament/bin/matc
#   - Windows: filament-v<version>-windows.tgz -> filament/bin/matc.exe
#
# Usage:
#   MATC=/path/to/matc ./tools/compile_materials.sh
#   # or if `matc` is already on your PATH:
#   ./tools/compile_materials.sh

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
MATC_BIN="${MATC:-$(command -v matc || true)}"
SRC_DIR="${SRC_DIR:-${ROOT_DIR}/materials}"
INCLUDE_DIR="${INCLUDE_DIR:-${SRC_DIR}/include}"
OUT_DIR="${OUT_DIR:-${ROOT_DIR}/app/src/main/assets/materials}"
VERSIONS_TOML="${VERSIONS_TOML:-${ROOT_DIR}/gradle/libs.versions.toml}"

# Parse the pinned Filament version from gradle/libs.versions.toml before checking for matc.
FILAMENT_VERSION="$(sed -nE 's/^[[:space:]]*filament[[:space:]]*=[[:space:]]*"([0-9]+\.[0-9]+\.[0-9]+)".*/\1/p' "${VERSIONS_TOML}" | head -n 1)"
if [[ -z "${FILAMENT_VERSION}" ]]; then
    echo "ERROR: Could not parse filament version from ${VERSIONS_TOML}" >&2
    exit 1
fi

if [[ -z "${MATC_BIN}" || ! -x "${MATC_BIN}" ]]; then
    echo "ERROR: Filament 'matc' binary not found." >&2
    echo "Download Filament v${FILAMENT_VERSION} tools from https://github.com/google/filament/releases/tag/v${FILAMENT_VERSION}" >&2
    echo "(or on Linux run ./tools/ci/setup_filament_matc.sh)" >&2
    echo "and run: MATC=/path/to/filament/bin/matc ./tools/compile_materials.sh" >&2
    exit 1
fi

# Verify matc material format version matches the pinned Filament version in gradle/libs.versions.toml.
EXPECTED_MATC_VERSION="$(echo "${FILAMENT_VERSION}" | cut -d. -f2)"
MATC_VERSION_ERR="$(mktemp)"
ACTUAL_MATC_VERSION="$("${MATC_BIN}" --version 2>"${MATC_VERSION_ERR}" | tr -d '[:space:]' || true)"

if [[ "${ACTUAL_MATC_VERSION}" != "${EXPECTED_MATC_VERSION}" ]]; then
    echo "ERROR: matc material format version mismatch." >&2
    echo "  Expected matc material version: ${EXPECTED_MATC_VERSION} (for Filament ${FILAMENT_VERSION} in gradle/libs.versions.toml)" >&2
    echo "  Actual matc --version output:   ${ACTUAL_MATC_VERSION:-<empty>}" >&2
    if [[ -s "${MATC_VERSION_ERR}" ]]; then
        echo "  matc --version stderr:" >&2
        sed 's/^/    /' "${MATC_VERSION_ERR}" >&2
    fi
    rm -f "${MATC_VERSION_ERR}"
    echo "Download Filament v${FILAMENT_VERSION} from https://github.com/google/filament/releases/tag/v${FILAMENT_VERSION}" >&2
    exit 1
fi
rm -f "${MATC_VERSION_ERR}"

# Verify exact major.minor.patch Filament release version via companion .filament-version stamp
# (written by tools/ci/setup_filament_matc.sh), MATC_FILAMENT_VERSION env var, or path segment.
MATC_DIR="$(cd "$(dirname "${MATC_BIN}")" && pwd)"
ACTUAL_FILAMENT_VERSION=""
VERSION_SOURCE=""
for candidate in "${MATC_DIR}/.filament-version" "${MATC_DIR}/../.filament-version" "${MATC_DIR}/../../.filament-version"; do
    if [[ -f "${candidate}" ]]; then
        ACTUAL_FILAMENT_VERSION="$(tr -d '[:space:]' < "${candidate}")"
        VERSION_SOURCE="${candidate}"
        break
    fi
done

if [[ -z "${VERSION_SOURCE}" ]]; then
    if [[ -n "${MATC_FILAMENT_VERSION:-}" ]]; then
        ACTUAL_FILAMENT_VERSION="$(printf '%s' "${MATC_FILAMENT_VERSION}" | tr -d '[:space:]')"
        VERSION_SOURCE="MATC_FILAMENT_VERSION"
    elif [[ "${MATC_BIN}" =~ filament-v?([0-9]+\.[0-9]+\.[0-9]+) ]]; then
        ACTUAL_FILAMENT_VERSION="${BASH_REMATCH[1]}"
        VERSION_SOURCE="${MATC_BIN}"
    fi
fi

if [[ -n "${VERSION_SOURCE}" ]]; then
    if [[ "${ACTUAL_FILAMENT_VERSION}" != "${FILAMENT_VERSION}" ]]; then
        echo "ERROR: Exact Filament version mismatch detected via ${VERSION_SOURCE}." >&2
        echo "  Expected Filament version: ${FILAMENT_VERSION} (from gradle/libs.versions.toml)" >&2
        echo "  Actual matc version:       ${ACTUAL_FILAMENT_VERSION:-<empty>}" >&2
        echo "Reinstall Filament v${FILAMENT_VERSION} (./tools/ci/setup_filament_matc.sh) and retry." >&2
        exit 1
    fi
elif [[ "${CI:-}" == "true" || "${REQUIRE_EXACT_FILAMENT_VERSION:-}" == "1" ]]; then
    echo "ERROR: Unable to verify exact Filament release version for ${MATC_BIN}." >&2
    echo "  Expected Filament version: ${FILAMENT_VERSION} (from gradle/libs.versions.toml)." >&2
    echo "  Ensure the toolchain directory contains a .filament-version stamp file or use ./tools/ci/setup_filament_matc.sh." >&2
    exit 1
else
    echo "WARNING: Could not verify exact Filament release version for ${MATC_BIN} (only material version ${ACTUAL_MATC_VERSION} was verified; expected Filament ${FILAMENT_VERSION})." >&2
fi

mkdir -p "${OUT_DIR}"

TMP_DIR="$(mktemp -d)"
cleanup() {
    rm -rf "${TMP_DIR}"
}
trap cleanup EXIT

# Expand `//!include <file>` and conditional `//!define` / `//!ifdef` / `//!ifndef` / `//!endif`
# directives from materials/include/ into a temporary .mat file using single-pass POSIX awk
# (matching MatFileParser.expandIncludes() semantics).
expand_includes() {
    local src_file="$1"
    local dst_file="$2"
    INCLUDE_DIR="${INCLUDE_DIR}" SRC_FILE="${src_file}" awk '
        BEGIN {
            include_dir = ENVIRON["INCLUDE_DIR"]
            src_file = ENVIRON["SRC_FILE"]
            cond_depth = 0
            active[0] = 1
        }
        function handle_line(line, origin_file,    macro, inc_name, inc_path, inc_line, rc) {
            if (line ~ /^[[:space:]]*\/\/!ifndef[[:space:]]+[A-Za-z_][A-Za-z0-9_]*[[:space:]]*$/) {
                macro = line
                sub(/^[[:space:]]*\/\/!ifndef[[:space:]]+/, "", macro)
                sub(/[[:space:]]*$/, "", macro)
                cond_depth++
                active[cond_depth] = (active[cond_depth - 1] && !(macro in defines)) ? 1 : 0
                return
            }
            if (line ~ /^[[:space:]]*\/\/!ifdef[[:space:]]+[A-Za-z_][A-Za-z0-9_]*[[:space:]]*$/) {
                macro = line
                sub(/^[[:space:]]*\/\/!ifdef[[:space:]]+/, "", macro)
                sub(/[[:space:]]*$/, "", macro)
                cond_depth++
                active[cond_depth] = (active[cond_depth - 1] && (macro in defines)) ? 1 : 0
                return
            }
            if (line ~ /^[[:space:]]*\/\/!endif[[:space:]]*$/) {
                if (cond_depth <= 0) {
                    printf "ERROR: Unmatched //!endif in '\''%s'\''.\n", origin_file > "/dev/stderr"
                    exit 1
                }
                cond_depth--
                return
            }
            if (!active[cond_depth]) {
                return
            }
            if (line ~ /^[[:space:]]*\/\/!define[[:space:]]+[A-Za-z_][A-Za-z0-9_]*[[:space:]]*$/) {
                macro = line
                sub(/^[[:space:]]*\/\/!define[[:space:]]+/, "", macro)
                sub(/[[:space:]]*$/, "", macro)
                defines[macro] = 1
                return
            }
            if (line ~ /^[[:space:]]*\/\/!include[[:space:]]+[^[:space:]]+[[:space:]]*$/) {
                inc_name = line
                sub(/^[[:space:]]*\/\/!include[[:space:]]+/, "", inc_name)
                sub(/[[:space:]]*$/, "", inc_name)
                while (substr(inc_name, 1, 1) == "\"") {
                    inc_name = substr(inc_name, 2)
                }
                while (length(inc_name) > 0 && substr(inc_name, length(inc_name), 1) == "\"") {
                    inc_name = substr(inc_name, 1, length(inc_name) - 1)
                }
                inc_path = include_dir "/" inc_name
                rc = (getline inc_line < inc_path)
                if (rc < 0) {
                    printf "ERROR: Include file '\''%s'\'' referenced by '\''%s'\'' not found.\n", inc_path, origin_file > "/dev/stderr"
                    exit 1
                }
                if (rc > 0) {
                    handle_line(inc_line, inc_path)
                    while ((rc = (getline inc_line < inc_path)) > 0) {
                        handle_line(inc_line, inc_path)
                    }
                    if (rc < 0) {
                        printf "ERROR: Failed to read include file '\''%s'\'' referenced by '\''%s'\''.\n", inc_path, origin_file > "/dev/stderr"
                        close(inc_path)
                        exit 1
                    }
                }
                close(inc_path)
                printf "\n"
                return
            }
            print line
        }
        {
            handle_line($0, src_file)
        }
        END {
            if (cond_depth != 0) {
                printf "ERROR: Unclosed //!ifdef or //!ifndef directive in '\''%s'\''.\n", src_file > "/dev/stderr"
                exit 1
            }
        }
    ' "${src_file}" > "${dst_file}"
}

detect_cpu_cores() {
    local cores=""
    if command -v nproc >/dev/null 2>&1; then
        cores="$(nproc 2>/dev/null || true)"
    elif command -v getconf >/dev/null 2>&1; then
        cores="$(getconf _NPROCESSORS_ONLN 2>/dev/null || true)"
    elif command -v sysctl >/dev/null 2>&1; then
        cores="$(sysctl -n hw.ncpu 2>/dev/null || true)"
    fi
    if [[ "${cores}" =~ ^[1-9][0-9]*$ ]]; then
        printf '%s\n' "${cores}"
    else
        printf '1\n'
    fi
}

if [[ -n "${MATC_JOBS+x}" && -n "${MATC_JOBS}" ]]; then
    if [[ "${MATC_JOBS}" =~ ^[1-9][0-9]*$ ]]; then
        JOBS="${MATC_JOBS}"
    else
        echo "WARNING: Invalid MATC_JOBS='${MATC_JOBS}'; falling back to 1." >&2
        JOBS=1
    fi
else
    JOBS="$(detect_cpu_cores)"
fi

compile_one_material() {
    local mat="$1"
    local idx="$2"
    local base
    base="$(basename "${mat}" .mat)"
    local expanded="${TMP_DIR}/${idx}_${base}.mat"
    local tmp_out="${TMP_DIR}/${idx}_${base}.filamat.tmp"
    local out="${OUT_DIR}/${base}.filamat"
    local err_log="${TMP_DIR}/${idx}_${base}.err"

    if ! expand_includes "${mat}" "${expanded}" 2>"${err_log}"; then
        cat "${err_log}" >&2
        rm -f "${expanded}" "${tmp_out}" "${err_log}"
        echo "ERROR: Failed to expand includes for ${base}.mat" >&2
        return 1
    fi

    echo "Compiling ${base}.mat -> ${out}"
    if ! "${MATC_BIN}" \
        --platform=mobile \
        --api=opengl \
        --api=vulkan \
        --optimize-size \
        --output="${tmp_out}" \
        "${expanded}" 2>"${err_log}"; then
        cat "${err_log}" >&2
        rm -f "${expanded}" "${tmp_out}" "${err_log}"
        echo "ERROR: matc failed while compiling ${base}.mat" >&2
        return 1
    fi

    if ! mv -f "${tmp_out}" "${out}"; then
        rm -f "${expanded}" "${tmp_out}" "${err_log}"
        echo "ERROR: Failed to move compiled bundle for ${base}.mat into ${out}" >&2
        return 1
    fi

    rm -f "${expanded}" "${err_log}"
}

shopt -s nullglob
mat_files=()
if [[ $# -gt 0 ]]; then
    for arg in "$@"; do
        if [[ ! -f "${arg}" ]]; then
            echo "ERROR: Material file '${arg}' not found." >&2
            exit 1
        fi
        if [[ "${arg}" != *.mat ]]; then
            echo "ERROR: Expected a .mat file, got '${arg}'." >&2
            exit 1
        fi
        # Deduplicate repeated arguments while preserving order.
        already_added=false
        for existing in "${mat_files[@]}"; do
            if [[ "${existing}" == "${arg}" ]]; then
                already_added=true
                break
            fi
        done
        if [[ "${already_added}" == false ]]; then
            mat_files+=("${arg}")
        fi
    done
else
    mat_files=("${SRC_DIR}"/*.mat)
    if [[ ${#mat_files[@]} -eq 0 ]]; then
        echo "ERROR: No .mat files found in ${SRC_DIR}" >&2
        exit 1
    fi
fi

if [[ "${JOBS}" -gt "${#mat_files[@]}" ]]; then
    JOBS="${#mat_files[@]}"
fi

echo "Using matc: ${MATC_BIN} (material version ${ACTUAL_MATC_VERSION}, Filament ${FILAMENT_VERSION}, jobs=${JOBS})"

if [[ "${JOBS}" -le 1 ]]; then
    idx=0
    for mat in "${mat_files[@]}"; do
        compile_one_material "${mat}" "${idx}"
        idx=$((idx + 1))
    done
else
    SEM_FIFO="${TMP_DIR}/sem.fifo"
    mkfifo "${SEM_FIFO}"
    exec 3<>"${SEM_FIFO}"
    rm -f "${SEM_FIFO}"
    for ((i = 0; i < JOBS; i++)); do
        printf '\n' >&3
    done

    pids=()
    pid_shaders=()
    idx=0
    for mat in "${mat_files[@]}"; do
        if [[ -f "${TMP_DIR}/.failed" ]]; then
            break
        fi
        IFS= read -r _ <&3
        if [[ -f "${TMP_DIR}/.failed" ]]; then
            printf '\n' >&3
            break
        fi
        base="$(basename "${mat}" .mat)"
        (
            rc=0
            compile_one_material "${mat}" "${idx}" || rc=$?
            if [[ "${rc}" -ne 0 ]]; then
                : > "${TMP_DIR}/.failed"
            fi
            printf '\n' >&3
            exit "${rc}"
        ) &
        pids+=("$!")
        pid_shaders+=("${base}.mat")
        idx=$((idx + 1))
    done

    failed=0
    failed_shaders=()
    for i in "${!pids[@]}"; do
        if ! wait "${pids[$i]}"; then
            failed=1
            failed_shaders+=("${pid_shaders[$i]}")
        fi
    done
    exec 3>&-

    if [[ "${failed}" -ne 0 ]]; then
        echo "ERROR: Filament material compilation failed for: ${failed_shaders[*]}" >&2
        exit 1
    fi
fi

echo "Done. Compiled ${#mat_files[@]} material bundles into ${OUT_DIR}."
