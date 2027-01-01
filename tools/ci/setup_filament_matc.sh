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
GLIBC_VERSION="$(getconf GNU_LIBC_VERSION 2>/dev/null | awk '{print $2}' || true)"
GLIBC_VERSION="${GLIBC_VERSION:-unknown}"
CACHE_KEY="filament-matc-linux-v2-${FILAMENT_VERSION}-${EXPECTED_SHA256:0:8}-glibc-${GLIBC_VERSION}"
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
    if [[ "${EXISTING_VERSION}" == "${FILAMENT_VERSION}" ]] && "${MATC_BIN}" --version >/dev/null 2>&1; then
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
rm -rf "${FILAMENT_DIR}/filament" "${FILAMENT_DIR}/compat" "${STAMP_FILE}"
tar -xzf "${FILAMENT_TGZ}" -C "${FILAMENT_DIR}" -- filament/bin/matc
rm -f "${FILAMENT_TGZ}"

if [[ ! -x "${MATC_BIN}" ]]; then
    echo "ERROR: Expected executable matc at ${MATC_BIN} after extracting ${ARCHIVE_NAME}" >&2
    exit 1
fi

resolve_host_cc_cmd() {
    local cc_bin="${CC:-$(command -v cc || command -v gcc || command -v clang || true)}"
    if [[ -n "${cc_bin}" ]]; then
        HOST_CC_CMD=("${cc_bin}")
        return 0
    fi

    local ndk_clang=""
    local sdk_root
    for sdk_root in "${ANDROID_NDK_HOME:-}" "${ANDROID_SDK_ROOT:-}" "${ANDROID_HOME:-}" "/opt/android/sdk"; do
        [[ -n "${sdk_root}" ]] || continue
        local candidate
        for candidate in \
            "${sdk_root}/toolchains/llvm/prebuilt/linux-x86_64/bin/clang" \
            "${sdk_root}"/ndk/*/toolchains/llvm/prebuilt/linux-x86_64/bin/clang
        do
            if [[ -x "${candidate}" ]]; then
                ndk_clang="${candidate}"
            fi
        done
        [[ -n "${ndk_clang}" ]] && break
    done

    if [[ -n "${ndk_clang}" ]]; then
        local arch
        arch="$(uname -m)"
        HOST_CC_CMD=("${ndk_clang}" "--target=${arch}-unknown-linux-gnu" "-fuse-ld=lld" "-Wl,--undefined-version")
        return 0
    fi

    echo "ERROR: C compiler (cc/gcc/clang or Android NDK clang) not found; cannot build GLIBC compatibility shim for matc." >&2
    return 1
}

ensure_matc_real() {
    if [[ ! -f "${MATC_BIN}.real" ]]; then
        mv "${MATC_BIN}" "${MATC_BIN}.real"
    fi
}

write_matc_wrapper() {
    local use_preload="$1"
    if [[ "${use_preload}" == "1" ]]; then
        cat > "${MATC_BIN}" <<'EOF'
#!/usr/bin/env bash
set -euo pipefail
WRAPPER_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
export LD_LIBRARY_PATH="${WRAPPER_DIR}/../../compat${LD_LIBRARY_PATH:+:${LD_LIBRARY_PATH}}"
export LD_PRELOAD="${WRAPPER_DIR}/../../compat/libglibc238_compat.so${LD_PRELOAD:+:${LD_PRELOAD}}"
exec "${WRAPPER_DIR}/matc.real" "$@"
EOF
    else
        cat > "${MATC_BIN}" <<'EOF'
#!/usr/bin/env bash
set -euo pipefail
WRAPPER_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
export LD_LIBRARY_PATH="${WRAPPER_DIR}/../../compat${LD_LIBRARY_PATH:+:${LD_LIBRARY_PATH}}"
exec "${WRAPPER_DIR}/matc.real" "$@"
EOF
    fi
    chmod +x "${MATC_BIN}"
}

install_glibc243_libm_compat() {
    local target_bin="${MATC_BIN}.real"
    [[ -f "${target_bin}" ]] || target_bin="${MATC_BIN}"

    local real_libm
    real_libm="$(ldd "${target_bin}" 2>/dev/null | awk '/libm\.so\.6/ { print $3; exit }' || true)"
    if [[ -z "${real_libm}" || ! -r "${real_libm}" ]]; then
        for candidate in /lib/x86_64-linux-gnu/libm.so.6 /lib/aarch64-linux-gnu/libm.so.6 /lib64/libm.so.6; do
            if [[ -r "${candidate}" ]]; then
                real_libm="${candidate}"
                break
            fi
        done
    fi
    if [[ -z "${real_libm}" || ! -r "${real_libm}" ]]; then
        echo "ERROR: Could not locate host libm.so.6 to build GLIBC_2.43 compatibility shim." >&2
        return 1
    fi

    resolve_host_cc_cmd

    local compat_dir="${FILAMENT_DIR}/compat"
    local build_tmp
    build_tmp="$(mktemp -d)"
    mkdir -p "${compat_dir}"

    cat > "${build_tmp}/libm_compat.c" <<'EOF'
extern double asin(double);
extern double acos(double);
extern double atan2(double, double);
extern double sinh(double);
extern double cosh(double);
extern double acosh(double);
extern double atanh(double);
extern double sqrt(double);

float asinf_243(float x) { return (float)asin((double)x); }
float acosf_243(float x) { return (float)acos((double)x); }
float atan2f_243(float y, float x) { return (float)atan2((double)y, (double)x); }
float sinhf_243(float x) { return (float)sinh((double)x); }
float coshf_243(float x) { return (float)cosh((double)x); }
float acoshf_243(float x) { return (float)acosh((double)x); }
float atanhf_243(float x) { return (float)atanh((double)x); }
float sqrtf_243(float x) { return (float)sqrt((double)x); }

__asm__(".symver asinf_243, asinf@@GLIBC_2.43");
__asm__(".symver acosf_243, acosf@@GLIBC_2.43");
__asm__(".symver atan2f_243, atan2f@@GLIBC_2.43");
__asm__(".symver sinhf_243, sinhf@@GLIBC_2.43");
__asm__(".symver coshf_243, coshf@@GLIBC_2.43");
__asm__(".symver acoshf_243, acoshf@@GLIBC_2.43");
__asm__(".symver atanhf_243, atanhf@@GLIBC_2.43");
__asm__(".symver sqrtf_243, sqrtf@@GLIBC_2.43");
EOF

    cat > "${build_tmp}/libm_compat.map" <<'EOF'
GLIBC_2.2.5 { };
GLIBC_2.27 { };
GLIBC_2.29 { };
GLIBC_2.43 {
  global:
    asinf; acosf; atan2f; sinhf; coshf; acoshf; atanhf; sqrtf;
};
EOF

    echo "Building GLIBC_2.43 libm.so.6 auxiliary filter shim for matc (host glibc ${GLIBC_VERSION})..."
    "${HOST_CC_CMD[@]}" -shared -fPIC -O2 -nostdlib \
        "${build_tmp}/libm_compat.c" \
        -Wl,-soname,libm.so.6 \
        -Wl,-f,"${real_libm}" \
        -Wl,--version-script="${build_tmp}/libm_compat.map" \
        -o "${compat_dir}/libm.so.6"
    rm -rf "${build_tmp}"

    ensure_matc_real
    write_matc_wrapper 0
}

install_glibc238_libc_compat() {
    resolve_host_cc_cmd

    local py_bin="${PYTHON3:-$(command -v python3 || true)}"
    if [[ -z "${py_bin}" ]]; then
        echo "ERROR: python3 not found; cannot apply GLIBC_2.38 compatibility shim for matc." >&2
        return 1
    fi

    local compat_dir="${FILAMENT_DIR}/compat"
    local build_tmp
    build_tmp="$(mktemp -d)"
    mkdir -p "${compat_dir}"

    cat > "${build_tmp}/libc238_compat.c" <<'EOF'
typedef __builtin_va_list va_list;
extern long strtol(const char *, char **, int);
extern long long strtoll(const char *, char **, int);
extern long long strtoll_l(const char *, char **, int, void *);
extern unsigned long strtoul(const char *, char **, int);
extern unsigned long long strtoull(const char *, char **, int);
extern unsigned long long strtoull_l(const char *, char **, int, void *);
extern int vsscanf(const char *, const char *, va_list);

long __isoc23_strtol(const char *s, char **e, int b) { return strtol(s, e, b); }
long long __isoc23_strtoll(const char *s, char **e, int b) { return strtoll(s, e, b); }
long long __isoc23_strtoll_l(const char *s, char **e, int b, void *l) { return strtoll_l(s, e, b, l); }
unsigned long __isoc23_strtoul(const char *s, char **e, int b) { return strtoul(s, e, b); }
unsigned long long __isoc23_strtoull(const char *s, char **e, int b) { return strtoull(s, e, b); }
unsigned long long __isoc23_strtoull_l(const char *s, char **e, int b, void *l) { return strtoull_l(s, e, b, l); }
int __isoc23_vsscanf(const char *s, const char *f, va_list ap) { return vsscanf(s, f, ap); }
int __isoc23_sscanf(const char *s, const char *f, ...) {
    va_list ap;
    __builtin_va_start(ap, f);
    int r = vsscanf(s, f, ap);
    __builtin_va_end(ap);
    return r;
}
EOF

    cat > "${build_tmp}/libc238_compat.map" <<'EOF'
GLIBC_2.2.5 {
  global:
    __isoc23_strtol;
    __isoc23_strtoll;
    __isoc23_strtoll_l;
    __isoc23_strtoul;
    __isoc23_strtoull;
    __isoc23_strtoull_l;
    __isoc23_vsscanf;
    __isoc23_sscanf;
};
EOF

    echo "Building GLIBC_2.38 __isoc23_* LD_PRELOAD compatibility shim for matc (host glibc ${GLIBC_VERSION})..."
    "${HOST_CC_CMD[@]}" -shared -fPIC -O2 -nostdlib \
        "${build_tmp}/libc238_compat.c" \
        -Wl,--version-script="${build_tmp}/libc238_compat.map" \
        -o "${compat_dir}/libglibc238_compat.so"
    rm -rf "${build_tmp}"

    ensure_matc_real
    "${py_bin}" - "${MATC_BIN}.real" <<'PY'
import struct
import sys
from pathlib import Path


def elf_hash(name: bytes) -> int:
    h = 0
    for b in name:
        h = (h << 4) + b
        g = h & 0xF0000000
        if g:
            h ^= g >> 24
        h &= ~g
    return h & 0xFFFFFFFF


path = Path(sys.argv[1])
data = bytearray(path.read_bytes())
if data[:4] != b"\x7fELF" or data[4] != 2 or data[5] != 1:
    raise SystemExit("ERROR: Expected little-endian ELF64 binary for matc")

(e_shoff,) = struct.unpack_from("<Q", data, 40)
e_shentsize, e_shnum = struct.unpack_from("<HH", data, 58)

SHT_GNU_VERNEED = 0x6FFFFFFE
SHT_GNU_VERSYM = 0x6FFFFFFF
verneed_sec = None
versym_sec = None
sections = []
for idx in range(e_shnum):
    off = e_shoff + idx * e_shentsize
    _, sh_type, _, _, sh_offset, sh_size, sh_link, sh_info = struct.unpack_from(
        "<IIQQQQII", data, off
    )
    sections.append((sh_type, sh_offset, sh_size, sh_link, sh_info))
    if sh_type == SHT_GNU_VERNEED:
        verneed_sec = (sh_offset, sh_size, sh_link, sh_info)
    elif sh_type == SHT_GNU_VERSYM:
        versym_sec = (sh_offset, sh_size, sh_link, sh_info)

if verneed_sec is None or versym_sec is None:
    raise SystemExit("ERROR: Missing ELF symbol version sections in matc")

vn_off, _, str_idx, vn_num = verneed_sec
str_off = sections[str_idx][1]


def read_cstr(offset: int) -> bytes:
    end = data.index(0, str_off + offset)
    return bytes(data[str_off + offset : end])


cur = vn_off
old_entry = None
target_ver_idx = None
target_name_off = None
for _ in range(vn_num):
    _, vn_cnt, vn_file, vn_aux, vn_next = struct.unpack_from("<HHIII", data, cur)
    if read_cstr(vn_file) == b"libc.so.6":
        aux = cur + vn_aux
        for _ in range(vn_cnt):
            _, _, vna_other, vna_name, vna_next = struct.unpack_from("<IHHII", data, aux)
            vname = read_cstr(vna_name)
            if vname == b"GLIBC_2.2.5":
                target_ver_idx = vna_other
                target_name_off = vna_name
            elif vname == b"GLIBC_2.38":
                old_entry = (aux, vna_other)
            if vna_next == 0:
                break
            aux += vna_next
    if vn_next == 0:
        break
    cur += vn_next

if old_entry is not None and target_ver_idx is not None and target_name_off is not None:
    aux_off, old_other = old_entry
    struct.pack_into("<I", data, aux_off, elf_hash(b"GLIBC_2.2.5"))
    struct.pack_into("<I", data, aux_off + 8, target_name_off)
    vs_off, vs_size, _, _ = versym_sec
    for pos in range(vs_off, vs_off + vs_size, 2):
        (val,) = struct.unpack_from("<H", data, pos)
        if (val & 0x7FFF) == old_other:
            struct.pack_into("<H", data, pos, (val & 0x8000) | target_ver_idx)
    path.write_bytes(data)
PY

    write_matc_wrapper 1
}

MATC_PROBE_ERR="$(mktemp)"
if ! "${MATC_BIN}" --version >/dev/null 2>"${MATC_PROBE_ERR}"; then
    NEEDED_COMPAT=0
    if grep -q "libm\.so\.6: version \`GLIBC_2\.43' not found" "${MATC_PROBE_ERR}"; then
        NEEDED_COMPAT=1
        install_glibc243_libm_compat
    fi
    if ! "${MATC_BIN}" --version >/dev/null 2>"${MATC_PROBE_ERR}"; then
        if grep -q "libc\.so\.6: version \`GLIBC_2\.38' not found" "${MATC_PROBE_ERR}"; then
            NEEDED_COMPAT=1
            install_glibc238_libc_compat
        fi
    fi
    if [[ "${NEEDED_COMPAT}" == "1" ]]; then
        if ! "${MATC_BIN}" --version >/dev/null 2>"${MATC_PROBE_ERR}"; then
            echo "ERROR: matc still failed to execute after installing GLIBC compatibility shims:" >&2
            cat "${MATC_PROBE_ERR}" >&2
            rm -f "${MATC_PROBE_ERR}"
            exit 1
        fi
        rm -f "${MATC_PROBE_ERR}"
    else
        echo "ERROR: Installed matc failed to execute:" >&2
        cat "${MATC_PROBE_ERR}" >&2
        rm -f "${MATC_PROBE_ERR}"
        exit 1
    fi
else
    rm -f "${MATC_PROBE_ERR}"
fi

printf '%s\n' "${FILAMENT_VERSION}" > "${STAMP_FILE}"
echo "Installed Filament v${FILAMENT_VERSION} matc at ${MATC_BIN}"
