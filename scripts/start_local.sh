#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
BUILD_DIR="${ROOT_DIR}/build"

if [[ ! -x "${BUILD_DIR}/server-1/aura_server1" ]]; then
  echo "Building AURA C++20 servers..."
  cmake -S "${ROOT_DIR}" -B "${BUILD_DIR}" -DCMAKE_BUILD_TYPE=Release
  cmake --build "${BUILD_DIR}" -j"$(nproc)"
fi

export AURA_ENV="${AURA_ENV:-development}"
export DATABASE_URL="${DATABASE_URL:-sqlite://${ROOT_DIR}/data/platform/platform.db}"
export AURA_DATA_ROOT="${AURA_DATA_ROOT:-${ROOT_DIR}/data}"
export FRONTEND_DIR="${FRONTEND_DIR:-${ROOT_DIR}/frontend}"
export JWT_SECRET="${JWT_SECRET:-local_dev_jwt_secret_change_in_prod}"
export INTERNAL_SERVICE_TOKEN="${INTERNAL_SERVICE_TOKEN:-local_dev_internal_token_change_in_prod}"
export AURA_MASTER_KEY="${AURA_MASTER_KEY:-local_dev_master_key_32bytes_min}"
export PORT="${PORT:-10000}"
export SERVER_2_PORT="${SERVER_2_PORT:-8002}"
export SERVER_3_PORT="${SERVER_3_PORT:-8003}"
export SERVER_2_URL="http://127.0.0.1:${SERVER_2_PORT}"
export SERVER_3_URL="http://127.0.0.1:${SERVER_3_PORT}"

mkdir -p "${AURA_DATA_ROOT}/brains" "${ROOT_DIR}/data/platform"

cleanup() {
  echo "Stopping AURA servers..."
  kill "${PID1:-}" "${PID2:-}" "${PID3:-}" 2>/dev/null || true
}
trap cleanup EXIT INT TERM

"${BUILD_DIR}/server-3/aura_server3" &
PID3=$!
sleep 0.5
"${BUILD_DIR}/server-2/aura_server2" &
PID2=$!
sleep 0.5
"${BUILD_DIR}/server-1/aura_server1" &
PID1=$!

echo "AURA Ecosystem running:"
echo "  Server 1 (API Gateway + Web UI): http://localhost:${PORT}"
echo "  Server 2 (AI Runtime):           http://localhost:${SERVER_2_PORT}"
echo "  Server 3 (Brain Vault Engine):   http://localhost:${SERVER_3_PORT}"
wait
