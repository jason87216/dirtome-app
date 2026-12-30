using System.Buffers.Binary;
using System.Diagnostics;
using System.Text;
using System.Text.RegularExpressions;
using DirTome.Core.Win32;
using static DirTome.Core.Win32.WindowsPathHelper;
using DirTome.Core.Localization;

namespace DirTome.Core.Probe;

public enum ShortcutKind
{
    Program,
    Folder,
    File,
    Broken,
    WebUrl,
    GameLauncher,
    SettingsUrl,
    Unknown
}

public sealed record ShortcutInfo(
    ShortcutKind Kind,
    string Summary,
    string Detail,
    string? TargetDisplay,
    string? AppName,
    string? Publisher,
    string? Description,
    bool IsTargetMissing);

/// <summary>
/// Read-only, offline parser for Windows shortcuts (.lnk via MS-SHLLINK bytes and .url INI files).
/// Never invokes COM Shell Resolve, never touches network UNC shares, and never hydrates cloud placeholders.
/// </summary>
public static class ShortcutInspector
{
    private const int MaxShortcutBytes = 64 * 1024;
    private static readonly byte[] ShellLinkClsid = new Guid("00021401-0000-0000-C000-000000000046").ToByteArray();
    private static readonly HashSet<string> ProgramExtensions = new(StringComparer.OrdinalIgnoreCase)
    {
        ".exe", ".msi", ".bat", ".cmd", ".msc", ".com", ".ps1"
    };
    private static readonly Regex EnvTokenRegex = new(@"%([A-Za-z0-9_()]+)%", RegexOptions.Compiled);

    private static readonly Encoding Ansi = CodePagesEncodingProvider.Instance.GetEncoding(0) ?? Encoding.UTF8;

    private static bool IsLocalPath(string path) =>
        path is [var drive, ':', '/' or '\\', ..] && char.IsAsciiLetter(drive)
        && new DriveInfo(drive.ToString()).DriveType is DriveType.Fixed or DriveType.Removable or DriveType.Ram;

    public static ShortcutInfo? TryInspect(string path, FileMetadata metadata)
    {
        if (metadata.IsDirectory || metadata.IsReparsePoint || metadata.IsCloudPlaceholder)
            return null;

        var ext = Path.GetExtension(path);
        var isLnk = ext.Equals(".lnk", StringComparison.OrdinalIgnoreCase);
        var isUrl = ext.Equals(".url", StringComparison.OrdinalIgnoreCase);
        if (!isLnk && !isUrl) return null;

        try
        {
            if (!IsLocalPath(path)) return null;
            path = Path.GetFullPath(path);
            if (Win32FileMetadata.Read(path) is not { IsDirectory: false, IsReparsePoint: false, IsCloudPlaceholder: false })
                return null;
            var info = new FileInfo(path);
            if (!info.Exists || info.Length <= 0 || info.Length > MaxShortcutBytes)
                return null;

            byte[] bytes;
            using (var fs = new FileStream(path, FileMode.Open, FileAccess.Read, FileShare.ReadWrite | FileShare.Delete))
            {
                if (fs.Length <= 0 || fs.Length > MaxShortcutBytes) return null;
                bytes = new byte[(int)fs.Length];
                fs.ReadExactly(bytes);
            }

            return isUrl ? ParseUrlShortcut(bytes) : ParseLnkShortcut(path, bytes);
        }
        catch (Exception ex) when (ex is IOException or UnauthorizedAccessException or NotSupportedException or ArgumentException or FormatException)
        {
            return null;
        }
    }

