namespace DirTome.Core.Localization;

/// <summary>
/// Display-only Chinese aliases for common folder and file names. Never touches the disk;
/// callers keep using the real name and path for every operation.
/// </summary>
public static class ChineseDisplayNameMapper
{
    private static readonly object Sync = new();
    private static AliasBundleLoadResult? _zhTwPack;
    private static AliasBundleLoadResult? _zhCnPack;

    public static void SetAliasPacks(AliasBundleLoadResult? zhTw, AliasBundleLoadResult? zhCn)
    {
        lock (Sync)
        {
            _zhTwPack = zhTw is { IsLoaded: true } ? zhTw : null;
            _zhCnPack = zhCn is { IsLoaded: true } ? zhCn : null;
        }
    }

    public static void ResetAliasPacks() => SetAliasPacks(null, null);

    public static (AliasBundleLoadResult ZhTw, AliasBundleLoadResult ZhCn) ReloadDefaultAliasPacks(
        IReadOnlyList<string>? extraSearchDirectories = null)
    {
        var loaded = AliasBundleLoader.LoadAllDefaults(extraSearchDirectories);
        SetAliasPacks(loaded.ZhTw, loaded.ZhCn);
        return loaded;
    }

    public static AliasBundleLoadResult? GetActiveAliasPack(string? locale = null)
    {
        var active = locale ?? AppLocale.Current;
        if (active == AppLocale.En) return null;
        lock (Sync)
        {
            return active == AppLocale.ZhCn ? (_zhCnPack ?? _zhTwPack) : _zhTwPack;
        }
    }

    public static bool HasLoadedAliasPack(string? locale = null) => GetActiveAliasPack(locale) is { IsLoaded: true };

    public static string MapOrKeep(string rawName, bool isFolder, string? ruleName = null, string? locale = null) =>
        TryMap(rawName, isFolder, ruleName, locale) ?? rawName;

    public static string? TryMap(string rawName, bool isFolder, string? ruleName = null, string? locale = null)
    {
        var active = locale ?? AppLocale.Current;
        if (active == AppLocale.En || string.IsNullOrWhiteSpace(rawName)) return null;

        var simplified = active == AppLocale.ZhCn;
        string? mapped = null;
        if (isFolder && !string.IsNullOrWhiteSpace(ruleName) && ruleName != rawName
            && ruleName.Any(c => c is >= '一' and <= '鿿'))
            mapped = ruleName;
        else
        {
            var pack = GetActiveAliasPack(active);
            if (pack is { IsLoaded: true } && (isFolder ? pack.Folders : pack.Files).TryGetValue(rawName, out var external))
                mapped = PreserveExtensionCasing(rawName, isFolder, external);
            else if ((isFolder ? Folders : Files).TryGetValue(rawName, out var names))
                mapped = PreserveExtensionCasing(rawName, isFolder, simplified ? names.ZhCn : names.ZhTw);
        }
        return mapped == rawName ? null : mapped;
    }

    private static string PreserveExtensionCasing(string rawName, bool isFolder, string mapped)
    {
        // Keep the extension exactly as it is on disk (e.g. README.MD).
        var extension = isFolder || rawName.StartsWith('.') ? "" : Path.GetExtension(rawName);
        if (extension.Length > 0 && mapped.EndsWith(extension, StringComparison.OrdinalIgnoreCase))
            return mapped[..^extension.Length] + extension;
        return mapped;
    }

    private static Dictionary<string, (string ZhTw, string ZhCn)> Table(params (string Name, string ZhTw, string ZhCn)[] rows) =>
        rows.ToDictionary(r => r.Name, r => (r.ZhTw, r.ZhCn), StringComparer.OrdinalIgnoreCase);

