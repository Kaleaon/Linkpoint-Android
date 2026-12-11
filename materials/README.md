# Filament Material Shaders (`.mat` → `.filamat`)

## Canonical Sources & Mandatory Pre-Compilation (`matc` 1.81.0)

All canonical Filament `.mat` shader sources live in `materials/` (with shared GLSL includes in `materials/include/`). Every shader is pre-compiled offline with Filament **v1.81.0** `matc` (`--platform=mobile --api=opengl --api=vulkan --optimize-size`) into `app/src/main/assets/materials/<name>.filamat` so Android devices load both OpenGL ES and Vulkan shaders in 0–12 ms without cold on-device shader compilation stalls.

Whenever you add or modify a `.mat` file in `materials/` (or an include in `materials/include/`), you **must** re-compile and commit the updated `.filamat` binaries before opening a PR. Both `.github/workflows/ci.yml` and `.github/workflows/publish.yml` download the SHA-256-verified Filament v1.81.0 `matc` binary, run `./tools/compile_materials.sh`, and fail the build via `git diff --exit-code -- app/src/main/assets/materials` if any `.filamat` asset is missing or stale.

Download Filament **v1.81.0** from the official GitHub Releases:

- Linux: `https://github.com/google/filament/releases/download/v1.81.0/filament-v1.81.0-linux.tgz`
- macOS: `https://github.com/google/filament/releases/download/v1.81.0/filament-v1.81.0-mac.tgz`
- Windows: `https://github.com/google/filament/releases/download/v1.81.0/filament-v1.81.0-windows.tgz`

Then run:

```bash
MATC=/path/to/filament-v1.81.0/filament/bin/matc ./tools/compile_materials.sh
```

`tools/compile_materials.sh` automatically verifies that `matc --version` matches the Filament version pinned in `gradle/libs.versions.toml` and expands `//!include <file>` directives from `materials/include/` before invoking `matc`.

## Runtime Fallback (`filamat-android`)

Linkpoint Android also bundles `com.google.android.filament:filamat-android:1.81.0` via `MobileMaterialCompiler` (`app/src/main/kotlin/app/linkpoint/viewer/world/MobileMaterialCompiler.kt`) strictly as a fallback when a precompiled `.filamat` asset is absent. In normal builds all shaders load directly from precompiled `.filamat` assets in `app/src/main/assets/materials/`, and load timings are visible in **More → Diagnostics & bug reports**.
