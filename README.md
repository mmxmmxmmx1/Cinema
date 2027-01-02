# Cinema 電影訂票系統｜Java Spring Boot 後端作品集

Version: v1.0 Portfolio Release

電影院訂票 side project，技術棧為 Spring Boot + Thymeleaf + MySQL。

## 專案現況（以目前程式碼為準）

- Spring Boot：`3.5.15`（`pom.xml`）
- Java：`17`
- 資料庫：MySQL `8.0.x`（建議 `8.0.36+`）
- 前端工具鏈：Node.js `20.19+`（CI 使用 Node 24）與 npm
- 前端：Vue（本機靜態檔）+ Thymeleaf
- 圖片素材：本機靜態資源 `src/main/resources/static/images`
- 付款：預設 `mock`（可由環境變數覆寫）
- 通知：預設 `inapp`（可由環境變數覆寫）

## 功能範圍

- 會員登入、訂票、付款（mock）、訂單與歷史訂單
- 會員點數（累積與兌換）
- 站內通知（預設保留 30 天）
- 員工後台（每日待辦、影廳檢查表、維修申請）
- 管理員功能（角色管理、場次管理：新增/更新/停用）
- API 防刷限流（訂單、通知、註冊與密碼重設）+ Trace Id 錯誤追蹤
- 密碼重設碼使用 256-bit 隨機值且僅保存 SHA-256 雜湊；只有 `dev`／`demo`／`test` 會在頁面顯示 demo 重設碼

## 目前 Demo 素材

README 內的圖片直接引用目前專案內的本機靜態素材，不再依賴外部 IMDb 或第三方海報連結。10 組電影海報與輪播圖已轉為 WebP，整個靜態圖片目錄約 `2.75 MiB`。

### 品牌圖

<img src="src/main/resources/static/images/sleep.jpg" width="180" alt="很好睡電影院品牌圖">

### 電影目錄與圖片對照

