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
- **預設禁止刪除**：受限目錄修改、刪除、永久刪除均須獨立選擇開啟。永久刪除同時需要刪除總開關、永久開關與明確二次確認。無法回收時不得自動改用永久刪除。
- **高風險鎖定**：禁止破壞硬保護根、直接與繼承紅燈。整夾操作不得繞過子項保護，身分或安全性無法確認時拒絕。AI 和進階權限都不得解除。詳見 [儲存規格](docs/STORAGE.md)。
- **測試環境**：公司電腦不以 USB 或無線偵錯連手機。真機驗收另在個人環境進行。