    private static ShortcutInfo? ParseUrlShortcut(byte[] bytes)
    {
        using var reader = new StreamReader(new MemoryStream(bytes), Encoding.UTF8, detectEncodingFromByteOrderMarks: true);
        var text = reader.ReadToEnd();
        string? rawUrl = null;
        var inSection = false;
        foreach (var rawLine in text.Split(['\r', '\n'], StringSplitOptions.RemoveEmptyEntries))
        {
            var line = rawLine.Trim();
            if (line.Length == 0 || line[0] is ';' or '#') continue;
            if (line.StartsWith('[') && line.EndsWith(']'))
            {
                inSection = line.Equals("[InternetShortcut]", StringComparison.OrdinalIgnoreCase);
                continue;
            }
            if (inSection && line.StartsWith("URL=", StringComparison.OrdinalIgnoreCase))
            {
                rawUrl = line[4..].Trim();
                break;
            }
        }
        if (string.IsNullOrWhiteSpace(rawUrl)) return null;

        if (!Uri.TryCreate(rawUrl, UriKind.Absolute, out var uri))
            return new(ShortcutKind.Unknown, AppLocale.Pick("捷徑連結（刪除只會移除捷徑本身）", "快捷链接（删除只会移除快捷方式本身）", "Shortcut link (deleting removes only the shortcut)"),
                AppLocale.Pick("這是一個連結捷徑。刪除捷徑只會移除這個圖示，不會影響原本的檔案或程式。", "这是一个链接快捷方式。删除它只会移除这个图标，不会影响原来的文件或程序。", "This is a link shortcut. Deleting it only removes the icon, not the original files or programs."),
                null, null, null, null, false);

        var scheme = uri.Scheme.ToLowerInvariant();
        if (scheme is "http" or "https")
        {
            var host = string.IsNullOrWhiteSpace(uri.IdnHost) ? uri.Host : uri.IdnHost;
            if (string.IsNullOrWhiteSpace(host)) host = AppLocale.Pick("網頁", "网页", "web page");
            return new(
                ShortcutKind.WebUrl,
                AppLocale.Pick($"網頁捷徑 → {host}（刪除只會移除捷徑）", $"网页快捷方式 → {host}（删除只会移除快捷方式）", $"Web shortcut → {host} (deleting removes only the shortcut)"),
                AppLocale.Pick($"這是連往「{host}」的網頁捷徑。刪除捷徑只會移除這個圖示，不會影響網站內容或瀏覽器資料。", $"这是通往“{host}”的网页快捷方式。删除它只会移除这个图标，不会影响网站内容或浏览器数据。", $"This is a web shortcut to \"{host}\". Deleting it only removes the icon; the website and browser data are not affected."),
                host, null, null, null, false);
        }

        if (scheme == "steam")
        {
            return new(
                ShortcutKind.GameLauncher,
                AppLocale.Pick("Steam 遊戲捷徑（刪除不會移除遊戲本體）", "Steam 游戏快捷方式（删除不会卸载游戏）", "Steam game shortcut (deleting does not remove the game)"),
                AppLocale.Pick("這是透過 Steam 啟動遊戲的捷徑。刪除這個捷徑只會移除圖示，不會移除已安裝的遊戲，隨時可從 Steam 重新開啟。", "这是通过 Steam 启动游戏的快捷方式。删除它只会移除图标，不会卸载已安装的游戏，随时可从 Steam 重新打开。", "This shortcut starts a game through Steam. Deleting it only removes the icon; the installed game stays and can be opened from Steam."),
                "Steam", "Steam", "Valve", null, false);
        }

        if (scheme is "com.epicgames.launcher")
        {
            return new(
                ShortcutKind.GameLauncher,
                AppLocale.Pick("Epic Games 遊戲捷徑（刪除不會移除遊戲本體）", "Epic Games 游戏快捷方式（删除不会卸载游戏）", "Epic Games shortcut (deleting does not remove the game)"),
                AppLocale.Pick("這是透過 Epic Games Launcher 啟動遊戲的捷徑。刪除捷徑不會移除遊戲本體。", "这是通过 Epic Games Launcher 启动游戏的快捷方式。删除它不会卸载游戏。", "This shortcut starts a game through the Epic Games Launcher. Deleting it does not remove the game."),
                "Epic Games", "Epic Games", "Epic Games", null, false);
        }

        if (scheme is "uplay" or "origin" or "origin2" or "battlenet" or "riotclient" or "xbox" or "goggalaxy")
        {
            return new(
                ShortcutKind.GameLauncher,
                AppLocale.Pick("遊戲平台捷徑（刪除不會移除遊戲本體）", "游戏平台快捷方式（删除不会卸载游戏）", "Game launcher shortcut (deleting does not remove the game)"),
                AppLocale.Pick("這是透過遊戲平台啟動遊戲的捷徑。刪除這個捷徑不會解除安裝遊戲本體。", "这是通过游戏平台启动游戏的快捷方式。删除它不会卸载游戏。", "This shortcut starts a game through a game launcher. Deleting it does not uninstall the game."),
                scheme, null, null, null, false);
        }

        if (scheme == "ms-settings")
        {
            return new(
                ShortcutKind.SettingsUrl,
                AppLocale.Pick("Windows 系統設定捷徑（刪除只會移除捷徑）", "Windows 系统设置快捷方式（删除只会移除快捷方式）", "Windows settings shortcut (deleting removes only the shortcut)"),
                AppLocale.Pick("這是開啟 Windows 系統設定畫面的捷徑。刪除捷徑不會影響系統功能。", "这是打开 Windows 系统设置界面的快捷方式。删除它不会影响系统功能。", "This shortcut opens a Windows settings page. Deleting it does not affect Windows."),
                AppLocale.Pick("Windows 設定", "Windows 设置", "Windows Settings"), AppLocale.Pick("Windows 設定", "Windows 设置", "Windows Settings"), "Microsoft", null, false);
        }

        return new(
            ShortcutKind.Unknown,
            AppLocale.Pick("應用程式或連結捷徑（刪除只會移除捷徑）", "应用或链接快捷方式（删除只会移除快捷方式）", "App or link shortcut (deleting removes only the shortcut)"),
            AppLocale.Pick("這是用來啟動外部連結或應用程式的捷徑。刪除捷徑不會移除原程式或資料。", "这是用来打开外部链接或应用的快捷方式。删除它不会移除原程序或数据。", "This shortcut opens an external link or app. Deleting it does not remove the program or its data."),
            null, null, null, null, false);
    }