| ID | 電影名稱 | 直式海報 | 首頁輪播圖 | 說明 |
|---|---|---|---|---|
| `mv-01` | 貓砂:第二部 | <img src="src/main/resources/static/images/貓砂-poster.webp" width="80" alt="貓砂:第二部直式海報"> | <img src="src/main/resources/static/images/貓砂-carousel.webp" width="160" alt="貓砂:第二部首頁輪播圖"> | 保羅貓崔迪與貓妮以及弗瑞曼貓人聯手,向毀滅他家族的陰謀者展開報復。 |
| `mv-02` | 貓本海默 | <img src="src/main/resources/static/images/貓本海默-poster.webp" width="80" alt="貓本海默直式海報"> | <img src="src/main/resources/static/images/貓本海默-carousel.webp" width="160" alt="貓本海默首頁輪播圖"> | 貓伯特貓本海默的一生,從他在原子彈研發中的角色,到他面臨的道德困境。 |
| `mv-03` | 狗狗人:穿越新宇宙 | <img src="src/main/resources/static/images/狗狗人-poster.webp" width="80" alt="狗狗人:穿越新宇宙直式海報"> | <img src="src/main/resources/static/images/狗狗人-carousel.webp" width="160" alt="狗狗人:穿越新宇宙首頁輪播圖"> | 狗爾斯摩拉斯再次穿越多重宇宙,與其他狗狗人並肩作戰。 |
| `mv-04` | 星際貓攻隊3 | <img src="src/main/resources/static/images/星際貓攻隊3-poster.webp" width="80" alt="星際貓攻隊3直式海報"> | <img src="src/main/resources/static/images/星際貓攻隊3-carousel.webp" width="160" alt="星際貓攻隊3首頁輪播圖"> | 貓爵與他的團隊踏上一場全新的冒險,面對來自宇宙的威脅。 |
| `mv-05` | 狗比 | <img src="src/main/resources/static/images/狗比-poster.webp" width="80" alt="狗比直式海報"> | <img src="src/main/resources/static/images/狗比-carousel.webp" width="160" alt="狗比首頁輪播圖"> | 狗比與肯踏上現實世界的旅程,發現真實生活的美好與挑戰。 |
| `mv-06` | 不可能的任務-貓咪神算 | <img src="src/main/resources/static/images/不可能的任務-貓咪神算-poster.webp" width="80" alt="不可能的任務-貓咪神算直式海報"> | <img src="src/main/resources/static/images/不可能的任務-貓咪神算-carousel.webp" width="160" alt="不可能的任務-貓咪神算首頁輪播圖"> | TICA 探員貓森韓特面對他職業生涯中最致命的任務。 |
| `mv-07` | 捍衛狗狗4 | <img src="src/main/resources/static/images/捍衛狗狗4-poster.webp" width="80" alt="捍衛狗狗4直式海報"> | <img src="src/main/resources/static/images/捍衛狗狗4-carousel.webp" width="160" alt="捍衛狗狗4首頁輪播圖"> | 約翰狗狗尋找擊敗高桌會的方法,以贏回他的自由。 |
| `mv-08` | 貓貓俠 | <img src="src/main/resources/static/images/貓貓俠-poster.webp" width="80" alt="貓貓俠直式海報"> | <img src="src/main/resources/static/images/貓貓俠-carousel.webp" width="160" alt="貓貓俠首頁輪播圖"> | 布魯斯貓恩在高譚市擔任蝙蝠俠的第二年,追蹤一名殘忍的連環殺手。 |
| `mv-09` | 阿凡狗_誰之道 | <img src="src/main/resources/static/images/阿凡狗_誰之道-poster.webp" width="80" alt="阿凡狗_誰之道直式海報"> | <img src="src/main/resources/static/images/阿凡狗_誰之道-carousel.webp" width="160" alt="阿凡狗_誰之道首頁輪播圖"> | 狗克蘇里與狗蒂莉在潘朵拉星球建立家庭,面對新的威脅。 |
| `mv-10` | 黑貓-烏干達萬歲 | <img src="src/main/resources/static/images/黑貓-烏干達萬歲-poster.webp" width="80" alt="黑貓-烏干達萬歲直式海報"> | <img src="src/main/resources/static/images/黑貓-烏干達萬歲-carousel.webp" width="160" alt="黑貓-烏干達萬歲首頁輪播圖"> | 烏干達王國的領袖們為了保護國家,與強大的海底王國對抗。 |

素材維護位置：
- demo/test fallback catalog：`src/main/java/com/example/cinema/service/MovieService.java`（dev/prod 的 DB 不可用時回傳 `503`，不使用內建資料）
- DB 圖片對照：`src/main/resources/db/migration/R__movie_catalog_assets.sql`
- 已套用資料庫的名稱/描述修正：`src/main/resources/db/migration/V29__...sql` 到 `V39__...sql`
- 圖片檔：`src/main/resources/static/images`

README 主要展示以上目前實際使用的素材，避免與目前程式資料不同步。

## Demo Accounts

> dev seed 帳號來源：`src/main/resources/db/dev-migration/R__dev_seed.sql`

| 角色 | 帳號 | 密碼 | 說明 |
|---|---|---|---|
| 會員 | `member01` | `member01` | 會員登入、訂票、訂單、通知與點數流程 |
| 會員 | `test123` | `test123` | 一般會員測試帳號 |
| 員工 | `emp01` | `emp01` | 員工後台、影廳檢查表與維修流程 |
| 員工 | `em01` | `em01` | 一般員工測試帳號 |

目前 dev seed 的員工帳號預設為 `EMPLOYEE` 角色；若要展示管理員頁面，可在本機 demo DB 中將指定員工調整為 `ADMIN`。

## 架構快覽

```text
Browser (Vue SPA + Thymeleaf)
        |
Spring MVC Controller
        |
Service (訂票/付款/通知/點數/營運)
        |
JdbcTemplate + MySQL
        |
Flyway Migration
```

## 1. 環境需求

