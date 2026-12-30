using System.Globalization;
using DirTome.Core.Settings;

namespace DirTome.Core.Localization;

public static class AppLocale
{
    public const string ZhTw = "zh-TW";
    public const string ZhCn = "zh-CN";
    public const string En = "en";

    // Stays zh-TW until the host applies the saved setting, so headless callers do not follow the OS culture.
    public static AppLanguage CurrentLanguage { get; private set; } = AppLanguage.ZhTw;
    public static string Current { get; private set; } = ZhTw;
    public static bool IsEnglish => Current == En;
    public static string PreferredRuleLocale => RuleLocaleFor(Current);

    public static string RuleLocaleFor(string locale) => locale == En ? En : ZhTw;

    public static string Resolve(AppLanguage language, CultureInfo? uiCulture = null)
    {
        if (language == AppLanguage.ZhTw) return ZhTw;
        if (language == AppLanguage.ZhCn) return ZhCn;
        if (language == AppLanguage.En) return En;
        var name = (uiCulture ?? CultureInfo.CurrentUICulture).Name;
        if (name.StartsWith("zh-Hans", StringComparison.OrdinalIgnoreCase)
            || name.Equals(ZhCn, StringComparison.OrdinalIgnoreCase)
            || name.Equals("zh-SG", StringComparison.OrdinalIgnoreCase)) return ZhCn;
        return name.Equals("zh", StringComparison.OrdinalIgnoreCase)
            || name.StartsWith("zh-", StringComparison.OrdinalIgnoreCase) ? ZhTw : En;
    }

    public static string SetLanguage(AppLanguage language, CultureInfo? uiCulture = null)
    {
        CurrentLanguage = language;
        return Current = Resolve(language, uiCulture);
    }

    public static void Reset() => (CurrentLanguage, Current) = (AppLanguage.ZhTw, ZhTw);

    public static string Pick(string zhTw, string zhCn, string en) => Current switch
    {
        ZhCn => zhCn,
        En => en,
        _ => zhTw
    };
}
