# DirTome Android 產品與架構方案（PLAN.md）

> 狀態：專案初始化（2026-12-30）。對齊 [DirTome 獨立知識庫](../../dirtome/CONTRACT.md) 的 Android 規則包契約與 [Windows 客戶端](../windows/PLAN.md) 的核心產品定位。

---

## 1. 核心定位：主角是「檔案與資料夾備註工具」，不是手機清理軟體

DirTome Android 解決共享儲存空間（`/storage/emulated/0`）裡各種英文資料夾、聊天軟體下載夾與個人檔案長期累積後「看不懂、忘記裡面放什麼」的痛點。

### 四大支柱（依優先序）
1. **專屬空間集中備註（核心主角）**：
   - 所有個人備註、標籤與 AI 解釋紀錄集中存於 App 專屬內部儲存空間（SQLite / Room），**絕不往共享儲存空間的目標資料夾寫入任何隱藏檔**。
   - 支援資料夾與單一檔案的個人備註、膠囊標籤與全文搜尋。
   - **個人備註（`user_notes`）與用途說明（知識庫／AI）物理隔離**，規則更新或 AI 說明絕不覆寫個人備註。
2. **離線載入 DirTome Android 知識庫**：
   - 讀取 `dirtome` 編譯出的 `rules.android.<locale>.v1.json.gz`（與選配的中文顯示別名包 `aliases.<locale>.v1.json.gz`）。
   - 依 [CONTRACT.md](../../dirtome/CONTRACT.md) 實作 48 組事實真值表、逐條 Fail-Closed 解析、同層裁決（`🔴 > ⚪ > 🟡 > 🟢`）、最近紅燈 `subtree` 繼承與 `{InternalStorage}` 變數正規化。
3. **未知項目按需問 AI（後續階段）**：
   - 延續免金鑰優先策略：先提供「預覽去識別化 Prompt → 一鍵複製貼回」，後續再評估 BYOK（採 Android Keystore 加密保存金鑰）或連線自架端點。
4. **保守安全護欄**：
   - **v0.1 嚴格唯讀**：Android 缺乏跨廠商一致的資源回收筒行為，首版聚焦在瀏覽、備註、標籤、搜尋與用途解讀，不提供刪除按鈕。

---

## 2. Android 專屬安全與平台邊界（開工前拍板）

1. **儲存空間存取模式**：
   - **選項 A：SAF（Storage Access Framework，`ACTION_OPEN_DOCUMENT_TREE`）**——上架 Google Play 門檻最低、權限最小化，但無法直接授權部分系統根路徑，且 `DocumentFile` URI 需對應回正規化路徑以命中 `rules/android/`。
   - **選項 B：`MANAGE_EXTERNAL_STORAGE`（GitHub Releases APK / 側載友善）**——可直接瀏覽 `/storage/emulated/0` 並與 `{InternalStorage}` 契約無縫對齊，但上架 Google Play 審核極嚴。
   - **建議**：抽離 `StorageProvider` 介面，讓 `:core` 規則引擎與底層檔案列舉完全解耦。
2. **硬保護根清單（依 `CONTRACT.md`）**：
   - `/`、`/system`、`/data`、`{InternalStorage}`（通常為 `/storage/emulated/0`）及其祖先目錄（如 `/storage`、`/storage/emulated`）。
3. **大小寫正規化**：
   - 依 `CONTRACT.md`，Android 共享儲存空間契約比對採不分大小寫比對（Kotlin 使用 `lowercase(Locale.ROOT)`）。
4. **效能與連結保護**：
   - 進入目錄僅列舉第一層、不自動遞迴算大小、不穿透 Symlink。

---

## 3. 建議模組劃分

- **語言與 UI**：Kotlin + Jetpack Compose（Material 3）。
- **雙模組設計**（建立 Gradle 專案時採用）：
  - `:core`（純 Kotlin/JVM 模組，不依賴 Android SDK）：規則包 `.json.gz` 讀取與限量解壓、逐條 Fail-Closed 反序列化、48 組真值表、匹配器與 `{InternalStorage}` 正規化，直接在 JVM 上通過 `../../dirtome/tests/fixtures/android-v1-cases.json`。
  - `:app`（Android 應用模組）：Room / SQLite 備註與標籤資料層、儲存空間列舉實作、Compose UI。

---

## 4. 分階段里程碑

1. **Stage 0（目前）**：完成專案骨架與安全規則；拍板儲存空間存取路線（SAF vs `MANAGE_EXTERNAL_STORAGE`）與最低支援 API Level（建議 API 26+ 或 29+）。
2. **Stage 1（`:core` 契約引擎）**：依 TDD 建立純 Kotlin 規則引擎，通過 `android-v1-cases.json` 全部案例。
3. **Stage 2（v0.1 唯讀備註版）**：常用熱區（`Download`、`DCIM`、`Pictures`、`Documents`、主目錄）、第一層瀏覽、備註／標籤、全文搜尋、離線知識庫 L1–L3 卡片。
4. **Stage 3（v0.2 規則更新與 AI 補全）**：單軌道 `v1` 規則包線上更新（Ed25519 `.sig` 驗簽）與去識別化 Prompt 複製／貼回至獨立 `ai_records`。

---

## 5. 防膨脹邊界（刻意延後項目）

以下項目未經實際使用驗證前**不得提前實作**：
- Root 權限瀏覽或修改 `/data`、`/system`
- 任何形式的系統垃圾掃描、一鍵清理、背景自動常駐掃描服務
- 跨裝置雲端同步伺服器（未來優先採本機匯出／匯入加密備份檔）
- 內建媒體播放器、壓縮檔管理、FTP/SMB 網路檔案總管