- Java `17`
- Maven `3.8+`（建議 `3.9+`）
- MySQL `8.0.x`

說明：
- 專案沒有用 Maven Enforcer 強制版本；以上為目前實測可運作範圍。

## 2. 啟動方式

重要：
- 預設 profile 是 `prod`（`src/main/resources/application.properties`）。
- 本機開發請明確設定 `SPRING_PROFILES_ACTIVE=dev`（建議使用 `.env`）；`dev` 會要求 MySQL 正常連線。
- 只展示電影目錄時可用 `SPRING_PROFILES_ACTIVE=demo mvn spring-boot:run`，不用先準備 `.env` 或啟動 MySQL。`demo` 不執行 Flyway；登入、訂單、付款與員工功能仍需要已遷移的 MySQL。

啟動前必檢查（避免 `Communications link failure`）：

```bash
cp .env.example .env
# 編輯 .env 內 DB 參數（必要）

# `.env` 是 properties 格式，DB_URL 含 `&`，不可直接 source。
while IFS='=' read -r key value; do
  case "$key" in ''|'#'*) continue ;; esac
  export "$key=$value"
done < .env
mysql --connect-timeout=5 \
  -h 127.0.0.1 -P 3306 \
  -u "$DB_USERNAME" "-p$DB_PASSWORD" \
  -D cinema \
  -e "SELECT 1 AS ok;"
```

Spring Boot 啟動時會透過 `spring.config.import` 直接讀取 `.env`；上述匯入只是供 `mysql` 命令使用。

若上面 SQL 無法回傳 `ok=1`，先啟動/修復本機 MySQL，再執行應用程式。
若在受限沙箱/遠端受管環境執行命令，也可能因環境禁止本機 TCP 連線而失敗（此時不代表 MySQL 一定故障）。

啟動：

```bash
mvn spring-boot:run
```

預設首頁：
- `http://localhost:8080/`

登入入口：
- 會員：`/member/login`
- 員工：`/employee/login`
- 統一入口：`/login?target=member`、`/login?target=employee`

API 路徑：
- 主要提供 `/api/**` 與 `/api/v1/**` 雙路徑
- 實際可用端點以各 controller 的 `@RequestMapping` 宣告為準
- 舊版 `/member/api/bookings` 與 `/member/api/v1/bookings` 已停用，固定回 `410 Gone`；目前訂單流程使用 `/member/api/orders`

前端資源說明：
- Vue 由本機靜態檔載入：`/js/vendor/vue.runtime.global.prod.js`
- 核心前端 JS 不依賴外部 CDN
- 字型目前仍使用 Google Fonts（`fonts.googleapis.com` / `fonts.gstatic.com`）

會員 SPA 深連結保護（未登入導回 `/`）：
- `/movies/{movieId}`
- `/movies/{movieId}/showtimes/{showtimeId}`
- `/checkout/{movieId}/showtimes/{showtimeId}`
- `/orders`
- `/orders/{orderId}`

## 3. 資料庫與設定

主要設定檔：
- `src/main/resources/application.properties`
- `src/main/resources/application-dev.properties`
- `src/main/resources/application-demo.properties`
- `src/main/resources/application-prod.properties`

常用環境變數（範例：`.env.example`）：
- `SPRING_PROFILES_ACTIVE`
- `DB_URL` / `DB_USERNAME` / `DB_PASSWORD`
- `DB_POOL_CONNECTION_TIMEOUT_MS`（預設 `5000`）
- `DB_POOL_VALIDATION_TIMEOUT_MS`（預設 `3000`）
- `DB_CONNECT_TIMEOUT_MS` / `DB_SOCKET_TIMEOUT_MS`（預設 `5000`）
- `APP_TIME_ZONE`（預設 `Asia/Taipei`）
- `APP_PAYMENT_PROVIDER`（prod 預設 `mock`）
- `APP_PAYMENT_ALLOW_MODE_OVERRIDE`（prod 預設 `false`；只有 dev/test 顯示成功/失敗/逾時測試選項）
- `APP_NOTIFICATION_PROVIDER`（prod 預設 `inapp`）
- `APP_POINT_LOG_RETENTION_DAYS`（預設 `30`）
- `APP_SECURITY_CSRF_COOKIE_SECURE`（prod 預設 `true`）
- `APP_SECURITY_CSRF_COOKIE_SAME_SITE`（預設 `Lax`）

