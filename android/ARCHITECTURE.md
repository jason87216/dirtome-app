# Android 架構設計

## 依賴方向

- `:app` 使用 Kotlin、Jetpack Compose Material 3、ViewModel 和 Room。畫面送出使用者意圖，ViewModel 持有狀態與取消工作，儲存、資料庫、金鑰及 HTTP 實作留在此模組。
- `:core` 為純 Kotlin/JVM，不依賴 Android。接收已驗證的路徑、項目屬性與規則事實，輸出匹配結果、原因及操作許可。去識別與批次回覆核對也在此測試。只建立這兩個模組。
- 瀏覽由 StorageProvider 列出一層、回報身份與可用操作。一般路徑、SAF URI、Shizuku 分開處理。提供者支援、使用者授權、操作開關和核心防護須全部通過。無法可靠由 URI 對應真實位置時不猜測。

## 規則資料流

依 [CONTRACT.md](../../dirtome/CONTRACT.md) 載入內建 rules.android.<locale>.v1.json.gz，限制解壓大小、逐條 fail-closed，依裝置解析 {InternalStorage}，用 Locale.ROOT 正規化。燈號涵蓋 48 組真值表、同層紅白黃綠裁決及最近紅燈 subtree 繼承。以 [共用案例](../../dirtome/tests/fixtures/android-v1-cases.json) 為準，不複製分叉測資。

自動檢查更新，使用者決定安裝。按 v1 發布契約驗證 Ed25519 簽章、版本、摘要與內容後才原子切換。驗證失敗保留上次可用版本，無快取時回到內建包。別名包獨立選用，缺少語系時保留原名，不生成假別名。

## 本機資料與復原

- 項目具獨立 ID。位置記錄來源、儲存區、路徑或文件識別。比對規則使用的折疊大小寫路徑不可當作唯一檔案身分。僅系統本機文件提供者的 primary URI 與同一主儲存路徑共用識別。開發版目前以來源及路徑作主鍵，手動重綁會更新關聯資料，尚無獨立永久 ID。
- user_notes 保存純文字和簡單標籤。ai_records 保存最後有效回答。收藏、置頂、最近瀏覽、可重建索引、回收與操作日誌分開管理。規則更新與 AI 寫入不得改動備註。
- 同來源同儲存區內搬移先記日誌，檔案成功後交易更新位置及子項。撤權、儲存區離線、項目失聯分別處理，原路徑疑似重用時提示核對。
- 手動匯出版本化 JSON，定期備份須先指定位置。備份為明文，提示保密，排除金鑰與暫存。Windows 匯入先指定根映射，檢查越界、重名與衝突，預覽後才寫入。首版不做自動跨裝置同步。

## 發行差異

以 Gradle product flavors 區分 github 和未來的 play，維持共用邏輯。GitHub 提供 Shizuku 選配與版本頁連結。Play 的依賴及 manifest 排除 Shizuku、Root 和外部更新，走 Play 更新。所有檔案權限須另行申報核准，未獲准只提供 SAF。發行前檢查合併後的 manifest 與封裝內容。簽章資料不入庫。
