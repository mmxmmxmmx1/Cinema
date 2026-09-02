# 監控與告警建議

## 1. 即時健康檢查

- 存活端點：`/live`
  - 只確認 Java 程序可以回應，不查詢資料庫。
  - 適合容器 liveness probe，避免 DB 暫時故障造成應用程式反覆重啟。
- 就緒端點：`/ready`
  - 檢查資料庫；DB 非 `UP` 時回 HTTP `503`。
  - 適合 readiness probe 與外部可用性監控。
- 相容端點：`/api/health`，行為等同 `/ready`。
- 建議每 30-60 秒探測，並同時檢查 HTTP 狀態碼與 JSON。
- 資料庫連線池與 driver 預設在 3-5 秒內失敗，可由 `DB_*_TIMEOUT_MS` 環境變數調整。

## 2. 核心營運指標

1. 付款失敗率（24h）
2. 未付款逾時訂單數
3. 取消訂單比例
4. 通知未讀量異常成長
5. 平均與 P95 API 延遲
6. `payment_transactions` 中 `UNKNOWN` / `REQUIRES_REFUND` 數量與最長未處理時間
7. `order_side_effect_outbox` 未完成事件數、最長等待時間與最高重試次數

IT 頁顯示的百分比是「24 小時稽核事件成功率」，不是實際 API uptime；真實可用率應由外部探針或監控系統計算。

## 3. 最低可行告警規則

- 連續 3 次 readiness fail -> 立即告警
- 付款失敗率 > 20% (15 分鐘視窗) -> 告警
- 5xx 比例 > 2% (5 分鐘視窗) -> 告警
- DB 連線失敗 > 0 -> 告警
- `UNKNOWN` 或 `REQUIRES_REFUND` 新增 > 0 -> 立即告警並停止該訂單再次付款
- `PROCESSING` 超過 2 分鐘 -> 告警；系統會將其轉為 `UNKNOWN` 等待對帳
- outbox 未完成事件超過 5 分鐘或同一事件重試 5 次以上 -> 告警；訂單核心狀態已提交，不應人工重送付款

## 4. 建議工具

- Prometheus + Grafana（監控）
- Loki/ELK（日誌）
- Alertmanager（通知）