健康探針：
- `/live`：只檢查 Java 程序是否可回應，不查詢資料庫。
- `/ready`：檢查資料庫，DB 非 `UP` 時回傳 HTTP `503`。
- `/api/health`：保留相容性，行為等同 `/ready`。

Flyway migration 位置：
- `src/main/resources/db/migration`

備份與還原腳本：
- 備份：`scripts/mysql-backup.sh`
  - 需要：`mysqldump`、`DB_USERNAME`、`DB_PASSWORD`
  - 可選：`DB_HOST`（預設 `localhost`）、`DB_PORT`（預設 `3306`）
- 還原：`scripts/mysql-restore.sh <backup.sql|backup.sql.gz>`
  - 需要：`mysql`、`DB_USERNAME`、`DB_PASSWORD`、`CONFIRM_RESTORE=yes`

## 4. Migration 規範（重要）

- 已上線（已套用）的 migration 檔案不要直接修改。
- 要調整 schema，一律新增下一版（例如 `V12__...sql`）。
- 若修改舊 migration 且資料庫已套用，啟動會出現 checksum mismatch。
- `V46` 會改寫內建電影的 demo 時刻表；若這些電影仍有未來的 `PENDING`、`FAILED`、`PAID` 訂單或鎖位，migration 會拒絕套用。請先完成或取消相關訂單，不可直接略過保護。

處理方式（二選一）：
1. 還原舊 migration 檔案內容（推薦）
2. 在確認風險後執行 Flyway repair（只更新 schema history checksum，不重跑 SQL）

常用排查 SQL：
- `SELECT * FROM flyway_schema_history ORDER BY installed_rank;`
- `SELECT * FROM flyway_schema_history WHERE success = 0;`

## 5. 核心規則

- 訂票時段：每日 `07:00` 到 `22:45`
- `22:40` 起顯示即將關閉警示
- 單筆訂單最多 4 張
- 同一會員在同一場次最多 4 張（不同場次可分別購買）
- 不提供電影院地區/地址資料，不提供地區清單 API
- 下單即鎖位（預設 15 分鐘），逾時未付款自動釋放
- 未登入選位時先保留 30 分鐘的瀏覽器結帳草稿，登入成功後返回原結帳頁並重新檢查座位
- 付款失敗沿用同一筆 `FAILED` 訂單重試；訂單列表與明細可回到原訂單繼續付款，不建立第二筆訂單
- 付款採兩段短資料庫交易；呼叫金流閘道期間不持有資料庫交易或訂單列鎖
- 訂單狀態與副作用 outbox 在同一交易提交；通知或點數暫時失敗不回滾訂單，排程會以冪等事件鍵重試
- 付款處理超過 2 分鐘時轉為 `UNKNOWN`，禁止重試並保留鎖位；同一次付款若稍後回傳確定結果，可完成原交易。取消後才收到成功結果則記為 `REQUIRES_REFUND` 等待對帳
- `PENDING` 與 `FAILED` 都從建單時間起計算 15 分鐘
- 開演前 30 分鐘內不可取消已付款訂單
- 座位占用以「場次開始時間」為範圍，不影響下一場
- 訂單保存建單時的放映時間快照，場次日後調整不會改寫歷史訂單
- 密碼規則：至少 6 碼，且需同時包含英文與數字（不可含空白）

## 6. 會員功能

