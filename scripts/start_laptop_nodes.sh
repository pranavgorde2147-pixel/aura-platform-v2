#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
BUILD_DIR="${ROOT_DIR}/build"

if [[ -f "${ROOT_DIR}/.env" ]]; then
  set -a
  # shellcheck disable=SC1091
  source "${ROOT_DIR}/.env"
  set +a
fi

if [[ ! -x "${BUILD_DIR}/server-2/aura_server2" || ! -x "${BUILD_DIR}/server-3/aura_server3" ]]; then
  echo "Building AURA Server 2 and Server 3 (C++20)..."
  cmake -S "${ROOT_DIR}" -B "${BUILD_DIR}" -DCMAKE_BUILD_TYPE=Release
  cmake --build "${BUILD_DIR}" --target aura_server2 aura_server3 -j"$(nproc)"
fi

export AURA_DATA_ROOT="${AURA_DATA_ROOT:-${ROOT_DIR}/data}"
export INTERNAL_SERVICE_TOKEN="${INTERNAL_SERVICE_TOKEN:-${INTERNAL_API_TOKEN:-}}"
: "${INTERNAL_SERVICE_TOKEN:?Set INTERNAL_SERVICE_TOKEN (or INTERNAL_API_TOKEN) in .env to match Render Server 1}"
export AURA_MASTER_KEY="${AURA_MASTER_KEY:?Set AURA_MASTER_KEY in .env to match Render Server 1}"
export SERVER_2_PORT="${SERVER_2_PORT:-8002}"
export SERVER_3_PORT="${SERVER_3_PORT:-8003}"
export SERVER_3_URL="http://127.0.0.1:${SERVER_3_PORT}"

mkdir -p "${AURA_DATA_ROOT}/brains"

cleanup() {
  echo "Stopping laptop Server 2 and Server 3..."
  kill "${PID2:-}" "${PID3:-}" 2>/dev/null || true
}
trap cleanup EXIT INT TERM

"${BUILD_DIR}/server-3/aura_server3" &
PID3=$!
sleep 0.5
"${BUILD_DIR}/server-2/aura_server2" &
PID2=$!

echo "Laptop nodes running:"
echo "  Server 3 (Brain SQLite + Storage): http://127.0.0.1:${SERVER_3_PORT}"
echo "  Server 2 (AI Runtime):             http://127.0.0.1:${SERVER_2_PORT}"
echo "  Data root (per-user brains):       ${AURA_DATA_ROOT}/brains"
echo ""
echo "Expose BOTH Server 2 and Server 3 to Render using ONE tunnel:"
echo "  cloudflared tunnel --url http://127.0.0.1:${SERVER_2_PORT}"
echo ""
echo "Then on Render Server 1, set ONLY SERVER_2_URL to that https://....trycloudflare.com URL"
echo "(leave SERVER_3_URL blank so Server 1 automatically routes via Server 2)."
wait
