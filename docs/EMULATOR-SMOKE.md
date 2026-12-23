# Emulator smoke-test APKs

The public Linkpoint phone release is ARM-only (`arm64-v8a`, `armeabi-v7a`).
For an x86_64 Android emulator (including Ramus), use the manually dispatched
**Build Emulator Smoke APK** workflow instead. It does not run on PRs or pushes,
does not publish releases, and is not a replacement for required CI checks.

1. In GitHub, open **Actions → Build Emulator Smoke APK → Run workflow**.
   Select the branch/ref to test. For a PR, use its same-repository head branch
   after it includes this workflow (update it from main if needed).
   Alternatively, from an authenticated maintainer CLI:

   ```sh
   gh workflow run emulator-smoke-apk.yml --ref <branch>
   ```

2. When that run succeeds, download its `linkpoint-x86_64-debug-<sha>-<attempt>`
   artifact. It expires after one day. Inside are the debug APK, a SHA-256
   checksum, and `build-info.txt` identifying the exact source commit, ref,
   workflow run and APK package/version.
3. Extract the ZIP and verify the checksum (`sha256sum -c *.apk.sha256`).
   Install the APK on a clean x86_64 emulator, for example:

   ```sh
   adb install Linkpoint-<short-sha>-x86_64-debug.apk
   ```

   The APK is signed with the default Android debug keystore; it is **not**
   compatible with a previously installed production-signed APK. Use a
   disposable emulator rather than removing a user's production installation.
   For Ramus, upload this verified APK to a fresh device and run the same
   manual smoke paths.

4. Confirm cold launch to the sign-in screen, navigate into the Offline Build
   Studio without a real grid account, create/edit/link primitives, export
   a local scene, restart and reopen it. Record screenshots and Android logcat,
   the source SHA, model/API/ABI, and graphics backend. Emulation validates
   these flows, not real-device GPU/driver behavior; use physical Android
   devices for release rendering, teleports, lifecycle and recovery checks.

The workflow checks for the expected x86_64 JNI libraries, a debug certificate,
the debuggable `app.linkpoint.viewer` package, and the absence of bug-report
ingest-key metadata before upload. It passes no signing or ingest secrets and
does not use the production-release environment. Gradle dependency verification
remains strict and its shared build cache is disabled for this optional build.
