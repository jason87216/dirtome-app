# DirTome Linux 客戶端專屬規則

> 本文件補充上層 [../AGENTS.md](../AGENTS.md) 的 Linux 平台專屬規範；所有共通安全底線與多代理協作規則以上層為準。

## 技術棧與對接契約
- **技術棧**：待定（於 [PLAN.md](PLAN.md) 拍板後補寫於本節）。
- **契約驗證**：必須嚴格遵守 [CONTRACT.md](../../dirtome/CONTRACT.md)，並待 `../../dirtome` 補齊 `rules/linux/` 與 `tests/fixtures/linux-v1-cases.json` 後通過全部跨語言契約測試。

## Linux 專屬安全底線
- **XDG 目錄集中存儲**：所有備註、設定與快取一律存於 XDG 專屬目錄（`$XDG_DATA_HOME/dirtome/`、`$XDG_CONFIG_HOME/dirtome/`、`$XDG_CACHE_HOME/dirtome/`），絕不往目標目錄寫入隱藏檔。
- **POSIX 與掛載點防護**：保留 Linux 路徑區分大小寫語意；不穿透 Symlink（`lstat` 檢查）、不跨越 Mount Point 邊界，避免觸發 FUSE / SSHFS / NFS / rclone 遠端掛載的重型讀取。
- **硬保護根清單**：`/`、`/bin`、`/boot`、`/dev`、`/etc`、`/lib`、`/lib64`、`/proc`、`/root`、`/run`、`/sbin`、`/sys`、`/usr`、`/var` 及 `$HOME` 根目錄本身一律硬性封鎖刪除。
- **回收筒與零提權底線**：若後續實作刪除功能，必須嚴格遵守 FreeDesktop.org Trash Specification；無法安全移入回收筒一律中止，**嚴禁靜默 `rm -rf` / `unlink`**，且絕不自動呼叫 `sudo` 或 `pkexec` 提權。
