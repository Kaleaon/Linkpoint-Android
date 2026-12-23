#!/usr/bin/env bash
# Standalone synthetic Firestore rules test. Never reads .firebaserc or firebase.json,
# authenticates to Firebase, deploys rules, or contacts a production Firebase project.
set -euo pipefail
cd -- "$(dirname -- "${BASH_SOURCE[0]}")"
readonly host=127.0.0.1
readonly port=18085
readonly project_id=demo-linkpoint-rules
readonly emulator_version=1.23.0
readonly emulator_sha256=05fc86a1b77fd2c2cb145b54a23755a48fdd990699aff2916b8d560bff55867a
readonly emulator_size=139904327
readonly java_bin="${JAVA25:-java}"
readonly scratch_dir="$(mktemp -d)"
emulator_pid=''
cleanup() {
    if [[ -n "$emulator_pid" ]]; then
        kill "$emulator_pid" 2>/dev/null || true
        wait "$emulator_pid" 2>/dev/null || true
    fi
    rm -rf -- "$scratch_dir"
}
trap cleanup EXIT
trap 'exit 130' INT
trap 'exit 143' TERM

# Avoid the production Firebase configuration and ambient service-account credentials.
unset GOOGLE_APPLICATION_CREDENTIALS FIREBASE_CONFIG GCLOUD_PROJECT GOOGLE_CLOUD_PROJECT
export NO_PROXY="${NO_PROXY:+${NO_PROXY},}127.0.0.1,localhost"
export no_proxy="${no_proxy:+${no_proxy},}127.0.0.1,localhost"
export FIRESTORE_EMULATOR_HOST="$host:$port"

if curl --noproxy '*' -sS --max-time 1 "http://$host:$port/" >/dev/null 2>&1; then
    echo "Refusing to use an existing listener on $host:$port" >&2
    exit 1
fi

# Official CLI 16.0.1 manifest pins this emulator JAR and SHA-256. The optional
# local JAR override is still verified before it is executed.
jar="${FIRESTORE_EMULATOR_JAR:-$scratch_dir/cloud-firestore-emulator-v$emulator_version.jar}"
if [[ -z "${FIRESTORE_EMULATOR_JAR:-}" ]]; then
    curl --fail --silent --show-error --location --retry 2 --max-time 180 \
        --output "$jar" \
        "https://storage.googleapis.com/firebase-preview-drop/emulator/cloud-firestore-emulator-v$emulator_version.jar"
fi
printf '%s  %s\n' "$emulator_sha256" "$jar" | sha256sum --check -
if [[ "$(wc -c < "$jar")" -ne "$emulator_size" ]]; then
    echo "Firestore emulator JAR has an unexpected size" >&2
    exit 1
fi

"$java_bin" -Duser.language=en -jar "$jar" --host "$host" --port "$port" \
    --project_id "$project_id" --single_project_mode true \
    --rules "../../firestore.rules" > "$scratch_dir/emulator.log" 2>&1 &
emulator_pid=$!
ready=0
for _ in {1..60}; do
    if ! kill -0 "$emulator_pid" 2>/dev/null; then
        cat "$scratch_dir/emulator.log" >&2
        exit 1
    fi
    if curl --noproxy '*' -sS --max-time 1 "http://$host:$port/" >/dev/null 2>&1; then
        ready=1
        break
    fi
    sleep 1
done
if [[ "$ready" != 1 ]]; then
    cat "$scratch_dir/emulator.log" >&2
    exit 1
fi
npm test
