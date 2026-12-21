#!/usr/bin/env bash
set -euo pipefail

REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
WEB_DIR="${REPO_ROOT}/ui/web"
DIST_DIR="${REPO_ROOT}/ui/dist"
ANDROID_WEB_DIR="${REPO_ROOT}/android/app/src/main/assets/web"

cd "${WEB_DIR}"
echo "[build-web-linux] node $(node --version), npm $(npm --version), platform $(uname -sm)"

npm ci
npm run lint
npm test
npm run test:ui
npm run build

rm -rf "${ANDROID_WEB_DIR}"
mkdir -p "${ANDROID_WEB_DIR}"
cp -R "${DIST_DIR}/." "${ANDROID_WEB_DIR}/"

diff -r "${DIST_DIR}" "${ANDROID_WEB_DIR}"
echo "[build-web-linux] Verified: ui/dist and android/app/src/main/assets/web are byte-for-byte identical."
