# DirTome Android

面向 Android 11 以上的檔案與資料夾備註工具。目前開發版為 **0.0.16-dev**，GitHub 預覽版為 **0.0.16-dev**，尚待真機驗收。

## 原生版快速開始

1. 兩個倉庫並排，先在 dirtome 依其說明安裝 Python 依賴，執行 `python -m validator build --revision 1` 產生規則包。測試直接使用該倉庫的 Android fixture。
2. 準備 JDK 21、Android SDK Platform 36、Build Tools 35.0.0，設定 ANDROID_HOME。從本目錄執行以下指令，Windows 使用 `.\gradlew.bat` 取代 `bash gradlew`。
3. 開發版 APK 位於 `app/build/outputs/apk/debug/app-debug.apk`；開啟 R8 瘦身的測試預覽 APK 可用 `:app:assembleRelease` 產出於 `app/build/outputs/apk/release/app-release.apk`。兩者目前皆沿用同一把 debug 簽章（方便覆蓋安裝測試），不適用正式發佈。使用測試資料，重裝前留意清除 App 資料會失去備註。

```sh
bash gradlew :core:test :app:testDebugUnitTest :app:assembleDebug :app:lintDebug
unzip -p app/build/outputs/apk/debug/app-debug.apk assets/android-rules.pack | cmp - ../../dirtome/dist/rules.android.zh-TW.v1.json.gz
```

## 試用範圍

- 首頁選擇本機資料夾或完整瀏覽。資料夾圖示開啟備註，點名稱進入下一層。預設顯示介紹並隱藏備註。下載直達手機下載資料夾。完整存取下進入分類、搜尋或助理才查詢主要儲存空間的系統索引。另保留最多 5,000 項瀏覽索引與 30 筆最近開啟項目，設定可清除。
- 點檔案名稱交給外部 App 唯讀開啟，限可由系統索引或持久授權解析的檔案。可關閉縮圖。點路徑回到先前的層級。批次頁勾兩項可選取整段。
- 首次導覽支援本機離線語音，啟用觸控瀏覽時交由系統朗讀。設定可選標準或友善模式、繁中、簡中及英文介面，以及獨立的繁簡別名。離線規則介紹與部分服務錯誤仍為繁中。
- 已有備註的項目若被其他 App 改名，可從新位置的詳細資料選擇舊紀錄，預覽子項後更新。這不移動實際檔案。相同路徑重用為同一類型時仍可能誤認，操作前請核對。
- 首頁星光或「設定 → AI 設定 → 新增 AI 服務」可填 HTTPS 相容網址、模型與金鑰。沒金鑰也能複製或分享問題並貼回。原生版會真的送出使用者確認的提問，勿輸入不必要的私人資料。助理可用 App、類型與關鍵字在本機找檔。App 標籤依系統提供的來源或常見目錄推測，可能缺少或不準確。編輯提問不會自動改變本機篩選。
- 大量項目可從匯出預覽將所有批次存成一個 UTF-8 TXT，會保留編輯。可直接存到下載資料夾、分享完整 TXT 附件，或另選位置儲存。交給外部 AI 前請檢查內容。保留這次匯出頁，再用「讀取 AI 回答檔」一次核對各批編號。回答檔限 UTF-8、16 MiB，每行一項。
- 批次匯出只含編號、遮罩名稱及提示詞，主按鈕「匯出完整清單」會展開所有可讀且允許的子項，不設固定層數或總筆數上限。每 120 項自動分一批，沒有列入的部分會在畫面說明。貼回後逐項核對新舊介紹，手動勾選保存。程序終止後需重新匯出。
- 設定支援手動 JSON 備份與還原。明文檔包含路徑、備註、標籤、收藏與 AI 介紹，不含金鑰。限 8 MiB。還原依原路徑配對，略過已有紀錄的項目。
- 刪除預設關閉。僅在完整瀏覽下支援可核對身分的單一系統媒體，由系統再次確認。永久刪除還需額外開關及二次確認。請先用可丟棄的測試照片確認裝置支援回收和還原。無法回收不會自動切換成永久刪除。
- Shizuku 只用於唯讀列出 `Android/data` 與 `Android/obb`，尚未經真機驗證。沒有 Shizuku 時，會改以可確認的資料夾加上已安裝使用者 App 列出並帶出 App 名稱；需要「查詢所有套件」權限，清單只留在本機。
- 尚未提供一般檔案與資料夾的回收區、新增、複製、改名、搬移、定期備份或跨平台匯入。詳見 [里程碑](ROADMAP.md)。

## 體驗原型

下載後用瀏覽器開啟 [prototype/index.html](prototype/index.html)，不用安裝套件或啟動伺服器。

1. 點主畫面的 DCIM 圖示編輯備註。點 DCIM 名稱可進入資料夾。
2. 從右上設定開啟列表備註與趣味別名，再返回首頁。
3. 搜尋剛才寫下的文字，或從側欄查看收藏與備註。
4. 星光按鈕預覽 v0.2 智慧搜尋。此頁只做範例關鍵字比對。

範例資料只留在記憶體，重新整理即重設。不讀裝置檔案、不連線、不實際計算燈號。儲存權限、刪除、真實 AI 與正式版完整設定尚未實作。

## 開發文件

- [規範](AGENTS.md)、[產品決策](PLAN.md)、[架構](ARCHITECTURE.md)、[里程碑](ROADMAP.md)
- [介面](docs/UI.md)、[儲存與操作](docs/STORAGE.md)、[AI 與隱私](docs/AI.md)、[測試與驗收](docs/TESTING.md)
- 相鄰知識庫提供 [契約](../../dirtome/CONTRACT.md)、[Android 測試集](../../dirtome/tests/fixtures/android-v1-cases.json) 和 dist/rules.android.<locale>.v1.json.gz。兩倉庫應並排放置，由 JVM 測試直接讀取。
