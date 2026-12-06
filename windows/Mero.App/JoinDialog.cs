using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Controls;

namespace Mero.App;

/// <summary>Join a group playlist: pasted by hand, or arriving from a mero://g/CODE link.</summary>
public static class JoinDialog
{
    public static async void Show(XamlRoot root, string prefill)
    {
        var link = new TextBox { Text = prefill, PlaceholderText = "https://meroapp.pages.dev/g/…" };
        var status = Ui.Text("", 13, null, "Error", 2);
        var panel = new StackPanel { Spacing = 8 };
        panel.Children.Add(link); panel.Children.Add(status);
        var dialog = new ContentDialog { Title = "Join a group playlist", Content = panel, PrimaryButtonText = "Join", CloseButtonText = "Cancel", DefaultButton = ContentDialogButton.Primary, XamlRoot = root, Background = Ui.B("Surf2") };
        dialog.PrimaryButtonClick += async (_, e) =>
        {
            var deferral = e.GetDeferral();
            try
            {
                var code = Mero.Core.Groups.GroupLink.Parse(link.Text);
                if (code == null) { status.Text = "That isn't a group link."; e.Cancel = true; }
                else
                {
                    await Services.Groups.Join(code);
                    Services.NotifyLibraryChanged();
                }
            }
            catch (Mero.Core.Groups.GroupGone) { status.Text = "That group doesn't exist any more."; e.Cancel = true; }
            catch (Exception ex) when (ex is IOException or HttpRequestException or TaskCanceledException) { status.Text = "Couldn't reach Mero. Check your connection."; e.Cancel = true; }
            finally { deferral.Complete(); }
        };
        await dialog.ShowAsync();
    }
}
