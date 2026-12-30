# DirTome Android 客戶端（Kotlin + Jetpack Compose）

> 位於 [dirtome-app](../README.md) 跨平台客戶端倉庫的 Android 實作，對接獨立開放知識庫 [DirTome](https://github.com/jason87216/dirtome) 的 Android 規則包。

## 專案狀態

- **目前階段**：專案初始化骨架（尚未建立 Gradle 專案程式）
- **預計技術棧**：Kotlin + Jetpack Compose + SQLite（Room）
- **架構規劃、權限取捨與防膨脹邊界**：詳見 [PLAN.md](PLAN.md)

## 對接知識庫契約

將 `dirtome` 與 `dirtome-app` 並排於同層目錄時（相對於本目錄為 `../../dirtome`）：
- 跨語言介面契約：[CONTRACT.md](../../dirtome/CONTRACT.md)
- Android 跨語言測試案例集：[android-v1-cases.json](../../dirtome/tests/fixtures/android-v1-cases.json)
- 編譯規則包產物：`../../dirtome/dist/rules.android.<locale>.v1.json.gz`

## 開發與測試指令

> 待建立 Gradle 專案骨架後補上實際已驗證的 `./gradlew test` 與組建指令。
