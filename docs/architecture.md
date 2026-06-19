# 系統架構（不依賴外部真實服務）

## 1. 架構分層

- `Controller`：處理頁面與 API 請求。
- `Service`：業務規則（訂票限制、付款流程、通知、點數、維修流程）。
- `DAO/JdbcTemplate`：讀寫 MySQL。
- `Flyway`：資料庫 schema 與資料結構演進。

### 頁面 Controller 邊界

- `AuthPageController`：統一登入入口、會員登入頁、員工登入頁。
- `MemberHomeController`：會員首頁與會員活動心跳。
- `EmployeeHomeController`：員工首頁、IT/主管/管理員 dashboard 與員工活動心跳。
- `PageSessionSupport`：頁面 controller 共用的登入狀態、鎖定訊息與最後活動時間更新。

### 前端樣式邊界

- `static/css/auth.css`：會員/員工登入頁共用樣式，登入頁只以 body class 切換差異。
- `static/css/member-area.css`：會員專區 Thymeleaf 頁面共用樣式。
- `static/css/styles.css`：首頁 SPA 與共用浮動選單樣式。

## 2. 核心流程

1. 會員選位建立 `PENDING` 訂單時，立即寫入 `member_tickets` 鎖位。
2. `PENDING` 訂單預設保留 15 分鐘，避免同場次同座位被重複下單。
3. 付款成功後將訂單狀態改為 `PAID`，座位保留為正式購票紀錄。
4. 逾時未付款時，排程將訂單轉為 `EXPIRED` 並刪除 `member_tickets` 釋放座位。
5. 取消訂單時刪除 `member_tickets`（釋放座位）。

## 3. 重要設計

- 場次座位唯一鍵：`(show_start_at, showtime_id, seat_id)`，防止同場同座重複售出。
- 付款冪等：`payment_idempotency` 防止重複扣款。
- 通知保留：站內通知預設保留 30 天並定時清理。
- 全站閒置登出：`server.servlet.session.timeout=10m`。
- API 防刷：會員下單/付款/取消與通知已讀具備每分鐘限流。

## 4. 可觀測性

- `audit_logs` 記錄關鍵操作（建立訂單、付款、取消、排程失效）。
- API 回應統一 `ApiError`，含 `traceId`（`X-Trace-Id`）。
