package org.dirtome.app;

// 唯讀：只能列出一層名稱。不得加入寫入、刪除、開啟內容或執行指令的方法。
interface IShizukuDirService {
    // 只接受呼叫者自己的 Android/data、Android/obb 與其下層。
    // 每筆是 "D:" 或 "F:" 加上名稱；最後一筆是 "T:" 代表清單不完整。
    List<String> listDirectory(String path) = 1;

    // Shizuku 保留給停止服務的固定編號。
    void destroy() = 16777114;
}
