using System.IO;
using System.Windows;
using System.Windows.Controls;
using HomeBridge.Core;
using Microsoft.Win32;

namespace HomeBridge.Desktop;

public sealed partial class MainWindow
{
    private readonly TextBlock _receiveStatus = new() { TextWrapping = TextWrapping.Wrap };

    private async Task<string?> ChooseReceiveFolder(TrustedPeer peer, IReadOnlyList<OfferedFile> files, CancellationToken ct)
    {
        if (!Dispatcher.CheckAccess())
            return await Dispatcher.InvokeAsync(() => ChooseReceiveFolder(peer, files, ct)).Task.Unwrap();
        ct.ThrowIfCancellationRequested();
        ShowHomeBridge();
        var result = new TaskCompletionSource<string?>(TaskCreationOptions.RunContinuationsAsynchronously);
        var panel = new StackPanel { Margin = new Thickness(20) };
        var count = files.Count == 1 ? "1 file" : $"{files.Count} files";
        panel.Children.Add(new TextBlock { Text = $"{peer.Name} wants to send {count}", FontSize = 21, TextWrapping = TextWrapping.Wrap });
        panel.Children.Add(Label($"Total size  ·  {files.Sum(f => f.Size):N0} bytes"));
        panel.Children.Add(new ListBox { MaxHeight = 200, ItemsSource = files.Select(f => $"{f.Name}   ({f.Size:N0} bytes)").ToArray() });
        var profile = Environment.GetFolderPath(Environment.SpecialFolder.UserProfile);
        var inbox = Path.Combine(profile, "Downloads", "HomeBridge");
        var location = new TextBlock { Text = inbox, TextWrapping = TextWrapping.Wrap };
        panel.Children.Add(Label("Save to"));
        panel.Children.Add(location);
        panel.Children.Add(Label("Only these files will be accepted. Existing files are kept."));
        var dialog = new Window { Owner = this, Title = "Receive files", Width = 510, SizeToContent = SizeToContent.Height,
            WindowStartupLocation = WindowStartupLocation.CenterOwner, Content = panel };
        var decline = Action("Decline", dialog.Close);
        decline.IsDefault = true;
        panel.Children.Add(Row(Action("Accept", () =>
        {
            if (ct.IsCancellationRequested) return;
            if (location.Text == inbox)
            {
                SharePaths.CreateDirectory(profile, "Downloads");
                SharePaths.CreateDirectory(Path.Combine(profile, "Downloads"), "HomeBridge");
            }
            SharePaths.CheckLocal(location.Text);
            if (ContainsPath(_store.DirectoryPath, location.Text))
                throw new InvalidOperationException("Choose a folder outside HomeBridge settings.");
            if (files.Any(file => Path.Exists(SharePaths.Child(location.Text, file.Name))))
                throw new InvalidOperationException("A file with that name already exists. Choose another folder.");
            result.TrySetResult(location.Text);
            dialog.Close();
        }), Action("Choose folder…", () =>
        {
            var picker = new OpenFolderDialog { Title = "Save incoming files" };
            if (picker.ShowDialog(dialog) == true) location.Text = picker.FolderName;
        }), decline));
        dialog.Closed += (_, _) => result.TrySetResult(null);
        dialog.PreviewKeyDown += (_, e) => { if (e.Key == System.Windows.Input.Key.Escape) dialog.Close(); };
        using var cancel = ct.Register(() => Dispatcher.BeginInvoke(new Action(() => { if (dialog.IsVisible) dialog.Close(); })));
        dialog.Show();
        return await result.Task;
    }
}
