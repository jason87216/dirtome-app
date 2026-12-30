# DirTome Linux 產品與架構方案（PLAN.md）

> 狀態：專案初始化（2026-12-30），技術棧待拍板。對齊 [DirTome 獨立知識庫](../../dirtome/CONTRACT.md) 與 [Windows 客戶端](../windows/PLAN.md) 的核心產品定位。

---

## 1. 核心定位：主角是「檔案與資料夾備註工具」，不是系統清理軟體

DirTome Linux 解決桌面與終端環境下，家目錄（`~`）、隱藏點資料夾（`~/.config`、`~/.cache`、`~/.local/share`）與工作目錄長期累積後「看不懂、忘記用途、不敢亂刪」的痛點。

### 四大支柱（依優先序）
1. **XDG 集中備註（核心主角）**：
   - 資料庫：`$XDG_DATA_HOME/dirtome/dirtome.db`（預設 `~/.local/share/dirtome/`）
   - 設定檔：`$XDG_CONFIG_HOME/dirtome/`（預設 `~/.config/dirtome/`）
   - 規則快取：`$XDG_CACHE_HOME/dirtome/`（預設 `~/.cache/dirtome/`）
   - **絕不在目標資料夾內寫入隱藏備註檔**；**個人備註（`user_notes`）與用途說明物理隔離**。
2. **離線載入 DirTome Linux 知識庫**：
   - 依 [CONTRACT.md](../../dirtome/CONTRACT.md) 實作 48 組事實真值表、逐條 Fail-Closed 解析、同層裁決（`🔴 > ⚪ > 🟡 > 🟢`）與最近紅燈 `subtree` 繼承。
   - **前置相依**：須先於 `../../dirtome` 補齊 `platform: linux` 的 Known Folders 變數（如 `{Home}`、`{XdgConfigHome}`、`{XdgDataHome}`、`{XdgCacheHome}`、`{XdgStateHome}`、`{Downloads}`、`{Desktop}`、`{Documents}`、`{Tmp}`）、`rules/linux/` 與 `tests/fixtures/linux-v1-cases.json`。
3. **未知項目按需問 AI（後續階段）**：
   - 延續免金鑰優先策略（預覽去識別化 Prompt → 複製貼回 / 管線整合本機 Ollama），BYOK 金鑰優先整合系統 Secret Service（`libsecret` / KWallet）。
4. **安全整理護欄**：
   - v0.1 聚焦唯讀瀏覽、備註、標籤、搜尋與用途解讀；後續若導入刪除功能，只允許依 **FreeDesktop.org Trash Specification** 移入回收筒，無法進回收筒一律中止，絕不靜默永久刪除或自動提權。

---

## 2. Linux 專屬安全紅線

1. **POSIX 路徑語意**：Linux 檔案系統預設區分大小寫，規則比對依 `CONTRACT.md` Linux 區段規範處理。
2. **連結與掛載點防護**：僅列第一層、不自動遞迴算大小、不穿透 Symlink（`lstat`）、不跨越檔案系統掛載邊界（避開 FUSE / SSHFS / NFS / SMB / rclone 重型 I/O）。
3. **硬保護根清單**：`/`、`/bin`、`/boot`、`/dev`、`/etc`、`/lib`、`/lib64`、`/proc`、`/root`、`/run`、`/sbin`、`/sys`、`/usr`、`/var` 與 `$HOME` 根目錄本身一律硬封鎖刪除。
4. **零自動提權**：遇 `EACCES` 依 Fail-Closed 回報 `CONDITION_UNREADABLE`，不呼叫 `sudo` / `pkexec`。

---

## 3. 待拍板決策：產品形態與技術棧候選

| 方案 | 適合情境 | 優點 | 取捨／風險 |
| :--- | :--- | :--- | :--- |
| **A. .NET 8 + Avalonia（＋共用 CLI）** | 想要與 `windows/` 一致的桌面 GUI 體驗 | 同在 `dirtome-app` 內可直接參考或抽離 `DirTome.Core` 共用邏輯，跨平台維護成本最低 | 打包體積較大（self-contained 約數十 MB），需維護桌面主題適配 |
| **B. Rust + GTK4（或 Iced）＋ CLI** | 重視原生 Linux 體驗、低記憶體與單一執行檔發佈 | 啟動快、無執行期依賴、`lstat`/XDG/Trash 控制精準 | 規則引擎需用 Rust 重寫並通過 `linux-v1-cases.json`，GTK4 跨發行版打包需額外維護 |
| **C. CLI + TUI 優先（Rust / Go / Python）** | 主要在終端機、SSH 遠端 Linux 或搭配 AI Agent 使用 | 開發快、零 GUI 相依、直接對應 `DirTome.Cli` 管線與 AI Agent 整合 | 缺乏圖形化檔案瀏覽體驗 |

---

## 4. 分階段里程碑

1. **Stage 0（目前）**：完成骨架與安全規則；拍板技術棧，並於 `../../dirtome` 補齊 `CONTRACT.md` Linux 變數、`rules/linux/` 首批規則與 `linux-v1-cases.json`。
2. **Stage 1（核心引擎與資料層）**：依 TDD 實作規則引擎（通過 `linux-v1-cases.json`）與 XDG SQLite 備註層（`items`、`user_notes`）。
3. **Stage 2（v0.1 唯讀備註版）**：常用熱區（`$HOME`、`~/.config`、`~/.local/share`、`~/.cache`、`~/Downloads`）、第一層瀏覽、備註／標籤、全文搜尋與 L1–L3 白話說明。
4. **Stage 3（v0.2 AI 補全、規則更新與安全回收筒）**：去識別化 Prompt / Ollama 管線、Ed25519 規則包更新、FreeDesktop Trash 安全移至回收筒。

---

## 5. 防膨脹邊界（刻意延後項目）

以下項目未經實際使用驗證前**不得提前實作**：
- 系統清理器、套件管理員快取清理、Docker/systemd 管理面板
- Root 權限全域掃描或自動修正權限
- 跨機同步伺服器（未來優先採本機資料庫匯出／匯入）
- 完整的雙欄檔案管理員（壓縮解壓、批次重命名腳本、遠端掛載管理器）
