#!/usr/bin/env bash
set -euo pipefail

BASE_URL="${APP_BASE_URL:-http://localhost:8080}"

echo "[1/4] 檢查存活端點: ${BASE_URL}/live"
liveness="$(curl -fsS "${BASE_URL}/live")"
echo "${liveness}" | grep -q '"status":"UP"' || {
  echo "FAIL: liveness.status 不是 UP"
  exit 1
}

echo "[2/4] 檢查就緒端點: ${BASE_URL}/ready"
readiness="$(curl -fsS "${BASE_URL}/ready")"
echo "${readiness}" | grep -q '"status":"UP"' || {
  echo "FAIL: readiness.status 不是 UP"
  exit 1
}
echo "${readiness}" | grep -q '"db":"UP"' || {
  echo "FAIL: readiness.db 不是 UP"
  exit 1
}

echo "[3/4] 檢查電影清單: ${BASE_URL}/api/movies"
movies="$(curl -fsS "${BASE_URL}/api/movies")"
movie_count="$(echo "${movies}" | grep -Eo '"id":"mv-[0-9]+"' | wc -l | tr -d ' ')"
if [[ "${movie_count}" -lt 10 ]]; then
  echo "FAIL: 電影數量小於 10 (實際: ${movie_count})"
  exit 1
fi

echo "[4/4] 檢查輪播圖片欄位"
echo "${movies}" | grep -q '"carouselImageUrl"' || {
  echo "FAIL: 電影資料缺少 carouselImageUrl"
  exit 1
}

echo "PASS: production smoke check 通過"
