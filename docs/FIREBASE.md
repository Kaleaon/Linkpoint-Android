# Firebase backend and testing

Linkpoint's own cloud backend is the Firebase project **linkpoint-android**
(Android app `app.linkpoint.viewer`). It is separate from Second Life /
OpenSim grid logins: a Linkpoint account never replaces a grid login.

## What is wired

- **Authentication** — Email/password and Google Sign-In (Credential Manager,
  exchanging the Google ID token for a Firebase credential). UI lives in
  Settings → Linkpoint account
  (`ui/FirebaseAccountSettingsPanel.kt`,
  `firebase/LinkpointFirebaseAccountRepository.kt`). The OAuth web client ID
  comes from the `default_web_client_id` resource the google-services plugin
  generates from `app/google-services.json`; it is not hardcoded.
- **Cloud Firestore** — on sign-in the profile is mirrored to `users/{uid}`
  (uid, email, displayName, photoUrl, providerIds, createdAt, lastSignInAt).
  `firestore.rules` at the repo root lets a user read/write only their own
  document, validates field types/sizes, keeps `uid`/`createdAt` immutable,
  and denies everything else by default. Profile mirroring uses an online
  transaction with a current-user UID check, server timestamps and memory-only
  Firestore caching. Failed mirroring does not invalidate Firebase Auth sign-in;
  another sign-in can retry the mirror. Provider names are metadata, not privileges.
- **Crashlytics** — JVM SDK + Gradle plugin (`firebase-crashlytics`). The NDK
  variant (`firebase-crashlytics-ndk`) is intentionally omitted until dedicated
  informed user opt-in and CI native symbol upload credentials are enabled,
  avoiding unused uncompressed native `.so` binaries in release APKs. No custom
  keys, logs, or user identifiers are set. Automatic crash/ANR collection is
  disabled in the Android manifest at SDK initialization. The existing Linkpoint
  bug-report settings govern a separate sanitized pipeline; they do not authorize
  Firebase crash uploads. Add dedicated informed opt-in and collection controls
  before enabling Crashlytics. Mapping/native symbol uploads are disabled in
  `app/build.gradle.kts` until CI has Firebase credentials (release builds are
  unminified, so there is no mapping file; an unauthenticated symbol upload
  would fail the release build).
- **App Distribution** — Gradle plugin applied with `artifactType = "APK"` on
  the release build type. No testers or groups are configured in the repo;
  uploading a build (`:app:appDistributionUploadRelease`) needs Firebase
  credentials and tester groups set up in the console first.
- **No Analytics, no ads.** The Analytics SDK is deliberately not included
  (Crashlytics breadcrumb logs would need it; crash/ANR reporting works
  without it).

Versions are pinned in `gradle/libs.versions.toml`: Firebase BoM 35.3.0
manages Auth/Firestore/Crashlytics library versions; google-services plugin
4.6.0, Crashlytics plugin 3.0.8, App Distribution plugin 5.3.1,
`googleid` 1.2.1 (Credential Manager itself was already in the catalog).

`app/google-services.json` is committed. It is client configuration, not a
secret — access is controlled by Firebase Authentication and Firestore
security rules, not by hiding this file. The import-build exporter explicitly
includes this public configuration; arbitrary credential files remain excluded.

## Console state (Dec 23, 2026)

- Android app registered: `app.linkpoint.viewer`.
- Email/Password and Google sign-in providers enabled.
- Firestore created in production mode (`nam5`). Production mode denies all
  client access until rules are deployed — deploy `firestore.rules` before
  expecting profile sync to succeed:

  ```sh
  firebase deploy --only firestore:rules
  ```

  (`.firebaserc` points at `linkpoint-android`; `firebase.json` wires the
  rules/indexes files.)
- App Distribution enabled for the app; no testers, invites, or releases yet.
- Crashlytics console readiness is reported by the project owner. Automatic
  collection remains disabled pending a dedicated informed opt-in and verification.

## Remaining setup steps

1. **SHA-1 fingerprints for Google Sign-In.** Android Google Sign-In checks
   the signing certificate. The **release** SHA-1 and SHA-256 fingerprints
   were added in Firebase console → Project settings → Your apps →
   `app.linkpoint.viewer` → SHA certificate fingerprints on Dec 23, 2026,
   according to the original setup notes, and `app/google-services.json` was
   re-downloaded afterwards (it contains an Android OAuth client with the expected
   package). Independently verify the actual signed release certificate SHA-1/SHA-256
   and test Google Sign-In in that build before merging. Still open: the **debug** SHA-1
   fingerprint — add it the same way (get it with
   `./gradlew :app:signingReport`) so Google Sign-In also works in debug
   builds. Email/password sign-in works without either.
2. **Deploy Firestore rules** (above) — until then profile writes are denied
   by production-mode defaults; sign-in itself still works and the profile
   sync retries on the next sign-in.
3. **Dependency verification metadata.** Adding Firebase dependencies requires
   refreshing `gradle/verification-metadata.xml` via the
   `refresh-verification-metadata` workflow on the PR (maintainer dispatch
   with `pr_number`), per `AGENTS.md`.
4. **Crashlytics opt-in and release validation.** Keep automatic collection off
   and `firebase-crashlytics-ndk` omitted until an independently reviewed
   consent flow, CI native symbol upload credentials, and release-build test
   exist. Crashlytics symbol uploads / App Distribution uploads from CI need a
   Firebase service account credential in CI; re-add `firebase-crashlytics-ndk`
   (updating `tools/ci/verify_apk_native_alignment.py`), flip
   `mappingFileUploadEnabled`/`nativeSymbolUploadEnabled`, and add tester
   groups only once that exists. Workflow files are intentionally untouched
   by this change.

## Testing

- **Firestore Security Rules**: the local emulator suite in
  `tools/firebase-rules-tests/` exercises owner CRUD, anonymous/cross-owner/list
  denial, forbidden privilege fields, immutable UID/creation time, server-only
  timestamps and bounded supported provider metadata. It uses only synthetic
  users, the actual checked-in rules and the loopback-only demo project.
  From the repository root (Node 24.12+ and Java 25):

  ```sh
  cd tools/firebase-rules-tests
  npm ci --ignore-scripts --no-audit --no-fund
  ./run-local.sh
  ```

  Do not run the suite against the real Firebase project. It uses no Firebase
  console credentials, real users, or production data.
- Unit tests: `app/src/test/kotlin/app/linkpoint/viewer/firebase/` covers
  credential validation, profile-field clamping to the rules limits, and the
  repository contract with an in-memory fake. Existing Roborazzi/JUnit/
  Robolectric suites are unchanged.
- **Firebase Test Lab** is already the physical-device backend:
  `.github/workflows/physical-device-lab.yml` runs instrumentation,
  macrobenchmark, and baseline-profile suites nightly (07:00 UTC) and on
  dispatch via `gcloud firebase test android run` on physical ARM64 devices,
  authenticating with OIDC workload identity federation. Note it targets the
  GCP project configured in that workflow's secrets, which may differ from
  `linkpoint-android`; consolidating Test Lab into the Firebase project is a
  console/secrets change, not a code change. Test Lab on the Spark plan
  includes 10 virtual-device and 5 physical-device tests per day free
  (Test Lab is deprecated effective Sep 30, 2027).
- Manual smoke test after installing a build with this change: Settings →
  Linkpoint account → create an email/password account, confirm the
  `users/{uid}` document appears in Firestore (after rules deploy), sign
  out, sign back in; then Google Sign-In once the SHA-1 is registered.