- 點數累積：已付款訂單金額每 `10` 元累積 `1` 點
- 點數兌換：`/member/points`
- 點數帳本完整保留；頁面預設顯示最近 `30` 天，餘額以完整帳本重算
- 兌換後若取消原付款訂單，允許產生並顯示負點數；負債期間不可兌換，後續回饋會優先抵扣
- 我的訂單：`/member/orders`
- 歷史訂單：會員專區「歷史訂單」區塊
- 會員各頁共用導覽列；通知徽章會在標記已讀後重新計算

## 7. 員工與管理員功能

- 員工首頁：`/employee`
- 影廳檢查表：`/employee/checklist`
- 維修申請：`/employee/maintenance`
  - 狀態流程：`OPEN -> IN_PROGRESS -> RESOLVED -> CLOSED`
  - 可轉 `CANCELLED`
- 管理員角色管理：`/employee/admin/roles`
- 管理員電影管理：`/employee/admin/movies`
  - 可新增、編輯、上架及下架電影
  - 電影仍有未來 `PENDING`、`FAILED`、`PAID` 訂單或鎖位時不可下架
- 管理員場次管理：`/employee/admin/showtimes`
  - 可新增/更新場次
  - 可停用場次
  - 已有未來訂單或鎖位的場次不可修改或停用

## 8. 測試

### 基線測試

執行：

```bash
mvn clean test
```

結果判讀：
- 會跑一般單元與整合測試。
- 基線測試使用 `test` profile + H2（`src/test/resources/application-test.properties`），不需要本機 MySQL。
- 條件式測試（Playwright）若未開旗標會顯示 `skipped`（正常）。
- MySQL migration 整合測試若未開 `mysql.integration` 旗標也會顯示 `skipped`（正常）。
- 基線測試若出現 `Communications link failure`，代表 `test` profile/H2 被外部環境設定覆蓋，應先清除該覆蓋。

完整測試矩陣、分層清單與常見測試指令，請參考 `TEST_README.md`。

日常開發建議：

```bash
mvn clean test
```

### 條件式測試（Playwright E2E）

先安裝 Chromium（一次性）：

```bash
PLAYWRIGHT_BROWSERS_PATH=.playwright-browsers \
mvn -B -DskipTests test-compile dependency:build-classpath -Dmdep.outputFile=target/test.classpath

CP="target/test-classes:target/classes:$(cat target/test.classpath)"
PLAYWRIGHT_BROWSERS_PATH=.playwright-browsers \
java -cp "$CP" com.microsoft.playwright.CLI install chromium
```

執行 E2E：

```bash
PLAYWRIGHT_BROWSERS_PATH=.playwright-browsers \
PLAYWRIGHT_SKIP_BROWSER_DOWNLOAD=1 \
mvn -Djacoco.skip=true -Dbrowser.e2e=true -Dtest=BrowserAuthE2EPlaywrightTest test
```

必要條件：
- Playwright 首次會下載瀏覽器到 `.playwright-browsers/`（`.gitignore` 已忽略）。
- 需可連線 `cdn.playwright.dev`（若公司網路限制需設定代理）。
- Linux 需具備 Chromium 相關動態函式庫（不同發行版套件名會不同）。
- Ubuntu 24.04 / Linux Mint 22 可用：

```bash
sudo apt-get update
sudo apt-get install -y libicu74 libvpx9
```

- 套件名不確定時可先查詢：

```bash
apt-cache search '^libicu|^libvpx'
```

### 前端建置與測試

瀏覽器使用的 `src/main/resources/static/js` 是生成成果；原始碼位於 `frontend/src`。Vue template 會在建置時預編譯，正式頁面只載入 runtime-only Vue，因此 CSP 不需要 `unsafe-eval`。

```bash
npm ci --ignore-scripts
npm run build
npm run check
```

`npm run check` 會依序執行 ESLint、Node 單元測試及生成檔同步檢查。修改 `frontend/src` 後必須先執行 `npm run build`，不可直接修改生成的靜態 JS。

### 條件式測試（MySQL Migration）

