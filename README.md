# DirTome-App（跨平台檔案與資料夾備註工具）

[![CI (Windows)](https://github.com/jason87216/dirtome-app/actions/workflows/ci.yml/badge.svg)](https://github.com/jason87216/dirtome-app/actions/workflows/ci.yml)

> **專屬空間集中管理的跨平台檔案與資料夾備註軟體**：幫你在 Windows、Android 與 Linux 上整理亂七八糟的資料夾與檔案——寫下完全獨立的個人備註、下標籤、快速搜尋；同時離線載入獨立開放知識庫 [DirTome](https://github.com/jason87216/dirtome) 自動翻譯常見軟體與系統資料夾，看不懂的項目按需交給 AI 補全。

## 平台客戶端總覽

| 平台 | 目錄 | 技術棧 | 目前狀態 | 專屬文件 |
| :--- | :--- | :--- | :--- | :--- |
| **Windows** | `windows/` | C# / .NET 8 (LTS) + WPF + CLI + SQLite | **v0.2.7**（已發佈安裝檔、免安裝版與 CLI） | [README](windows/README.md) · [PLAN](windows/PLAN.md) |
| **Android** | `android/` | Kotlin + Jetpack Compose + SQLite（Room） | [**v0.0.12-dev 測試版 APK**][android-apk] · [互動原型](android/prototype/index.html) | [README](android/README.md) · [PLAN](android/PLAN.md) |
| **Linux** | `linux/` | 待定（於 `PLAN.md` 拍板） | 規劃與專案骨架初始化 | [README](linux/README.md) · [PLAN](linux/PLAN.md) |

## 下載與安裝

- 前往 [**GitHub Releases 頁面**](https://github.com/jason87216/dirtome-app/releases) 依作業系統挑選對應版本下載（各平台採獨立發佈與檔案前綴，請不要點右上角綠色 `Code → Download ZIP`）。
- **Windows 10 / 11（64 位元）**：
  - [下載安裝版（推薦）](https://github.com/jason87216/dirtome-app/releases/download/v0.2.7/DirTome-Setup-win-x64.exe)，免系統管理員權限，解除安裝保留個人備註。
  - [下載免安裝版 ZIP](https://github.com/jason87216/dirtome-app/releases/download/v0.2.7/DirTome-Portable-win-x64.zip)，解壓後執行 `DirTome.exe`。
  - 完整使用、CLI 指令與安全說明見 [windows/README.md](windows/README.md)。
- **Android 11 以上**
  - [**下載 Android 測試版 APK（v0.0.12-dev）**][android-apk]，下載後在手機上開啟檔案，依畫面指示安裝。
  - 此版本使用測試簽章，尚未完成真機驗收。日後換成正式版可能需要解除安裝，屆時會清除本機備註。請先使用測試資料。
- **Linux** 仍在規劃中。

[android-apk]: https://github.com/jason87216/dirtome-app/releases/download/android-v0.0.12-dev/DirTome-Android-0.0.12-dev.apk

## 與獨立資料夾知識庫的分工（雙倉架構）

- **本倉庫（`dirtome-app`，MIT 授權）**：三端客戶端 Monorepo，各平台程式碼、依賴、CI 與發佈流程於各自子目錄完全隔離。
- **獨立資料夾知識庫（[DirTome](https://github.com/jason87216/dirtome)，規則 CC BY 4.0 / 工具 MIT）**：不綁定單一軟體的開放資料夾百科資料庫，編譯成 `.json.gz` 規則包與中文顯示別名包供本軟體或其他第三方工具讀取。
  - 唯一跨專案介面契約：[CONTRACT.md](https://github.com/jason87216/dirtome/blob/main/CONTRACT.md)
  - 跨語言共用測試案例集：`tests/fixtures/windows-v1-cases.json`、`tests/fixtures/android-v1-cases.json`（Linux 案例集待補）

## 本機開發（相鄰目錄結構）

將 [dirtome](https://github.com/jason87216/dirtome) 與本倉庫並排置於同一層目錄（`../dirtome` 與 `dirtome-app/`）：

```powershell
# Windows 客戶端建置與完整測試
cd windows
dotnet build DirTome.sln -c Release
dotnet test DirTome.sln -c Release --no-build
dotnet run --project src/DirTome.App/DirTome.App.csproj
```

## 倉庫結構

```text
dirtome-app/
├── AGENTS.md                # 全平台共用開發、安全與多代理協作規則
├── CLAUDE.md                # 引用 AGENTS.md
├── LICENSE                  # MIT 授權
├── README.md                # 跨平台入口與下載說明
├── .github/workflows/       # 各平台隔離的 CI 與 Release 工作流程
├── log/                     # 倉庫每週技術日誌
├── windows/                 # Windows 桌面端（WPF + CLI + Inno Setup + 測試）
├── android/                 # Android 客戶端（Kotlin + Jetpack Compose）
└── linux/                   # Linux 客戶端（技術棧待定）
```
