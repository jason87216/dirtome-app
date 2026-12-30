using System.Windows;
using System.Windows.Controls;
using System.Windows.Markup;
using DirTome.Core.Localization;

namespace DirTome.App.Views;

public partial class NamePromptDialog : Window
{
    /// <param name="selectionLength">開啟時從開頭選取的字數；省略時全選。</param>
    public NamePromptDialog(string title, string initialName, int? selectionLength = null)
    {
        Language = XmlLanguage.GetLanguage(AppLocale.Current);
        InitializeComponent();
        Title = title;
        NameBox.Text = initialName;
        Loaded += (_, _) =>
        {
            NameBox.Focus();
            NameBox.Select(0, selectionLength ?? NameBox.Text.Length);
        };
    }

    public string EnteredName => NameBox.Text;

    private void NameChanged(object sender, TextChangedEventArgs e) =>
        ConfirmButton.IsEnabled = !string.IsNullOrWhiteSpace(NameBox.Text);

    private void ConfirmClick(object sender, RoutedEventArgs e) => DialogResult = true;
}
