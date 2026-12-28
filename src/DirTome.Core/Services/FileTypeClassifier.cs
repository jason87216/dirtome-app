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
        FileTypeInfo Allowed(FileCategory category, string label) => new(category, $"{label}（{ext}）", true);
        return ext switch
        {
            "MP4" or "MKV" or "AVI" or "MOV" or "WMV" or "WEBM" or "M4V" or "FLV" or "MPG" or "MPEG" => Allowed(FileCategory.Video, "影片檔"),
            "PNG" or "JPG" or "JPEG" or "GIF" or "BMP" or "WEBP" or "TIF" or "TIFF" or "HEIC" or "AVIF" or "SVG" or "ICO" => Allowed(FileCategory.Image, "圖片檔"),
            "MP3" or "WAV" or "FLAC" or "AAC" or "M4A" or "OGG" or "WMA" or "OPUS" => Allowed(FileCategory.Audio, "音訊檔"),
            "PDF" => new(FileCategory.Pdf, "PDF 文件", true),
            "DOC" or "DOCX" => new(FileCategory.Document, "Word 文件", true),
            "ODT" or "RTF" => Allowed(FileCategory.Document, "文件"),
            "XLS" or "XLSX" or "ODS" or "CSV" or "TSV" => Allowed(FileCategory.Spreadsheet, "試算表"),
            "PPT" or "PPTX" or "ODP" => Allowed(FileCategory.Presentation, "簡報檔"),
            "TXT" or "MD" or "LOG" => Allowed(FileCategory.Text, "純文字檔"),
            "EPUB" or "MOBI" or "AZW3" => Allowed(FileCategory.Ebook, "電子書"),
            "ZIP" or "7Z" or "RAR" or "TAR" or "GZ" or "BZ2" or "XZ" => Allowed(FileCategory.Archive, "壓縮檔"),
            "JSON" or "XML" or "YAML" or "YML" or "INI" or "TOML" or "CFG" or "CONF" => Allowed(FileCategory.Config, "設定檔"),
            "HTML" or "HTM" => Allowed(FileCategory.Code, "網頁檔"),
            "CS" or "C" or "CPP" or "H" or "HPP" or "JAVA" or "CSS" or "GO" or "RS" or "SQL" => Allowed(FileCategory.Code, "程式碼"),
            "TTF" or "OTF" or "WOFF" or "WOFF2" => Allowed(FileCategory.Font, "字型檔"),
            "EXE" or "MSI" or "MSIX" or "APPX" or "SCR" or "COM" or "PIF" or "CPL" or "MSC" or "DLL" or "SYS"
                => new(FileCategory.Program, $"程式或系統元件（{ext}）", false, "為避免誤執行程式，無法直接開啟這類檔案。"),
            "BAT" or "CMD" or "PS1" or "VBS" or "VBE" or "JS" or "JSE" or "WSF" or "WSH" or "HTA" or "REG" or "JAR" or "SH" or "PY" or "PYW"
                => new(FileCategory.Script, $"指令檔（{ext}）", false, "這類檔案可能會執行指令，無法直接開啟。"),
            "LNK" or "URL" => new(FileCategory.Shortcut, "捷徑", true, null),
            _ => new(FileCategory.Unknown, "", false, "無法辨識檔案類型，無法直接開啟。")
        };
    }
}
