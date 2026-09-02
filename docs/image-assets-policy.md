# 圖片素材使用規範

## 目前策略

1. 影廳卡片 `poster_url` 與首頁輪播 `carousel_image_url` 分離。
2. 電影圖片使用 WebP：直式海報上限 `640x960`，輪播圖片寬度上限 `1440px` 並保留原始比例。
3. 圖片對應集中管理在：
   - `src/main/resources/db/migration/R__movie_catalog_assets.sql`
4. 不可在新 `V*.sql` 直接改圖片 URL（CI 會擋）。

## 風險提醒

- 若作品公開展示或商用，需確認圖片來源授權與著作權條款。
- 建議逐步替換為：
  1. 官方授權素材
  2. 自製素材
  3. 可商用授權圖庫素材

## 維護流程

1. 修改 `R__movie_catalog_assets.sql`
2. 同步更新 `MovieService` fallback 路徑
3. 啟動應用讓 Flyway 套用 repeatable migration
4. 驗證全部圖片回應 `200`，並檢查桌面與手機首頁
5. 確認沒有舊路徑引用後才刪除被取代的圖片