此測試會在指定 schema 套用所有 Flyway migration、執行 `validate`、確認重跑不會重複套用，並驗證訂單票券／配額外鍵、座位複合識別與 `V46` 轉換保護。也會用實際服務檢查併發儲存不會排出重疊場次、逾時付款保留鎖位、點數重算不覆蓋兌換。請使用 CI 或其他可拋棄的測試資料庫：

```bash
MYSQL_TEST_URL='jdbc:mysql://127.0.0.1:3306/cinema_ci?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=Asia/Taipei' \
MYSQL_TEST_USERNAME='cinema_ci' \
MYSQL_TEST_PASSWORD='your-test-password' \
mvn -B -Djacoco.skip=true -Dmysql.integration=true \
  -Dtest=MySqlMigrationIntegrationTest test
```

## 9. CI

GitHub Actions：`.github/workflows/ci.yml`

- 觸發：push / pull request 到 `main` 或 `master`
- `frontend` job：
  - Node 24 + `npm ci --ignore-scripts`
  - ESLint、Node 單元測試與 Vue 預編譯成果同步檢查
- `test` job：
  - migration immutability 檢查
  - `mvn -B clean test`
  - 測試數量基線檢查（總數至少 50）
- `browser-e2e` job（依賴 `test` 與 `frontend`）：
  - 編譯測試並建立 Playwright classpath
  - 安裝 Chromium（`install --with-deps chromium`）
  - 執行 `BrowserAuthE2EPlaywrightTest`
- `mysql-migration` job（依賴 `test`）：
  - 啟動隔離的 MySQL 8 service container
  - 從空 schema 套用並驗證全部 Flyway migration
  - 驗證票券／場次配額的訂單擁有者外鍵與連動刪除

## 10. Demo 資料重置

可使用腳本清空交易資料（保留帳號與角色）：

```bash
DB_URL='jdbc:mysql://localhost:3306/cinema?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=Asia/Taipei&useUnicode=true&characterEncoding=utf8' \
DB_USERNAME='' \
DB_PASSWORD='' \
CONFIRM_RESET=yes \
./scripts/reset-dev-demo-data.sh
```

注意：
- `reset-dev-demo-data.sh` 只允許 `localhost`／`127.0.0.1`，會使用 `DB_URL` 的 host、port 與資料庫名稱。
- 為避免誤刪，必須設定 `CONFIRM_RESET=yes`，且資料庫名稱包含 `prod`／`production` 時會拒絕執行。

## 11. 補充文件（已提交）

- 架構說明：`docs/architecture.md`
- 測試操作手冊：`TEST_README.md`
- Demo 劇本：`docs/demo-script.md`
- Flyway 規範：`docs/flyway-migration-rules.md`
- 真實環境驗證清單：`docs/production-validation-checklist.md`
- 部署與回滾 Runbook：`docs/deploy-rollback-runbook.md`
- 瀏覽器流程自動化：`docs/browser-e2e-automation.md`
- 壓力與併發測試計畫：`docs/load-concurrency-plan.md`
- 監控與告警：`docs/monitoring-and-alerting.md`
- 資料治理：`docs/data-governance.md`
- 圖片素材規範：`docs/image-assets-policy.md`
- 專案交接清單：`docs/handover-checklist.md`
- 功能完成度矩陣：`docs/feature-matrix.md`

## 12. 作品定位與已知限制

此專案定位為可展示完整業務流程與工程能力的「訂票系統作品（最小可行產品，Minimum Viable Product）」。

目前已完成：
- 會員/員工雙身份登入與授權
- 訂票、鎖位、付款（mock）、取消、通知、點數、後台管理
- 核心測試與 CI 驗證流程

目前刻意未納入（非缺陷、屬範圍界定）：
- 真實第三方金流串接（目前為 `mock`）
- Email 驗證與簡訊/電話 OTP 驗證（目前為站內流程）

若要進入正式商轉，建議下一步：
- 串接正式金流與退款對帳機制
- 補齊 Email/SMS OTP 與帳號風險控管
- 強化生產環境監控、告警、備援與資安政策