    private static readonly Dictionary<string, (string ZhTw, string ZhCn)> Folders = Table(
        ("Desktop", "桌面", "桌面"),
        ("Downloads", "下載", "下载"),
        ("Documents", "文件", "文档"),
        ("Pictures", "圖片", "图片"),
        ("Music", "音樂", "音乐"),
        ("Videos", "影片", "视频"),
        ("Favorites", "我的最愛", "收藏夹"),
        ("Links", "連結", "链接"),
        ("Contacts", "聯絡人", "联系人"),
        ("Saved Games", "遊戲存檔", "保存的游戏"),
        ("Searches", "搜尋紀錄", "搜索记录"),
        ("Users", "使用者", "用户"),
        ("Public", "公用", "公用"),
        ("Program Files", "已安裝程式", "已安装程序"),
        ("Program Files (x86)", "已安裝程式（32 位元）", "已安装程序（32 位）"),
        ("ProgramData", "程式共用資料", "程序共享数据"),
        ("AppData", "軟體資料", "软件数据"),
        ("Local", "本機資料", "本地数据"),
        ("LocalLow", "本機資料（低權限）", "本地数据（低权限）"),
        ("Roaming", "漫遊設定", "漫游设置"),
        ("Temp", "暫存檔", "临时文件"),
        ("Tmp", "暫存檔", "临时文件"),
        ("Cache", "快取", "缓存"),
        ("Caches", "快取", "缓存"),
        ("Logs", "記錄檔", "日志"),
        ("Log", "記錄檔", "日志"),
        ("Config", "組態", "配置"),
        ("Configs", "組態", "配置"),
        ("Settings", "設定", "设置"),
        ("Backup", "備份", "备份"),
        ("Backups", "備份", "备份"),
        ("Archive", "封存", "归档"),
        ("Archives", "封存", "归档"),
        ("Trash", "垃圾桶", "废纸篓"),
        ("Notes", "筆記", "笔记"),
        ("Projects", "專案", "项目"),
        ("Work", "工作", "工作"),
        ("Personal", "個人", "个人"),
        ("Assets", "素材", "素材"),
        ("Images", "圖片素材", "图片素材"),
        ("Icons", "圖示", "图标"),
        ("Fonts", "字型", "字体"),
        ("Themes", "佈景主題", "主题"),
        ("Plugins", "外掛程式", "插件"),
        ("Extensions", "擴充功能", "扩展"),
        ("Templates", "範本", "模板"),
        ("Resources", "資源", "资源"),
        ("Scripts", "腳本", "脚本"),
        ("Tools", "工具", "工具"),
        ("Docs", "說明文件", "说明文档"),
        ("Documentation", "說明文件", "说明文档"),
        ("Src", "原始碼", "源代码"),
        ("Source", "原始碼", "源代码"),
        ("Tests", "測試", "测试"),
        ("Test", "測試", "测试"),
        ("Build", "建置產物", "构建产物"),
        ("Dist", "發佈成品", "发布成品"),
        ("Output", "輸出", "输出"),
        ("Out", "輸出", "输出"),
        ("Bin", "執行檔", "可执行文件"),
        ("Obj", "建置中繼檔", "构建中间文件"),
        ("Lib", "函式庫", "函数库"),
        ("Libs", "函式庫", "函数库"),
        ("Packages", "套件", "软件包"),
        ("Modules", "模組", "模块"),
        ("Saves", "存檔", "存档"),
        ("Screenshots", "螢幕截圖", "屏幕截图"),
        ("Recordings", "錄製內容", "录制内容"),
        ("Mods", "遊戲模組", "游戏模组"),
        ("Uploads", "上傳內容", "上传内容"),
        ("Shared", "共用", "共享"),
        ("Common", "通用", "通用"),
        ("Data", "資料", "数据"),
        ("Database", "資料庫", "数据库"),
        ("Media", "媒體", "媒体"),
        ("Audio", "音訊", "音频"),
        ("Video", "視訊", "视频素材"),
        ("Photos", "相片", "照片"),
        ("Wallpapers", "桌布", "壁纸"),
        ("Drivers", "驅動程式", "驱动程序"),
        ("Updates", "更新檔", "更新文件"),
        ("Installers", "安裝檔", "安装包"),
        ("Portable", "免安裝程式", "便携程序"),
        ("CrashDumps", "當機傾印檔", "崩溃转储"),
        ("Reports", "報告", "报告"),
        ("Profiles", "設定檔", "配置档案"),
        ("Sessions", "工作階段", "会话"),
        ("Cookies", "網站 Cookie", "网站 Cookie"),
        ("Bookmarks", "書籤", "书签"),
        ("History", "歷史紀錄", "历史记录"),
        ("Start Menu", "開始功能表", "开始菜单"),
        ("Startup", "開機啟動", "开机启动"),
        ("SendTo", "傳送到選單", "发送到菜单"));

