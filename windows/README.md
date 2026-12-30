# DirTome Windows 客戶端（WPF 桌面版 ＋ CLI）

> 位於 [dirtome-app](../README.md) 跨平台客戶端倉庫的 Windows 實作（C# / .NET 8 + WPF + SQLite + `DirTome.Cli`，MIT）。

## 目前階段（v0.2.7）

整體定位與防膨脹邊界詳見 [PLAN.md](PLAN.md)：

- **備註與瀏覽**：個人備註、標籤、跨目錄搜尋、失聯備註重綁；檔案總管常用操作（上一頁／下一頁、篩選、右鍵選單、安全的重新命名與新增資料夾）、捷徑與影音檔辨識。
- **多語介面**：繁體中文、简体中文、English 即時切換；中文介面可選用中文別名顯示（趣味模式），支援獨立的中文別名包。
- **AI 說明（選用）**：三個解釋層級與批次整理；可免金鑰複製貼回、本機 AI 助理、OpenAI 相容的自備金鑰或本機 Ollama。AI 說明與個人備註分開保存。
- **安全整理**：刪除只會移到資源回收筒，無法回收就中止，系統根目錄一律封鎖。
- **底層**：C# 規則引擎（依跨語言契約測試驗證）、SQLite 本機資料庫、Windows Credential Manager 保存金鑰、純 C# Ed25519 規則包驗簽更新。

## 本機開發與測試

將 [dirtome](https://github.com/jason87216/dirtome) 與 `dirtome-app` 並排置於同層目錄（即相對於本目錄為 `../../dirtome`）並先編譯規則包，即可在本目錄（`windows/`）執行完整建置、測試與啟動：

```powershell
dotnet build DirTome.sln -c Release
dotnet test DirTome.sln -c Release --no-build
dotnet run --project src/DirTome.App/DirTome.App.csproj
```

## 命令列工具與 AI Agent 整合（`DirTome.Cli`）

`dirtome` 讓腳本與 AI Agent 查詢資料夾用途、個人備註與標籤，並存回 AI 說明。它與桌面版共用同一份資料庫與安全機制，沒有刪除或搬移檔案的指令。

```powershell
dotnet build src/DirTome.Cli -c Release
Set-Alias dirtome "$PWD\src\DirTome.Cli\bin\Release\net8.0\dirtome.exe"

dirtome hotspots --pretty                       # 常用資料夾、規則包狀態、標籤統計
dirtome inspect "$HOME\Downloads" --limit 20    # 資料夾本身與第一層；--self 只看本身
dirtome search "報價" --tag 工作                # 搜尋備註與標籤；--missing 列出失聯備註
dirtome note set "D:\demo" --text "測試專案" --tags "工作,暫存"
dirtome ai-record save "D:\demo" --text "這是……" --provider "Codex"
dirtome prompt "D:\demo" | ollama run qwen2.5:7b   # 去識別化提問
```

- 預設輸出單行 UTF-8 JSON，沒有值的欄位會省略；加 `--pretty` 可縮排。完整說明見 `dirtome --help`。
- `--db`、`--rules` 可指定其他資料庫與規則包。Release 版不會自動尋找相鄰的 `dirtome`，請用 `--rules`，或把規則包放到 `%LOCALAPPDATA%\DirTome\rules\`。
- .NET 若裝在使用者目錄，請先設定 `DOTNET_ROOT`，或改用 `dotnet <路徑>\dirtome.dll`。
- PowerShell 5.1 用管線傳中文前，先執行 `$OutputEncoding = [Text.UTF8Encoding]::new($false)`。

AI Agent 可直接載入 [skills/dirtome/SKILL.md](skills/dirtome/SKILL.md)。

## 目錄結構

```text
windows/
├── AGENTS.md                    # Windows 專屬規則
├── PLAN.md                      # Windows 產品定位、核心規格、安全紅線與防膨脹邊界
├── DirTome.sln                  # .NET 8 解決方案
├── installer/                   # Inno Setup 三語 Windows 安裝腳本
├── skills/dirtome/SKILL.md      # 給 AI Agent 載入的 CLI 使用技能
├── src/
│   ├── DirTome.Core/            # 規則引擎、SQLite 備註與 AI 紀錄、設定與憑證管理
│   ├── DirTome.Cli/             # 命令列工具（dirtome）
│   └── DirTome.App/             # WPF 桌面介面、ViewModels 與三語文案資源
└── tests/
    └── DirTome.Core.Tests/      # 跨語言契約測試、SQLite 隔離、AI 隱私與 CLI 測試
```
