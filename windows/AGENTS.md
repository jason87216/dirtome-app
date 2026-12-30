# DirTome Windows 客戶端專屬規則

> 本文件補充上層 [../AGENTS.md](../AGENTS.md) 的 Windows 平台專屬規範；所有共通安全底線與多代理協作規則以上層為準。

## 技術棧與對接契約
- **技術棧**：C# / .NET 8 (LTS) + WPF + SQLite + `DirTome.Cli`。
- **契約驗證**：必須嚴格遵守 [CONTRACT.md](../../dirtome/CONTRACT.md) 並通過 [windows-v1-cases.json](../../dirtome/tests/fixtures/windows-v1-cases.json)。
- **產品規格與防膨脹邊界**：詳見 [PLAN.md](PLAN.md)。

## Windows 專屬安全底線
- **資料隔離**：所有個人備註、快取與日誌統一存於 `%LOCALAPPDATA%\DirTome\`，API Key 存於 Windows Credential Manager，絕不往目標目錄寫入 `desktop.ini` 或隱藏檔。
- **連結與雲端防護**：不穿透 ReparsePoint（Symlink／Junction）、不開檔喚醒 OneDrive 僅限線上屬性（`FILE_ATTRIBUTE_RECALL_ON_DATA_ACCESS`）。
- **刪除紅線**：僅限 Win32 `IFileOperation` 移至資源回收筒（無法回收一律中止），極短系統根清單硬性封鎖，刪除前先提交 `operation_logs (status='started')`。

## 驗證指令

```powershell
# 執行於 dirtome-app/windows/
dotnet build DirTome.sln -c Release --no-incremental
dotnet test DirTome.sln -c Release --no-build
```