    private static readonly Dictionary<string, (string ZhTw, string ZhCn)> Files = Table(
        ("README.md", "讀我說明.md", "自述说明.md"),
        ("README.txt", "讀我說明.txt", "自述说明.txt"),
        ("README", "讀我說明", "自述说明"),
        ("LICENSE", "授權條款", "许可证"),
        ("LICENSE.txt", "授權條款.txt", "许可证.txt"),
        ("LICENSE.md", "授權條款.md", "许可证.md"),
        ("CHANGELOG.md", "更新紀錄.md", "更新日志.md"),
        ("CONTRIBUTING.md", "貢獻指南.md", "贡献指南.md"),
        ("CODE_OF_CONDUCT.md", "行為準則.md", "行为准则.md"),
        ("SECURITY.md", "安全政策.md", "安全政策.md"),
        ("NOTICE", "法律聲明", "法律声明"),
        ("AUTHORS", "作者名單", "作者名单"),
        ("TODO.md", "待辦事項.md", "待办事项.md"),
        ("PLAN.md", "規劃文件.md", "规划文档.md"),
        ("HANDOFF.md", "交接文件.md", "交接文档.md"),
        ("AGENTS.md", "AI 代理規則.md", "AI 代理规则.md"),
        ("CLAUDE.md", "Claude 指示.md", "Claude 指示.md"),
        ("SKILL.md", "AI 技能說明.md", "AI 技能说明.md"),
        ("desktop.ini", "資料夾外觀設定.ini", "文件夹外观设置.ini"),
        ("thumbs.db", "縮圖快取.db", "缩略图缓存.db"),
        (".DS_Store", "Mac 資料夾顯示設定", "Mac 文件夹显示设置"),
        (".gitignore", "Git 忽略清單", "Git 忽略列表"),
        (".gitattributes", "Git 檔案屬性設定", "Git 文件属性设置"),
        (".editorconfig", "編輯器格式設定", "编辑器格式设置"),
        (".env", "環境變數設定", "环境变量配置"),
        (".env.local", "本機環境變數設定", "本地环境变量配置"),
        (".env.example", "環境變數範例", "环境变量示例"),
        ("settings.json", "程式設定.json", "程序设置.json"),
        ("config.json", "組態設定.json", "配置文件.json"),
        ("manifest.json", "資訊清單.json", "清单文件.json"),
        ("package.json", "套件設定.json", "包配置.json"),
        ("package-lock.json", "套件版本鎖定.json", "包版本锁定.json"),
        ("pnpm-lock.yaml", "pnpm 版本鎖定.yaml", "pnpm 版本锁定.yaml"),
        ("yarn.lock", "Yarn 版本鎖定.lock", "Yarn 版本锁定.lock"),
        ("tsconfig.json", "TypeScript 設定.json", "TypeScript 配置.json"),
        ("Dockerfile", "容器建置檔", "容器构建文件"),
        ("docker-compose.yml", "容器組合設定.yml", "容器编排配置.yml"),
        ("docker-compose.yaml", "容器組合設定.yaml", "容器编排配置.yaml"),
        ("Makefile", "建置腳本", "构建脚本"),
        ("CMakeLists.txt", "CMake 建置設定.txt", "CMake 构建配置.txt"),
        ("requirements.txt", "Python 套件清單.txt", "Python 依赖列表.txt"),
        ("pyproject.toml", "Python 專案設定.toml", "Python 项目配置.toml"),
        ("Cargo.toml", "Rust 專案設定.toml", "Rust 项目配置.toml"),
        ("go.mod", "Go 模組設定.mod", "Go 模块配置.mod"),
        ("index.html", "首頁網頁.html", "首页网页.html"),
        ("robots.txt", "搜尋爬蟲規則.txt", "搜索爬虫规则.txt"),
        ("favicon.ico", "網站小圖示.ico", "网站图标.ico"),
        ("setup.exe", "安裝程式.exe", "安装程序.exe"),
        ("uninstall.exe", "解除安裝程式.exe", "卸载程序.exe"));
}
