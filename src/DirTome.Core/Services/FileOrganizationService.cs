using System.Runtime.InteropServices;
using DirTome.Core.Probe;
using DirTome.Core.Storage;
using DirTome.Core.Win32;
using static DirTome.Core.Win32.WindowsPathHelper;

namespace DirTome.Core.Services;

public sealed class FileOrganizationService(INoteRepository notes, IReadOnlyDictionary<string, string> folders,
    string? protectedDataDirectory = null)
{
    private readonly FolderBrowserService _zones = new(notes, folders, [], new LocalProbeService([], folders));
    private readonly HashSet<string> _roots = BuildHardProtectedRoots(folders);
    private readonly string? _data = NormalizePath(protectedDataDirectory);

    public static void ValidateItemName(string? name)
    {
        if (string.IsNullOrWhiteSpace(name) || name.Trim() != name || name.EndsWith('.')
            || name.IndexOfAny(Path.GetInvalidFileNameChars()) >= 0 || name.Any(char.IsControl))
            throw new ArgumentException("請輸入有效的名稱，前後不能有空白，結尾不能是句點。");
        var stem = name.Split('.')[0].TrimEnd().ToUpperInvariant();
        if (stem is "CON" or "PRN" or "AUX" or "NUL"
            || stem.Length == 4 && stem[..3] is "COM" or "LPT" && "123456789¹²³".Contains(stem[3]))
            throw new ArgumentException("這個名稱是 Windows 保留的，請換個名稱。");
    }

    public bool IsProtected(string path) => IsHardProtected(path, _roots)
        || _zones.ClassifyZone(path) == BrowseZone.SystemSoftware
        || _data != null && (path.Equals(_data, StringComparison.OrdinalIgnoreCase)
            || path.StartsWith(_data + "/", StringComparison.OrdinalIgnoreCase));

    public bool IsRenameProtected(string path) => IsProtected(path)
        || _data?.StartsWith(path + "/", StringComparison.OrdinalIgnoreCase) == true;

    private string CheckedPath(string raw)
    {
        var path = NormalizePath(raw);
        if (path == null || !Path.IsPathFullyQualified(path) || path.Split('/').Any(s => s.EndsWith('.') || s.EndsWith(' '))
            || IsProtected(path))
            throw new UnauthorizedAccessException("這個位置受到保護，無法變更。");
        return path;
    }

    // Directory.CreateDirectory silently succeeds if another process creates the same folder first.
    [DllImport("kernel32.dll", CharSet = CharSet.Unicode, SetLastError = true)]
    private static extern bool CreateDirectoryW(string path, nint security);

    public Task<string> CreateFolderAsync(string parentRawPath, string folderName) => Task.Run(() =>
    {
        ValidateItemName(folderName);
        var parent = CheckedPath(parentRawPath);
        var path = CheckedPath(parent + "/" + folderName);
        if (Win32FileMetadata.Read(parent) is not { CanEnter: true })
            throw new UnauthorizedAccessException("無法在這個位置新增資料夾。");
        if (!CreateDirectoryW(path.Replace('/', '\\'), 0))
            throw new IOException("無法新增資料夾，請確認名稱是否重複或有無寫入權限。");
        return path;
    });

    public async Task<string> RenameItemAsync(AtlasItemSnapshot item, string newName)
    {
        ValidateItemName(newName);
        var source = CheckedPath(item.NormalizedPath);
        var target = CheckedPath(ParentOf(source) + "/" + newName);
        var folder = item.ItemType == AtlasItemType.Folder;
        if (IsRenameProtected(source) || item.IsMissing || item.IsCloudPlaceholder || item.IsReparsePoint || item.Zone != BrowseZone.PersonalClutter
            || Win32FileMetadata.Read(source) is not { IsCloudPlaceholder: false, IsReparsePoint: false } info
            || info.IsDirectory != folder)
            throw new UnauthorizedAccessException("這個項目無法重新命名。");
        if (source == target) return source;

        void Move(string from, string to)
        {
            if (folder) Directory.Move(from, to);
            else File.Move(from, to);
        }

        void Rename(string from, string to)
        {
            if (!from.Equals(to, StringComparison.OrdinalIgnoreCase))
            {
                Move(from, to);
                return;
            }
            var temp = ParentOf(from) + "/" + Guid.NewGuid().ToString("N");
            Move(from, temp);
            try { Move(temp, to); }
            catch { Move(temp, from); throw; }
        }

        Rename(source, target);
        try { await notes.RelocatePathPrefixAsync(source, target, folder); }
        catch { Rename(target, source); throw; }
        return target;
    }
}