    private static ShortcutInfo? ParseLnkShortcut(string shortcutPath, byte[] bytes)
    {
        if (bytes.Length < 76) return null;
        if (BinaryPrimitives.ReadUInt32LittleEndian(bytes.AsSpan(0, 4)) != 0x0000004Cu) return null;
        if (!bytes.AsSpan(4, 16).SequenceEqual(ShellLinkClsid)) return null;

        var flags = BinaryPrimitives.ReadUInt32LittleEndian(bytes.AsSpan(20, 4));
        var isUnicode = (flags & 0x00000080u) != 0;
        var pos = 76;

        // 1. LinkTargetIDList (optional)
        if ((flags & 0x00000001u) != 0)
        {
            if (pos + 2 > bytes.Length) return null;
            var idListSize = BinaryPrimitives.ReadUInt16LittleEndian(bytes.AsSpan(pos, 2));
            pos += 2 + idListSize;
            if (pos > bytes.Length) return null;
        }

        // 2. LinkInfo (optional)
        string? linkInfoLocalPath = null;
        var hasNetworkLinkInfo = false;
        if ((flags & 0x00000002u) != 0)
        {
            if (pos + 4 > bytes.Length) return null;
            var linkInfoSize = BinaryPrimitives.ReadUInt32LittleEndian(bytes.AsSpan(pos, 4));
            if (linkInfoSize < 28 || pos + linkInfoSize > (uint)bytes.Length) return null;
            var block = bytes.AsSpan(pos, (int)linkInfoSize);
            var headerSize = BinaryPrimitives.ReadUInt32LittleEndian(block.Slice(4, 4));
            if ((headerSize != 28 && headerSize < 36) || headerSize > linkInfoSize) return null;
            var linkInfoFlags = BinaryPrimitives.ReadUInt32LittleEndian(block.Slice(8, 4));
            if ((linkInfoFlags & 0x01u) != 0)
            {
                if (headerSize >= 36 && block.Length >= 36)
                {
                    var localUniOff = BinaryPrimitives.ReadUInt32LittleEndian(block.Slice(28, 4));
                    var suffixUniOff = BinaryPrimitives.ReadUInt32LittleEndian(block.Slice(32, 4));
                    if (localUniOff != 0 && (localUniOff < headerSize || localUniOff >= linkInfoSize)) return null;
                    if (suffixUniOff != 0 && (suffixUniOff < headerSize || suffixUniOff >= linkInfoSize)) return null;
                    var baseStr = ReadNullTerminatedUtf16(block, localUniOff);
                    var suffixStr = ReadNullTerminatedUtf16(block, suffixUniOff);
                    linkInfoLocalPath = CombineLinkPath(baseStr, suffixStr);
                }
                if (string.IsNullOrWhiteSpace(linkInfoLocalPath))
                {
                    var localAnsiOff = BinaryPrimitives.ReadUInt32LittleEndian(block.Slice(16, 4));
                    var suffixAnsiOff = BinaryPrimitives.ReadUInt32LittleEndian(block.Slice(24, 4));
                    if (localAnsiOff < headerSize || localAnsiOff >= linkInfoSize ||
                        suffixAnsiOff < headerSize || suffixAnsiOff >= linkInfoSize) return null;
                    var baseStr = ReadNullTerminatedAnsi(block, localAnsiOff);
                    var suffixStr = ReadNullTerminatedAnsi(block, suffixAnsiOff);
                    linkInfoLocalPath = CombineLinkPath(baseStr, suffixStr);
                }
            }
            if ((linkInfoFlags & 0x02u) != 0)
                hasNetworkLinkInfo = true;
            pos += (int)linkInfoSize;
        }

        // 3. StringData (optional, strict MS-SHLLINK order)
        string? description = null;
        string? relativePath = null;
        if ((flags & 0x00000004u) != 0 && !TryReadCountedString(bytes, ref pos, isUnicode, out description)) return null;
        if ((flags & 0x00000008u) != 0 && !TryReadCountedString(bytes, ref pos, isUnicode, out relativePath)) return null;
        if ((flags & 0x00000010u) != 0 && !TryReadCountedString(bytes, ref pos, isUnicode, out _)) return null; // WorkingDir
        if ((flags & 0x00000020u) != 0 && !TryReadCountedString(bytes, ref pos, isUnicode, out _)) return null; // Arguments
        if ((flags & 0x00000040u) != 0 && !TryReadCountedString(bytes, ref pos, isUnicode, out _)) return null; // IconLocation

        // 4. ExtraData blocks (look for EnvironmentVariableDataBlock 0xA0000001)
        string? envTargetPath = null;
        while (true)
        {
            if (pos + 4 > bytes.Length) return null;
            var blockSize = BinaryPrimitives.ReadUInt32LittleEndian(bytes.AsSpan(pos, 4));
            if (blockSize < 4) break;
            if (blockSize < 8 || blockSize > bytes.Length - pos) return null;
            var sig = BinaryPrimitives.ReadUInt32LittleEndian(bytes.AsSpan(pos + 4, 4));
            if (sig == 0xA0000001u)
            {
                if (blockSize != 788) return null;
                var envBlock = bytes.AsSpan(pos, (int)blockSize);
                var uni = ReadNullTerminatedUtf16(envBlock, 268, 520);
                var ansi = ReadNullTerminatedAnsi(envBlock, 8, 260);
                envTargetPath = ExpandSafeEnvVars(!string.IsNullOrWhiteSpace(uni) ? uni : ansi);
            }
            pos += (int)blockSize;
        }

        description = string.IsNullOrWhiteSpace(description) ? null : description.Trim();
        var target = PickTargetPath(shortcutPath, linkInfoLocalPath, envTargetPath, relativePath);

        if (target != null && (target.StartsWith(@"\\", StringComparison.Ordinal) || target.StartsWith("//", StringComparison.Ordinal)))
        {
            return new(
                ShortcutKind.Unknown,
                AppLocale.Pick("網路位置捷徑（刪除捷徑不會影響遠端檔案）", "网络位置快捷方式（删除不会影响远程文件）", "Network shortcut (deleting does not affect remote files)"),
                AppLocale.Pick("這是指向網路共用位置的捷徑。為了避免卡頓，DirTome 不會主動連線檢查遠端位置；刪除這個捷徑不會影響遠端檔案。", "这是指向网络共享位置的快捷方式。为避免卡顿，DirTome 不会主动连接检查远程位置；删除它不会影响远程文件。", "This shortcut points to a network share. To avoid freezing, DirTome does not connect to check it. Deleting it does not affect remote files."),
                null, null, null, description, false);
        }

        if (target != null && NormalizePath(target) is { } norm && IsLocalPath(norm))
        {
            return DescribeLocalTarget(norm, description);
        }

        if (hasNetworkLinkInfo)
        {
            return new(
                ShortcutKind.Unknown,
                AppLocale.Pick("網路位置捷徑（刪除捷徑不會影響遠端檔案）", "网络位置快捷方式（删除不会影响远程文件）", "Network shortcut (deleting does not affect remote files)"),
                AppLocale.Pick("這是指向網路共用位置的捷徑。刪除捷徑不會影響遠端檔案。", "这是指向网络共享位置的快捷方式。删除它不会影响远程文件。", "This shortcut points to a network share. Deleting it does not affect remote files."),
                null, null, null, description, false);
        }

        // Valid .lnk without local LinkInfo (common for Microsoft Store / UWP apps or shell shortcuts).
        var fallbackSummary = description != null
            ? AppLocale.Pick($"程式或系統捷徑：{description}（刪除不影響原程式）", $"程序或系统快捷方式：{description}（删除不影响原程序）", $"Program or system shortcut: {description} (deleting keeps the program)")
            : AppLocale.Pick("應用程式或系統捷徑（刪除不影響原程式）", "应用或系统快捷方式（删除不影响原程序）", "App or system shortcut (deleting keeps the program)");
        return new(
            ShortcutKind.Program,
            fallbackSummary,
            AppLocale.Pick("這是 Windows 應用程式或系統功能的捷徑。刪除捷徑只會移除圖示，不會解除安裝原本的程式或刪掉程式資料。", "这是 Windows 应用或系统功能的快捷方式。删除它只会移除图标，不会卸载原程序，也不会删除程序数据。", "This shortcut opens a Windows app or system feature. Deleting it only removes the icon; nothing is uninstalled and no data is deleted."),
            null, null, null, description, false);
    }

