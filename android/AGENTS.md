# DirTome Android 客戶端專屬規則

> 本文件補充上層 [../AGENTS.md](../AGENTS.md) 的 Android 平台專屬規範；所有共通安全底線與多代理協作規則以上層為準。

## 技術棧與模組邊界
- **語言與介面**：Kotlin + Jetpack Compose + SQLite（Room）。
- **契約驗證**：必須嚴格遵守 [CONTRACT.md](../../dirtome/CONTRACT.md) 並通過 [android-v1-cases.json](../../dirtome/tests/fixtures/android-v1-cases.json)。
- **純 Kotlin 核心模組優先**：規則包載入、48 組真值表、Android 路徑比對（`{InternalStorage}` 解析與 `Locale.ROOT` 大小寫正規化）與資料模型獨立於純 Kotlin/JVM 模組（`:core`），無需模擬器即可在命令列跑完跨語言契約測試。

## Android 專屬安全底線
- **零憑證與簽章金鑰入庫**：嚴禁提交 `*.jks`、`*.keystore`、`keystore.properties`、`local.properties`、`google-services.json` 或本機 `*.db`。
- **不污染共享儲存空間**：所有備註、快取與日誌集中存於 App 專屬內部儲存空間，絕不往 `/storage/emulated/0` 寫入隱藏備註檔。
- **權限與連結邊界**：遵守最小權限與 Scoped Storage 邊界，不自動重型遞迴掃描、不穿透 Symlink。
- **硬保護根清單**：`/`、`/system`、`/data`、`{InternalStorage}` 及其祖先目錄（如 `/storage`、`/storage/emulated`）一律硬性封鎖破壞操作。
- **v0.1 嚴格唯讀**：因 Android 缺乏跨廠商一致的系統資源回收筒，未設計安全可復原機制前，禁止提供直接永久刪除功能。
