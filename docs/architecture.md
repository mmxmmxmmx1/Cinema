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

- `templates/fragments/layout.html`：所有 Thymeleaf 頁面共用 charset、viewport、title 與樣式載入。
- `templates/fragments/member.html`：會員導覽、未讀通知徽章、flash message 與閒置登出元件。
- `static/css/page-base.css`：全 Thymeleaf 頁面的 box sizing、表單字型與 focus 樣式。
- `static/css/auth.css`：會員/員工登入頁共用樣式，登入頁只以 body class 切換差異。
- `static/css/member-area.css`：會員專區 Thymeleaf 頁面共用樣式。
- `static/css/backoffice.css`：員工、主管、IT 與管理員頁面的共用樣式。
- `static/css/standalone-pages.css`：密碼重設與錯誤頁共用樣式。
- `static/css/styles.css`：首頁 SPA 與共用浮動選單樣式。

### 前端建置邊界

- `frontend/src`：SPA、vendor loader 與共用頁面腳本的唯一可編輯原始碼。
- `frontend/scripts/build.mjs`：使用 Vue 3.3.4 compiler-dom 將字串模板預編譯成 render function，並同步 runtime-only Vue。
- `src/main/resources/static/js`：由 `npm run build` 產生且提交的 Spring Boot 靜態成果，不直接編輯。
- `npm run check`：執行 ESLint、Node 單元測試與生成檔同步檢查；CI 的 `frontend` job 會阻擋過期成果。
- 公開 SPA 與後台共用 `script-src 'self'` CSP，不允許 `unsafe-eval`；啟動錯誤只使用 DOM `textContent` 呈現。

### 訂單模組邊界

- `MemberOrderService`：建立與取消訂單的交易協調，付款入口委派給 `OrderPaymentService`；不直接執行 SQL。
- `MemberOrderQueryService`：訂單列表、明細、首頁有效/歷史訂單與近期場次查詢。
- `OrderReservationService`：座位鎖定、會員場次配額、釋放與舊訂單鎖位修復。
- `OrderPaymentService`：以「短交易準備、無交易呼叫閘道、短交易完成」協調付款冪等與結果落庫。
- `OrderMaintenanceService`：逾時訂單與管理員資料修復；每次依建立時間由舊到新最多處理 100 筆，`OrderExpirationScheduler` 只負責排程觸發。
- `OrderSideEffectOutboxService`、`OrderSideEffectOutboxProcessor`：將點數與通知事件和訂單狀態原子寫入，提交後立即嘗試處理，失敗則依退避時間重試。
- `OrderPolicy`：單筆張數、同場次張數、付款期限與取消期限規則。
- `MemberOrderDao`、`OrderReservationDao`、`PaymentAttemptDao`、`OrderSideEffectOutboxDao`：各自封裝訂單、座位/配額、付款與 outbox SQL。

依賴方向固定為 `Controller -> Service -> DAO -> JdbcTemplate`。DAO 不依賴 Service，查詢服務不呼叫命令服務。建立與取消各自在單一資料庫交易內；付款拆成兩個 `REQUIRES_NEW` 短交易，`PaymentGateway` 則以 `NOT_SUPPORTED` 執行，因此外部等待期間不持有會員列鎖或訂單列鎖。

## 2. 核心流程

1. 會員選位建立 `PENDING` 訂單時，立即寫入 `member_tickets` 鎖位，並在訂單保存不可變的放映日期與開始時間快照。
2. `member_screening_quota_slots` 以四個資料庫唯一 slot 原子限制同一會員於同一場次最多持有 4 張票。
3. `PENDING` 訂單付款失敗後轉為 `FAILED`，仍沿用原訂單與鎖位重試，不會重新建立訂單。
4. `PENDING` 與 `FAILED` 都從建立時間起保留 15 分鐘；逾時後轉為 `EXPIRED`，並釋放座位與會員場次配額。
5. 付款成功後將訂單狀態改為 `PAID`，座位保留為正式購票紀錄。
6. 取消訂單時刪除 `member_tickets` 並釋放會員場次配額；歷史訂單仍使用建立時的放映快照。
7. 付款準備階段先寫入 `payment_transactions.PROCESSING`；同一訂單的其他付款請求會被拒絕，避免不同冪等鍵仍重複呼叫閘道。
8. 閘道拋出例外或完成結果無法可靠落庫時，付款交易改為 `UNKNOWN` 並阻擋再次付款；若訂單已取消但閘道回成功，則標記 `REQUIRES_REFUND` 供人工對帳。
9. 建單、付款、取消或逾期時，只在核心交易內寫入 `order_side_effect_outbox`；交易提交後才處理通知與點數。失敗事件保留錯誤、嘗試次數與下次重試時間，不會反向回滾已提交的訂單。

