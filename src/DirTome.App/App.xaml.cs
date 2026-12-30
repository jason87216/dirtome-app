using System.Windows;
using System.Windows.Markup;
using System.Windows.Media;
using DirTome.Core.Localization;
using DirTome.Core.Settings;

namespace DirTome.App;

public partial class App : Application
{
    protected override void OnStartup(StartupEventArgs e)
    {
        base.OnStartup(e);
        AppSettings settings;
        // 設定讀不到時先用預設值開啟，主視窗載入時會再讀一次並顯示原因。
        try { settings = new JsonSettingsStore().Load(); }
        catch (Exception) { settings = new AppSettings(); }
        ApplyLanguage(settings.Language);
        MainWindow = new MainWindow();
        MainWindow.Show();
    }

    /// <summary>就地切換語言：換掉文字資源，開著的視窗透過 DynamicResource 立即更新。</summary>
    public void ApplyLanguage(AppLanguage language)
    {
        var locale = AppLocale.SetLanguage(language);
        var merged = Resources.MergedDictionaries;
        var index = 0;
        while (!merged[index].Source.OriginalString.Contains("Resources/Strings.", StringComparison.OrdinalIgnoreCase)) index++;
        merged[index] = new ResourceDictionary { Source = new Uri($"/DirTome;component/Resources/Strings.{locale}.xaml", UriKind.Relative) };
        // 簡體中文改用簡體字型，避免缺字或混用字形。
        Resources["Font.Text"] = new FontFamily(locale == AppLocale.ZhCn ? "Segoe UI, Microsoft YaHei UI" : "Segoe UI, Microsoft JhengHei UI");
        var culture = XmlLanguage.GetLanguage(AppLocale.Current);
        foreach (Window window in Windows) window.Language = culture;
    }
}
