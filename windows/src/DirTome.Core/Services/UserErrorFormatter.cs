using System.ComponentModel;
using System.Security;
using System.Text.RegularExpressions;
using DirTome.Core.Ai;
using Microsoft.Data.Sqlite;
using DirTome.Core.Localization;

namespace DirTome.Core.Services;

/// <summary>將 .NET、Windows 與 SQLite 例外轉為一般使用者看得懂的白話繁體中文，不直接外洩英文底層錯誤。</summary>
public static class UserErrorFormatter
{
    private static readonly Regex AllowedTechnicalTerms = new(
        @"\b(?:WAL|HTTPS|HTTP|JSON|AI|API|OpenAI|Ollama|Windows|OneDrive|DirTome|UTF-8|CLI|URL)\b",
        RegexOptions.IgnoreCase | RegexOptions.CultureInvariant);

    public static string Format(Exception error) => error switch
    {
        AiExplanationException => error.Message,
        UnauthorizedAccessException or SecurityException =>
            AppLocale.Pick("沒有權限開啟這個位置（通常是系統或其他帳號保護的資料夾）。你還是可以在清單點一下它，在右側寫備註。", "没有权限打开这个位置（通常是系统或其他账户保护的文件夹）。你仍可以在列表中点一下它，在右侧写备注。", "You do not have permission to open this location (usually a folder protected by Windows or another account). You can still click it in the list and write a note on the right."),
        DirectoryNotFoundException or FileNotFoundException =>
            AppLocale.Pick("找不到這個資料夾或檔案，它可能已經改名、搬移，或所在的磁碟沒有接上。", "找不到这个文件夹或文件，它可能已被重命名、移动，或所在磁盘没有连接。", "This folder or file was not found. It may have been renamed or moved, or its drive is not connected."),
        DriveNotFoundException =>
            AppLocale.Pick("找不到這個磁碟，請確認隨身碟或外接硬碟有沒有接上。", "找不到这个磁盘，请确认 U 盘或移动硬盘是否已连接。", "This drive was not found. Check that the USB stick or external drive is connected."),
        PathTooLongException =>
            AppLocale.Pick("這個位置的資料夾層數太多或名稱太長，目前無法開啟。", "这个位置的文件夹层级太多或名称太长，目前无法打开。", "This location has too many folder levels or a name that is too long to open."),
        SqliteException =>
            AppLocale.Pick("備註資料暫時無法讀取或儲存，請確認檔案未損毀且磁碟還有空間，稍後再試。", "备注数据暂时无法读取或保存，请确认文件未损坏且磁盘还有空间，稍后再试。", "Your notes cannot be read or saved right now. Check that the file is not damaged and the disk has space, then try again."),
        Win32Exception =>
            AppLocale.Pick("Windows 暫時無法開啟這個項目，請確認它還在原本的位置，或稍後再試。", "Windows 暂时无法打开这个项目，请确认它仍在原来的位置，或稍后再试。", "Windows cannot open this item right now. Check that it is still in the same place, or try again later."),
        _ when IsUserFacingChinese(error.Message) => error.Message,
        IOException =>
            AppLocale.Pick("暫時無法讀取或儲存，可能有其他程式正在使用，或磁碟沒有接好。請稍後再試。", "暂时无法读取或保存，可能有其他程序正在使用，或磁盘没有接好。请稍后再试。", "Cannot read or save right now. Another program may be using it, or the drive is not connected. Try again later."),
        ArgumentException =>
            AppLocale.Pick("無法開啟這個位置或連結，請換一個試試。", "无法打开这个位置或链接，请换一个试试。", "This location or link cannot be opened. Try another one."),
        _ => AppLocale.Pick("剛才的操作沒有成功，請稍後再試一次。", "刚才的操作没有成功，请稍后再试一次。", "That did not work. Please try again later.")
    };

    // 英文系統錯誤可能夾帶中文檔名，所以排除常見已知技術詞後若仍含英文字母，即視為系統英文錯誤並轉換。
    private static bool IsUserFacingChinese(string? text)
    {
        if (string.IsNullOrWhiteSpace(text) || !text.Any(ch => ch is >= '\u4E00' and <= '\u9FFF'))
            return false;
        var stripped = AllowedTechnicalTerms.Replace(text, "");
        return !stripped.Any(char.IsAsciiLetter);
    }
}
