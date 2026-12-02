# Filament Material Shaders (`.mat` → `.filamat`)

## Native On-Device Mobile Compilation (`filamat-android`)

Linkpoint Android bundles `com.google.android.filament:filamat-android:1.81.0` (`libfilamat-jni.so` across `arm64-v8a`, `armeabi-v7a`, `x86`, and `x86_64`) and compiles `.mat` shader definitions **natively on Android mobile devices** via `MobileMaterialCompiler` (`app/src/main/kotlin/app/linkpoint/viewer/world/MobileMaterialCompiler.kt`):

- Bundled sources in `app/src/main/assets/materials/` (`beacon.mat`, `prim_lit_skinned.mat`) are parsed by `MatFileParser` and compiled on-device with `MaterialBuilder` targeting `Platform.MOBILE`, `TargetApi.OPENGL`, and `Optimization.SIZE`.
- Compiled `.filamat` binaries are cached on-device in `noBackupFilesDir/filamat_cache/` keyed by Filament version + SHA-256 of the `.mat` source, so compilation only runs once per install/update and subsequent launches load instantaneously.
- Live compilation status, payload sizes, timings, and a cache-clear action are available in **More → Diagnostics & bug reports**.

## Optional Offline Pre-Baking (`matc` in CI)

If you also want to pre-bake `.filamat` binaries in CI (which `MobileMaterialCompiler.loadOrCompile` automatically prefers when present in `app/src/main/assets/materials/<name>.filamat`), download Filament **v1.81.0** from the official GitHub Releases:

- Linux: `https://github.com/google/filament/releases/download/v1.81.0/filament-v1.81.0-linux.tgz`
- macOS: `https://github.com/google/filament/releases/download/v1.81.0/filament-v1.81.0-mac.tgz`
- Windows: `https://github.com/google/filament/releases/download/v1.81.0/filament-v1.81.0-windows.tgz`

Then run:

```bash
MATC=/path/to/filament-v1.81.0/bin/matc ./tools/compile_materials.sh
```
