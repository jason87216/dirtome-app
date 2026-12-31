# DirTome Android

面向 Android 11 以上的檔案與資料夾備註工具。目前版本為 **0.0.5-dev**，尚未完成 v0.0.5 的真機驗收。

## 原生版快速開始

1. 兩個倉庫並排，先在 dirtome 依其說明安裝 Python 依賴，執行 `python -m validator build --revision 1` 產生規則包。測試直接使用該倉庫的 Android fixture。
2. 準備 JDK 21、Android SDK Platform 36、Build Tools 35.0.0，設定 ANDROID_HOME。從本目錄執行以下指令，Windows 使用 `.\gradlew.bat` 取代 `bash gradlew`。
3. 開發版 APK 位於 `app/build/outputs/apk/debug/app-debug.apk`。使用 debug 簽章，不適用正式發佈。使用測試資料，重裝前留意清除 App 資料會失去備註。

```sh
bash gradlew :core:test :app:testDebugUnitTest :app:assembleDebug :app:lintDebug
unzip -p app/build/outputs/apk/debug/app-debug.apk assets/android-rules.pack | cmp - ../../dirtome/dist/rules.android.zh-TW.v1.json.gz
```

## 試用範圍

- 首頁選擇本機資料夾或完整瀏覽。資料夾圖示開啟備註，點名稱進入下一層。預設顯示介紹並隱藏備註。分類與搜尋涵蓋目前目錄、已保存資料及最近索引的最多 5,000 項。設定可清除索引。
- 已有備註的項目若被其他 App 改名，可從新位置的詳細資料選擇舊紀錄，預覽子項後更新。這不移動實際檔案。相同路徑重用為同一類型時仍可能誤認，操作前請核對。
- 首頁星光或「設定 → AI 設定 → 新增 AI 服務」可填 HTTPS 相容網址、模型與金鑰。沒金鑰也能複製或分享問題並貼回。原生版會真的送出使用者確認的提問，勿輸入不必要的私人資料。智慧找檔仍為原型功能。
- 刪除預設關閉。僅在完整瀏覽下支援可核對身分的單一系統媒體，由系統再次確認。永久刪除還需額外開關及二次確認。請先用可丟棄的測試照片確認裝置支援回收和還原。無法回收不會自動切換成永久刪除。
- 尚未提供 Shizuku、一般檔案與資料夾的回收區、新增、複製、改名、搬移、備份或跨平台匯入。詳見 [里程碑](ROADMAP.md)。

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
