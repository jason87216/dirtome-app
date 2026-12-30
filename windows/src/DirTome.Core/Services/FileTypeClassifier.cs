using DirTome.Core.Localization;

namespace DirTome.Core.Services;

public enum FileCategory
{
    Unknown, Video, Image, Audio, Pdf, Document, Spreadsheet, Presentation, Text,
    Ebook, Archive, Config, Code, Font, Shortcut, Program, Script
}

public sealed record FileTypeInfo(FileCategory Category, string Label, bool IsSafeToDirectOpen, string? BlockOpenReason = null);

public static class FileTypeClassifier
{
    public static FileTypeInfo Classify(string fileNameOrPath)
    {
        var ext = Path.GetExtension(fileNameOrPath).TrimStart('.').ToUpperInvariant();
        string Labelled(string label) => AppLocale.IsEnglish ? $"{label} ({ext})" : $"{label}（{ext}）";
        FileTypeInfo Allowed(FileCategory category, string label) => new(category, Labelled(label), true);
        return ext switch
        {
            "MP4" or "MKV" or "AVI" or "MOV" or "WMV" or "WEBM" or "M4V" or "FLV" or "MPG" or "MPEG" => Allowed(FileCategory.Video, AppLocale.Pick("影片檔", "视频文件", "Video file")),
            "PNG" or "JPG" or "JPEG" or "GIF" or "BMP" or "WEBP" or "TIF" or "TIFF" or "HEIC" or "AVIF" or "SVG" or "ICO" => Allowed(FileCategory.Image, AppLocale.Pick("圖片檔", "图片文件", "Image file")),
            "MP3" or "WAV" or "FLAC" or "AAC" or "M4A" or "OGG" or "WMA" or "OPUS" => Allowed(FileCategory.Audio, AppLocale.Pick("音訊檔", "音频文件", "Audio file")),
            "PDF" => new(FileCategory.Pdf, AppLocale.Pick("PDF 文件", "PDF 文档", "PDF document"), true),
            "DOC" or "DOCX" => new(FileCategory.Document, AppLocale.Pick("Word 文件", "Word 文档", "Word document"), true),
            "ODT" or "RTF" => Allowed(FileCategory.Document, AppLocale.Pick("文件", "文档", "Document")),
            "XLS" or "XLSX" or "ODS" or "CSV" or "TSV" => Allowed(FileCategory.Spreadsheet, AppLocale.Pick("試算表", "电子表格", "Spreadsheet")),
            "PPT" or "PPTX" or "ODP" => Allowed(FileCategory.Presentation, AppLocale.Pick("簡報檔", "演示文稿", "Presentation")),
            "TXT" or "MD" or "LOG" => Allowed(FileCategory.Text, AppLocale.Pick("純文字檔", "纯文本文件", "Text file")),
            "EPUB" or "MOBI" or "AZW3" => Allowed(FileCategory.Ebook, AppLocale.Pick("電子書", "电子书", "E-book")),
            "ZIP" or "7Z" or "RAR" or "TAR" or "GZ" or "BZ2" or "XZ" => Allowed(FileCategory.Archive, AppLocale.Pick("壓縮檔", "压缩文件", "Archive")),
            "JSON" or "XML" or "YAML" or "YML" or "INI" or "TOML" or "CFG" or "CONF" => Allowed(FileCategory.Config, AppLocale.Pick("設定檔", "配置文件", "Settings file")),
            "HTML" or "HTM" => Allowed(FileCategory.Code, AppLocale.Pick("網頁檔", "网页文件", "Web page")),
            "CS" or "C" or "CPP" or "H" or "HPP" or "JAVA" or "CSS" or "GO" or "RS" or "SQL" => Allowed(FileCategory.Code, AppLocale.Pick("程式碼", "代码", "Source code")),
            "TTF" or "OTF" or "WOFF" or "WOFF2" => Allowed(FileCategory.Font, AppLocale.Pick("字型檔", "字体文件", "Font file")),
            "EXE" or "MSI" or "MSIX" or "APPX" or "SCR" or "COM" or "PIF" or "CPL" or "MSC" or "DLL" or "SYS"
                => new(FileCategory.Program, Labelled(AppLocale.Pick("程式或系統元件", "程序或系统组件", "Program or system file")), false, AppLocale.Pick("為避免誤執行程式，無法直接開啟這類檔案。", "为避免误运行程序，无法直接打开这类文件。", "To avoid running a program by mistake, this file cannot be opened directly.")),
            "BAT" or "CMD" or "PS1" or "VBS" or "VBE" or "JS" or "JSE" or "WSF" or "WSH" or "HTA" or "REG" or "JAR" or "SH" or "PY" or "PYW"
                => new(FileCategory.Script, Labelled(AppLocale.Pick("指令檔", "脚本文件", "Script file")), false, AppLocale.Pick("這類檔案可能會執行指令，無法直接開啟。", "这类文件可能会执行命令，无法直接打开。", "This file may run commands, so it cannot be opened directly.")),
            "LNK" or "URL" => new(FileCategory.Shortcut, AppLocale.Pick("捷徑", "快捷方式", "Shortcut"), true, null),
            _ => new(FileCategory.Unknown, "", false, AppLocale.Pick("無法辨識檔案類型，無法直接開啟。", "无法识别文件类型，无法直接打开。", "Unknown file type, so it cannot be opened directly."))
        };
    }
}
