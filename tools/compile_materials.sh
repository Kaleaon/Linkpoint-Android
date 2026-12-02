#!/usr/bin/env bash
set -euo pipefail

# Compiles all Filament .mat shader sources in materials/ into mobile OpenGL + Vulkan .filamat
# bundles under app/src/main/assets/materials/.
#
# Required binary: Filament `matc` matching the project's Filament runtime version (1.81.0).
# Download from: https://github.com/google/filament/releases/tag/v1.81.0
#   - Linux:   filament-v1.81.0-linux.tgz   -> bin/matc
#   - macOS:   filament-v1.81.0-mac.tgz     -> bin/matc
#   - Windows: filament-v1.81.0-windows.tgz -> bin/matc.exe
#
# Usage:
#   MATC=/path/to/matc ./tools/compile_materials.sh
#   # or if `matc` is already on your PATH:
#   ./tools/compile_materials.sh

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
MATC_BIN="${MATC:-$(command -v matc || true)}"
SRC_DIR="${ROOT_DIR}/materials"
OUT_DIR="${ROOT_DIR}/app/src/main/assets/materials"

if [[ -z "${MATC_BIN}" || ! -x "${MATC_BIN}" ]]; then
    echo "ERROR: Filament 'matc' binary not found." >&2
    echo "Download Filament v1.81.0 tools from https://github.com/google/filament/releases/tag/v1.81.0" >&2
    echo "and run: MATC=/path/to/filament/bin/matc ./tools/compile_materials.sh" >&2
    exit 1
fi

mkdir -p "${OUT_DIR}"

echo "Using matc: ${MATC_BIN} ($("${MATC_BIN}" --version 2>/dev/null || echo 'version unknown'))"

shopt -s nullglob
for mat in "${SRC_DIR}"/*.mat; do
    base="$(basename "${mat}" .mat)"
    out="${OUT_DIR}/${base}.filamat"
    echo "Compiling ${base}.mat -> ${out}"
    "${MATC_BIN}" \
        --platform=mobile \
        --api=opengl \
        --api=vulkan \
        --optimize-size \
        --output="${out}" \
        "${mat}"
done

echo "Done. Compiled material bundles are in ${OUT_DIR}."
