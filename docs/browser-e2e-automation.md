# 瀏覽器流程自動化

本專案目前有兩層：

1. Spring Boot Web 層整合測試（快速基線）
2. Playwright 真瀏覽器 E2E（登入/登出、深連結與付款重試）

## 1) Web 層整合測試（快速基線）

- `MemberOrderWebE2EIntegrationTest`
  - 訂票 -> 付款 -> 取消 -> 釋位
  - 開演前 30 分鐘內取消限制
- `SecurityAccessIntegrationTest`
  - 會員/員工權限隔離
  - 未登入導向與 API 存取拒絕
- `HomeUiContractTest`
  - 首頁 Hero/Carousel、共用 Thymeleaf fragment 與座位無障礙 UI 合約
- `MemberOrderE2EIntegrationTest`
  - 付款閘道執行時無資料庫交易
  - 閘道例外寫入 `UNKNOWN` 並阻擋重試
  - 正在付款的訂單不會被逾期排程釋位

執行方式：

```bash
mvn -Dtest=MemberOrderWebE2EIntegrationTest,SecurityAccessIntegrationTest,HomeUiContractTest test
```

## 2) Playwright 真瀏覽器 E2E

- `BrowserAuthE2EPlaywrightTest`
  - 會員登入/登出
  - 員工登入/登出
  - 匿名使用者直接開啟 `movies/checkout/orders` 深連結導回首頁
  - 匿名使用者選位後登入，返回原結帳頁且座位草稿仍存在
  - 付款失敗後離開結帳頁，再由訂單列表回到原訂單付款；資料庫只有一筆訂單與兩次付款嘗試
  - 手機座位圖只在自身容器捲動，帳號列不遮住內容
  - 會員通知徽章在標記已讀後由 2 -> 1 -> 0
  - 已售座位 disabled，座位 `aria-label` / `aria-pressed` 隨選取更新
  - 輪播按下暫停後不再自動換頁，手機首屏可看到電影清單

執行方式：

先一次性安裝 Chromium：

```bash
PLAYWRIGHT_BROWSERS_PATH=.playwright-browsers \
mvn -B -DskipTests test-compile dependency:build-classpath -Dmdep.outputFile=target/test.classpath

CP="target/test-classes:target/classes:$(cat target/test.classpath)"
PLAYWRIGHT_BROWSERS_PATH=.playwright-browsers \
java -cp "$CP" com.microsoft.playwright.CLI install chromium
```

再執行測試（避免測試期下載瀏覽器）：

```bash
PLAYWRIGHT_BROWSERS_PATH=.playwright-browsers \
PLAYWRIGHT_SKIP_BROWSER_DOWNLOAD=1 \
mvn -Djacoco.skip=true -Dbrowser.e2e=true -Dtest=BrowserAuthE2EPlaywrightTest test
```

Linux 若出現缺少函式庫警告（如 `libicudata.so.74`、`libvpx.so.9`）可安裝：

```bash
sudo apt-get update
sudo apt-get install -y libicu74 libvpx9
```

若發行版版本不同，先用 `apt-cache policy libicu* libvpx*` 查可用套件名稱。

## 後續擴充（可選）

可在 `BrowserAuthE2EPlaywrightTest` 基礎上增加正式金流 sandbox、退款對帳與多分頁付款競態；目前 CI 已有獨立 `browser-e2e` job。
