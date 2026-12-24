# Local Firestore rules tests

These tests exercise the repository's `firestore.rules` against a disposable local
Firestore Emulator. They **never** use the Linkpoint Firebase project, the repo's
`.firebaserc` or `firebase.json`, production Firebase credentials, or any actual
user data. The test runner and emulator are both fixed to the synthetic
`demo-linkpoint-rules` project and `127.0.0.1:18085`. The runner refuses to reuse
an existing listener and shuts down its emulator on exit.

## Run

Requires Node.js 24.12+ (for the pinned Firebase rules test SDK), npm, Java 25,
curl, and sha256sum. Run from this directory:

```sh
npm ci --ignore-scripts --no-audit --no-fund
./run-local.sh
```

The launcher downloads the official Firestore Emulator 1.23.0 from the
Firebase distribution bucket, verifies its SHA-256 and byte length as pinned
by the Firebase CLI 16.0.1 downloadable-emulator manifest, and starts it in a
temporary directory. If Java 25 is installed separately or the exact verified
emulator JAR was downloaded earlier, the launcher also accepts:

```sh
JAVA25=/path/to/java25/bin/java \
FIRESTORE_EMULATOR_JAR=/path/to/cloud-firestore-emulator-v1.23.0.jar \
./run-local.sh
```

The exact JAR SHA-256 is verified even when supplying a local copy.

## Expectations

- Signed-out users and other users cannot read, create, update, delete, list,
  or query a profile. No other collections or nested subcollections are accessible.
- Owners can get, create, update, and delete their own exact-schema profile,
  including nullable email/name/photo fields and supported provider metadata.
- Unknown/privileged keys, malformed values, changed UID, changed or deleted
  creation timestamp, non-string or unknown provider IDs, and duplicates fail.
- `createdAt` on create and `lastSignInAt` on create/update must equal the
  server request timestamp. The Android repository uses
  `FieldValue.serverTimestamp()` for these fields.
- A supported provider name can still be asserted by the owner. Profile
  `providerIds`, email, display name, and photo URL are **not** proof of
  authentication/linkage or authorization. Use the actual Firebase Auth identity
  and trusted claims for privileges.

This is a local rules behavior test, not Android sign-in or production-deployed
rules validation.
