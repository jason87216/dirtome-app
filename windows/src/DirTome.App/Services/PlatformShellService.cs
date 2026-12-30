using System.Diagnostics;
using DirTome.App.Presentation;
using DirTome.Core.Services;
using DirTome.Core.Win32;
using Microsoft.Win32;

namespace DirTome.App.Services;

public sealed class PlatformShellService : IPlatformShellService
{
    public string? PickFolder()
    {
        var dialog = new OpenFolderDialog { Multiselect = false };
        return dialog.ShowDialog() == true ? dialog.FolderName : null;
    }

    public void CopyText(string text) => System.Windows.Clipboard.SetText(text);
    public void OpenFolder(string path) => OpenInExplorer(path);
    public string? PickFile() => PickFile(null);

    public string? PickFile(string? filter = null)
    {
        var dialog = new OpenFileDialog { CheckFileExists = true, Multiselect = false, DereferenceLinks = false };
        if (filter != null) dialog.Filter = filter;
        return dialog.ShowDialog() == true ? dialog.FileName : null;
    }

    public string? SaveFile(string defaultFileName, string? filter = null)
    {
        var dialog = new SaveFileDialog
        {
            FileName = defaultFileName, OverwritePrompt = true, DereferenceLinks = false
        };
        if (filter != null) dialog.Filter = filter;
        return dialog.ShowDialog() == true ? dialog.FileName : null;
    }

    public void OpenUninstallSettings() =>
        Process.Start(new ProcessStartInfo("ms-settings:appsfeatures") { UseShellExecute = true });

    public void OpenFile(string path)
    {
        var nativePath = path.Replace('/', '\\');
        if (path.Contains('"') || path.Any(char.IsControl)
            || nativePath is not [_, ':', '\\', ..] || nativePath.AsSpan(2).Contains(':')
            || !FileTypeClassifier.Classify(path).IsSafeToDirectOpen
            || Win32FileMetadata.Read(path) is not { IsDirectory: false, IsReparsePoint: false, IsCloudPlaceholder: false })
            throw new InvalidOperationException(Texts.Find("Shell.OpenFile.Failed"));

        Process.Start(new ProcessStartInfo(nativePath) { UseShellExecute = true });
    }

    public void OpenInExplorer(string path, bool selectFile = false)
    {
        if (Win32FileMetadata.Read(path) is not { IsReparsePoint: false, IsCloudPlaceholder: false } info
            || !info.IsDirectory && !selectFile || path.Contains('"'))
            throw new InvalidOperationException(Texts.Find("Shell.OpenLocation.Failed"));
        var explorer = System.IO.Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.Windows), "explorer.exe");
        var native = path.Replace('/', '\\');
        Process.Start(new ProcessStartInfo(explorer, (selectFile ? "/select," : "") + $"\"{native}\""));
    }

    public void OpenSource(string url)
    {
        if (!Uri.TryCreate(url, UriKind.Absolute, out var uri) || uri.Scheme != Uri.UriSchemeHttps
            || string.IsNullOrEmpty(uri.Host)) throw new ArgumentException(Texts.Find("Shell.OpenSource.HttpsOnly"));
        Process.Start(new ProcessStartInfo(uri.AbsoluteUri) { UseShellExecute = true });
    }
}