    private static ShortcutInfo DescribeLocalTarget(string normalizedTarget, string? description)
    {
        var displayTarget = normalizedTarget.Replace('/', '\\');
        var targetName = DisplayName(normalizedTarget);
        var meta = Win32FileMetadata.Read(normalizedTarget, out var missing);

        if (missing)
        {
            return new(
                ShortcutKind.Broken,
                AppLocale.Pick($"失效捷徑（找不到「{targetName}」）", $"失效的快捷方式（找不到“{targetName}”）", $"Broken shortcut (\"{targetName}\" not found)"),
                AppLocale.Pick($"這個捷徑原本指向「{targetName}」，但目標位置已經不存在，通常可以放心移到資源回收筒。", $"这个快捷方式原本指向“{targetName}”，但目标位置已不存在，通常可以放心移到回收站。", $"This shortcut pointed to \"{targetName}\", which no longer exists. It is usually safe to move it to the Recycle Bin."),
                displayTarget, null, null, description, true);
        }

        if (meta is { IsDirectory: true })
        {
            return new(
                ShortcutKind.Folder,
                AppLocale.Pick($"資料夾捷徑 → {targetName}（刪除不影響原資料夾）", $"文件夹快捷方式 → {targetName}（删除不影响原文件夹）", $"Folder shortcut → {targetName} (deleting keeps the folder)"),
                AppLocale.Pick($"這是用來快速開啟「{targetName}」資料夾的捷徑。刪除這個捷徑不會影響原本的資料夾與裡面的檔案。", $"这是用来快速打开“{targetName}”文件夹的快捷方式。删除它不会影响原文件夹和里面的文件。", $"This shortcut opens the \"{targetName}\" folder. Deleting it does not affect the folder or its files."),
                displayTarget, null, null, description, false);
        }

        var ext = Path.GetExtension(targetName);
        if (ProgramExtensions.Contains(ext))
        {
            string? appName = null;
            string? publisher = null;
            string? fileDesc = null;
            if (ext.Equals(".exe", StringComparison.OrdinalIgnoreCase)
                && meta is { IsReparsePoint: false, IsCloudPlaceholder: false })
            {
                TryReadExecutableMetadata(displayTarget, out appName, out publisher, out fileDesc);
            }

            var label = PickFriendlyAppLabel(appName, fileDesc, Path.GetFileNameWithoutExtension(targetName));
            var desc = description ?? (fileDesc != null && !fileDesc.Equals(label, StringComparison.OrdinalIgnoreCase) ? fileDesc : null);
            return new(
                ShortcutKind.Program,
                AppLocale.Pick($"程式捷徑 → {label}（刪除不影響原程式）", $"程序快捷方式 → {label}（删除不影响原程序）", $"Program shortcut → {label} (deleting keeps the program)"),
                AppLocale.Pick($"這是用來啟動「{label}」的捷徑。刪除捷徑只會移除這個圖示，不會解除安裝原本的程式，也不會刪掉程式資料。", $"这是用来启动“{label}”的快捷方式。删除它只会移除这个图标，不会卸载原程序，也不会删除程序数据。", $"This shortcut starts \"{label}\". Deleting it only removes the icon; the program is not uninstalled and its data is kept."),
                displayTarget, label, publisher, desc, false);
        }

        return new(
            ShortcutKind.File,
            AppLocale.Pick($"檔案捷徑 → {targetName}（刪除不影響原檔案）", $"文件快捷方式 → {targetName}（删除不影响原文件）", $"File shortcut → {targetName} (deleting keeps the file)"),
            AppLocale.Pick($"這是用來快速開啟「{targetName}」檔案的捷徑。刪除這個捷徑不會影響原本的檔案。", $"这是用来快速打开“{targetName}”文件的快捷方式。删除它不会影响原文件。", $"This shortcut opens the \"{targetName}\" file. Deleting it does not affect the file."),
            displayTarget, null, null, description, false);
    }

