#!/usr/bin/env bash
# Materializes a clean, buildable, production-only Linkpoint-Android tree with
# strictly fewer than 1,000 tracked files (suitable for external importers that
# truncate workspaces above 1,000 files).
#
# Usage:
#   ./scripts/export-import-build.sh --output <dir> [--source <dir>] [--max-files 999]

set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
DEFAULT_SOURCE="$(cd "$SCRIPT_DIR/.." && pwd)"

SOURCE_DIR="$DEFAULT_SOURCE"
OUTPUT_DIR=""
MAX_FILES=999

usage() {
    cat <<'EOF'
Usage: export-import-build.sh --output <dir> [--source <dir>] [--max-files <N>]

Materializes a clean, production-only Linkpoint-Android tree containing strictly
fewer than 1,000 files (default ceiling: 999).

Options:
  --output <dir>     Destination directory for the exported slim tree (required).
                     Existing contents are replaced cleanly.
  --source <dir>     Source repository directory (default: repo root).
  --max-files <N>    Maximum allowed file count (default: 999; must be < 1000).
  -h, --help         Show this help message.
EOF
}

while [ "$#" -gt 0 ]; do
    case "$1" in
        --output)
            OUTPUT_DIR="${2:-}"
            shift 2
            ;;
        --source)
            SOURCE_DIR="${2:-}"
            shift 2
            ;;
        --max-files)
            MAX_FILES="${2:-}"
            shift 2
            ;;
        -h|--help)
            usage
            exit 0
            ;;
        *)
            echo "export-import-build error: unknown argument '$1'" >&2
            usage >&2
            exit 2
            ;;
    esac
done

if [ -z "$OUTPUT_DIR" ]; then
    echo "export-import-build error: --output <dir> is required." >&2
    usage >&2
    exit 2
fi

if ! [[ "$MAX_FILES" =~ ^[0-9]+$ ]] || [ "$MAX_FILES" -ge 1000 ] || [ "$MAX_FILES" -lt 1 ]; then
    echo "export-import-build error: --max-files must be an integer between 1 and 999 (got '$MAX_FILES')." >&2
    exit 2
fi

SOURCE_DIR="$(cd "$SOURCE_DIR" && pwd)"
mkdir -p "$OUTPUT_DIR"
OUTPUT_DIR="$(cd "$OUTPUT_DIR" && pwd)"

if [ "$OUTPUT_DIR" = "$SOURCE_DIR" ] || [[ "$OUTPUT_DIR" == "$SOURCE_DIR"/* && "$OUTPUT_DIR" != "$SOURCE_DIR/build/"* ]]; then
    echo "export-import-build error: --output ('$OUTPUT_DIR') must be outside source tree or under build/." >&2
    exit 2
fi

# Clean destination directory before materializing.
find "$OUTPUT_DIR" -mindepth 1 -maxdepth 1 -exec rm -rf {} +

MANIFEST_SCRIPT="$DEFAULT_SOURCE/tools/ci/import_build_manifest.py"
if [ ! -f "$MANIFEST_SCRIPT" ]; then
    echo "export-import-build error: shared manifest module not found at '$MANIFEST_SCRIPT'." >&2
    exit 1
fi

MANIFEST_TMP="$(mktemp)"
MANIFEST_PATHS_TMP="$(mktemp)"
trap 'rm -f "$MANIFEST_TMP" "$MANIFEST_PATHS_TMP"' EXIT

python3 "$MANIFEST_SCRIPT" --repo-root "$SOURCE_DIR" --print0 > "$MANIFEST_PATHS_TMP"

copy_allowlisted_file() {
    local rel="$1"
    local src="$SOURCE_DIR/$rel"
    if [ ! -e "$src" ] && [ ! -L "$src" ]; then
        return 0
    fi
    local dst="$OUTPUT_DIR/$rel"
    mkdir -p "$(dirname "$dst")"
    if [ -L "$src" ]; then
        cp -P "$src" "$dst"
    else
        cp -p "$src" "$dst"
    fi
    printf '%s\n' "$rel" >> "$MANIFEST_TMP"
}

while IFS= read -r -d '' rel; do
    copy_allowlisted_file "$rel"
done < "$MANIFEST_PATHS_TMP"

TOTAL_FILES="$(wc -l < "$MANIFEST_TMP" | tr -d '[:space:]')"

echo "=== Linkpoint-Android Import Build Export ==="
echo "Source:     $SOURCE_DIR"
echo "Output:     $OUTPUT_DIR"
echo "File count: $TOTAL_FILES (limit: <= $MAX_FILES, strict < 1000)"
echo ""
echo "Directory breakdown:"
awk -F/ '{
    if (NF == 1) print "(root)";
    else if ($1 == "app" || $1 == "core") {
        if (NF >= 3 && $2 == "src") print $1"/"$2"/"$3;
        else print $1;
    } else print $1;
}' "$MANIFEST_TMP" | sort | uniq -c | sort -rn

# Verify essential build files were exported.
REQUIRED_BUILD_FILES=(
    "settings.gradle.kts"
    "build.gradle.kts"
    "gradle.properties"
    "gradle/libs.versions.toml"
    "gradlew"
    "core/build.gradle.kts"
    "app/build.gradle.kts"
)
missing=0
for req in "${REQUIRED_BUILD_FILES[@]}"; do
    if [ ! -f "$OUTPUT_DIR/$req" ]; then
        echo "export-import-build error: required build file missing from export: $req" >&2
        missing=$((missing + 1))
    fi
done
if [ "$missing" -gt 0 ]; then
    exit 1
fi

if [ "$TOTAL_FILES" -ge 1000 ] || [ "$TOTAL_FILES" -gt "$MAX_FILES" ]; then
    echo "" >&2
    echo "export-import-build error: exported file count ($TOTAL_FILES) exceeds limit (max $MAX_FILES, strict < 1000)." >&2
    exit 1
fi

echo ""
echo "[export-import-build] OK: $TOTAL_FILES files exported (< 1,000 limit satisfied)."