## 3. 重要設計

- 場次座位唯一鍵：`(movie_id, show_start_at, showtime_id, seat_id)`，與場次複合識別一致並防止同場同座重複售出。
- 會員場次配額唯一鍵：`(member_id, movie_id, showtime_id, show_start_at, slot_no)`，防止併發請求突破 4 張上限。
- 訂單擁有者外鍵：`member_tickets` 與 `member_screening_quota_slots` 以 `(order_id, member_id)` 複合外鍵連回 `member_orders`，防止票券或配額錯掛會員；刪除訂單會連動釋放兩者。
- 付款冪等：`payment_idempotency` 搭配訂單層級 `PROCESSING` claim，防止相同或不同冪等鍵重複扣款。
- 付款失敗關閉：`UNKNOWN`、`REQUIRES_REFUND` 未對帳前不可重試或由逾期排程釋位；超過 2 分鐘的孤立 `PROCESSING` 會轉為 `UNKNOWN`。
- 訂單與會員資料列鎖：只在付款準備與完成短交易中持有；付款閘道等待期間不持鎖。
- 取消競態：訂單存在 `PROCESSING` 或未對帳結果時拒絕取消；若取消先取得訂單鎖，付款準備階段會看到 `CANCELLED` 而不呼叫閘道。
- 副作用冪等：outbox 的 `event_key` 與站內通知的 `event_key` 都有唯一鍵；點數帳本沿用 `ORDER_PAID:{orderId}`／`ORDER_CANCELLED:{orderId}` 唯一事件鍵。處理器鎖定單筆事件，點數、通知與 `processed_at` 在同一短交易完成。
- 電影與場次保護：已有未來有效訂單或鎖位時，場次不可修改/停用，整部電影也不可下架；建單與電影下架會鎖定同一筆電影資料以序列化競態。
- 點數帳本：`member_point_ledger` 是餘額重算來源；會員頁只顯示設定天數內的明細，但取消回沖、兌換及負點數都永久保留。兌換後取消原付款訂單可形成負債，後續回饋先抵扣負債。
- 通知保留：站內通知預設保留 30 天並定時清理。
- 全站閒置登出：`server.servlet.session.timeout=10m`；`SessionExpirationFilter` 依 realm 的真實活動時間失效認證。SPA 使用者互動才發送 heartbeat，並以 `localStorage` 同步同來源分頁；公開訂票時段輪詢不攜帶 session。
- API 防刷：以資料庫 bucket 列鎖原子限流，覆蓋下單/付款/取消、通知已讀、公開註冊、忘記密碼與重設密碼。
- 登入防護：每次失敗同時累加標準化帳號與來源 IP，防止同 IP 輪流嘗試多個帳號。
- 管理員授權：每次存取管理員路徑都重新查詢員工目前角色；角色更新與稽核同一交易，並序列化 ADMIN 變更以保證至少保留一名 ADMIN。
- 正式環境資料庫故障：電影、場次、座位與營運指標 fail-closed 並回報 `503`；內建電影與零值指標 fallback 僅限 dev/test。
- 時間顯示：共用 formatter 只保存格式樣式，每次輸出才讀取 `AppClock` 目前時區，避免類別載入順序固定舊時區。

## 4. 可觀測性

- `audit_logs` 記錄關鍵操作（建立訂單、付款、取消、排程失效）。
- `order_side_effect_outbox` 的未完成筆數、最舊事件時間、`attempt_count` 與 `last_error` 應納入營運監控。
- API 回應統一 `ApiError`，含 `traceId`（`X-Trace-Id`）。
- 未處理 API 例外只回傳通用訊息，完整 stack trace 與 `traceId` 留在伺服器日誌。
- `/live` 只回報 Java 程序存活；`/ready` 與相容端點 `/api/health` 會檢查資料庫，DB 非 `UP` 時回傳 `DOWN` 與 HTTP `503`。
- dev/prod 的 Hikari 連線取得、連線驗證與 MySQL connect/socket timeout 預設限制在 3-5 秒內。
- 訂單列表先批次取得不可修改的電影目錄快照，再由 Map 解析電影名稱與場次片長，不在訂單迴圈內重複查詢電影資料。
- CI 除 H2 基線測試外，另以隔離 MySQL 8 從空 schema 套用、validate 並重跑全部 Flyway migration，避免 MySQL 專屬 DDL 只在部署時才被發現。