    private static string PickFriendlyAppLabel(string? productName, string? fileDesc, string fallbackExeName)
    {
        var isGenericWindows = productName != null &&
            (productName.Contains("Operating System", StringComparison.OrdinalIgnoreCase)
             || productName.Equals("Microsoft Windows", StringComparison.OrdinalIgnoreCase));
        if (!string.IsNullOrWhiteSpace(fileDesc) && (isGenericWindows || string.IsNullOrWhiteSpace(productName)))
            return fileDesc.Trim();
        if (!string.IsNullOrWhiteSpace(productName))
            return productName.Trim();
        if (!string.IsNullOrWhiteSpace(fileDesc))
            return fileDesc.Trim();
        return fallbackExeName;
    }

    private static void TryReadExecutableMetadata(string exePath, out string? productName, out string? publisher, out string? fileDesc)
    {
        productName = null;
        publisher = null;
        fileDesc = null;
        try
        {
            var ver = FileVersionInfo.GetVersionInfo(exePath);
            productName = string.IsNullOrWhiteSpace(ver.ProductName) ? null : ver.ProductName.Trim();
            publisher = string.IsNullOrWhiteSpace(ver.CompanyName) ? null : ver.CompanyName.Trim();
            fileDesc = string.IsNullOrWhiteSpace(ver.FileDescription) ? null : ver.FileDescription.Trim();
        }
        catch (Exception ex) when (ex is IOException or UnauthorizedAccessException or NotSupportedException or ArgumentException or FormatException)
        {
        }
    }

