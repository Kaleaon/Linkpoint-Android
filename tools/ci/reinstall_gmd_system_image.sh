#!/usr/bin/env bash
# Wipe stale Gradle Managed Device image/AVD state and reinstall the
# android-34 aosp_atd x86_64 system image fresh. Shared by the PSS soak
# and thermal stability baseline-refresh workflows when
# :app:pixel6Api34AtdSetup fails; kept out of the workflow run scripts
# so SDK package installation stays in shared CI helpers (repo
# guardrail: no inline sdkmanager in workflows).
# Usage: reinstall_gmd_system_image.sh <log-label>
set -euo pipefail
label="${1:-gmd}"
sdk_dir="${ANDROID_HOME:-/usr/local/lib/android/sdk}"
image_dir="${sdk_dir}/system-images/android-34/aosp_atd/x86_64"
avd_dir="${HOME}/.android/avd/gradle-managed"
sdkmanager_bin="$(find "$sdk_dir/cmdline-tools" -name sdkmanager -type f 2>/dev/null | sort -V | tail -1)"
echo "[${label}] :app:pixel6Api34AtdSetup failed; wiping GMD image/AVD state and reinstalling fresh via sdkmanager..." >&2
if command -v sudo >/dev/null 2>&1; then
  sudo rm -rf "$image_dir" "$sdk_dir/.temp" "$avd_dir" 2>/dev/null || rm -rf "$image_dir" "$sdk_dir/.temp" "$avd_dir" 2>/dev/null || true
else
  rm -rf "$image_dir" "$sdk_dir/.temp" "$avd_dir" 2>/dev/null || true
fi
mkdir -p "$avd_dir"
yes | "$sdkmanager_bin" --sdk_root="$sdk_dir" --licenses > /dev/null 2>&1 || true
"$sdkmanager_bin" --sdk_root="$sdk_dir" "system-images;android-34;aosp_atd;x86_64"
