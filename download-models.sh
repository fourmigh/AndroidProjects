#!/usr/bin/env bash
# macOS / Linux counterpart of download-models.bat.
# Usage: ./download-models.sh <project-folder>

set -euo pipefail

usage() {
    cat <<'EOF'
Usage: ./download-models.sh <project-folder>

Downloads model files for a provider project. Each model file has a
same-name .url file next to it, e.g. models/det/inference.onnx.url holds
the URL for models/det/inference.onnx.

Environment:
  HF_MIRROR   Optional mirror for huggingface.co URLs,
              e.g. HF_MIRROR=https://hf-mirror.com

Examples:
  ./download-models.sh OnDeviceOcr
  HF_MIRROR=https://hf-mirror.com ./download-models.sh OnDeviceOcr
EOF
}

if [ "$#" -eq 0 ]; then
    usage
    exit 1
fi

case "$1" in
    -h|--help|"/?")
        usage
        exit 0
        ;;
esac

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
PROJECT="$1"
PROJECT_DIR="$SCRIPT_DIR/$PROJECT"

if [ ! -d "$PROJECT_DIR" ]; then
    echo "[ERROR] Project folder not found: $PROJECT" >&2
    exit 1
fi

MIRROR="${HF_MIRROR:-}"
TOTAL=0
SKIPPED=0
FAILED=0

echo "[INFO] Scanning for .url files under $PROJECT (excluding build dirs)..."

while IFS= read -r url_file; do
    [ -n "$url_file" ] || continue
    TOTAL=$((TOTAL + 1))
    target="${url_file%.url}"
    url="$(head -n 1 "$url_file" | tr -d '\r' | sed -E 's/^[[:space:]]+//; s/[[:space:]]+$//')"

    if [ -z "$url" ]; then
        echo "[WARN] Empty url file: $url_file"
        SKIPPED=$((SKIPPED + 1))
        continue
    fi

    if [ -n "$MIRROR" ]; then
        url="${url/https:\/\/huggingface.co/$MIRROR}"
    fi

    if [ -s "$target" ]; then
        echo "[SKIP] $target already exists"
        SKIPPED=$((SKIPPED + 1))
        continue
    fi

    mkdir -p "$(dirname "$target")"
    echo "[GET ] $target"
    echo "       from $url"
    if curl -L --fail --silent --show-error \
        --retry 3 --retry-delay 3 -C - \
        -o "$target" "$url"; then
        echo "[OK  ] $target"
    else
        echo "[ERROR] Download failed: $url" >&2
        FAILED=$((FAILED + 1))
    fi
done <<EOF
$(find "$PROJECT_DIR" -type f -name '*.url' \
    -not -path '*/build/*' \
    -not -path '*/.gradle/*' \
    -not -path '*/.git/*' | sort)
EOF

if [ "$TOTAL" -eq 0 ]; then
    echo "[WARN] No .url files found under $PROJECT. Nothing to download." >&2
    echo "       Projects such as OnDeviceTranslate use their own model download script." >&2
    exit 1
fi

echo
if [ "$FAILED" -eq 0 ]; then
    echo "===== Done: $TOTAL item(s), $SKIPPED skipped, 0 failed ====="
else
    echo "===== DONE WITH ERRORS: $FAILED of $TOTAL failed =====" >&2
    exit 1
fi