    private static string? PickTargetPath(string shortcutPath, string? linkInfoPath, string? envPath, string? relativePath)
    {
        if (!string.IsNullOrWhiteSpace(linkInfoPath)) return linkInfoPath;
        if (!string.IsNullOrWhiteSpace(envPath)) return envPath;
        if (!string.IsNullOrWhiteSpace(relativePath))
        {
            var dir = Path.GetDirectoryName(shortcutPath);
            if (!string.IsNullOrWhiteSpace(dir))
            {
                try { return Path.GetFullPath(Path.Combine(dir, relativePath)); }
                catch (Exception ex) when (ex is ArgumentException or NotSupportedException or PathTooLongException) { }
            }
        }
        return null;
    }

    private static string? ExpandSafeEnvVars(string? raw)
    {
        if (string.IsNullOrWhiteSpace(raw)) return null;
        return EnvTokenRegex.Replace(raw.Trim(), match =>
        {
            var key = match.Groups[1].Value;
            string? resolved = key.ToUpperInvariant() switch
            {
                "SYSTEMROOT" or "WINDIR" => Environment.GetFolderPath(Environment.SpecialFolder.Windows, Environment.SpecialFolderOption.DoNotVerify),
                "PROGRAMFILES" => Environment.GetFolderPath(Environment.SpecialFolder.ProgramFiles, Environment.SpecialFolderOption.DoNotVerify),
                "PROGRAMFILES(X86)" => Environment.GetFolderPath(Environment.SpecialFolder.ProgramFilesX86, Environment.SpecialFolderOption.DoNotVerify),
                "LOCALAPPDATA" => Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData, Environment.SpecialFolderOption.DoNotVerify),
                "APPDATA" => Environment.GetFolderPath(Environment.SpecialFolder.ApplicationData, Environment.SpecialFolderOption.DoNotVerify),
                "USERPROFILE" => Environment.GetFolderPath(Environment.SpecialFolder.UserProfile, Environment.SpecialFolderOption.DoNotVerify),
                "PROGRAMDATA" or "ALLUSERSPROFILE" => Environment.GetFolderPath(Environment.SpecialFolder.CommonApplicationData, Environment.SpecialFolderOption.DoNotVerify),
                _ => null
            };
            return string.IsNullOrEmpty(resolved) ? match.Value : resolved;
        });
    }

    private static string? CombineLinkPath(string? basePath, string? suffix)
    {
        if (string.IsNullOrWhiteSpace(basePath)) return null;
        if (string.IsNullOrWhiteSpace(suffix)) return basePath;
        return basePath.EndsWith('\\') || basePath.EndsWith('/') ? basePath + suffix : basePath + "\\" + suffix;
    }

    private static bool TryReadCountedString(byte[] bytes, ref int pos, bool isUnicode, out string? value)
    {
        value = null;
        if (pos + 2 > bytes.Length) return false;
        int charCount = BinaryPrimitives.ReadUInt16LittleEndian(bytes.AsSpan(pos, 2));
        pos += 2;
        var byteCount = isUnicode ? charCount * 2 : charCount;
        if (pos + byteCount > bytes.Length) return false;
        value = isUnicode
            ? Encoding.Unicode.GetString(bytes, pos, byteCount)
            : Ansi.GetString(bytes, pos, byteCount);
        pos += byteCount;
        return true;
    }

    private static string? ReadNullTerminatedUtf16(ReadOnlySpan<byte> span, uint offset, int? maxBytes = null)
    {
        if (offset == 0 || offset >= (uint)span.Length) return null;
        var slice = span[(int)offset..];
        if (maxBytes.HasValue && slice.Length > maxBytes.Value) slice = slice[..maxBytes.Value];
        var len = 0;
        while (len + 1 < slice.Length && !(slice[len] == 0 && slice[len + 1] == 0)) len += 2;
        if (len + 1 >= slice.Length) throw new FormatException();
        return len == 0 ? null : Encoding.Unicode.GetString(slice[..len]);
    }

    private static string? ReadNullTerminatedAnsi(ReadOnlySpan<byte> span, uint offset, int? maxBytes = null)
    {
        if (offset == 0 || offset >= (uint)span.Length) return null;
        var slice = span[(int)offset..];
        if (maxBytes.HasValue && slice.Length > maxBytes.Value) slice = slice[..maxBytes.Value];
        var nul = slice.IndexOf((byte)0);
        if (nul < 0) throw new FormatException();
        slice = slice[..nul];
        return slice.Length == 0 ? null : Ansi.GetString(slice);
    }
}
