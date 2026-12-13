using System.IO;
using System.Windows;
using System.Windows.Controls;
using HomeBridge.Core;

namespace HomeBridge.Desktop;

public sealed partial class MainWindow
{
    private readonly ListBox _outgoing = new() { MaxHeight = 100, SelectionMode = SelectionMode.Extended };
    private readonly ComboBox _destinations = new() { Width = 320, DisplayMemberPath = nameof(SendDestination.Label) };
    private readonly TextBlock _sendStatus = new() { TextWrapping = TextWrapping.Wrap };
    private readonly StackPanel _sendOptions = new() { Visibility = Visibility.Collapsed };
    private CancellationTokenSource? _sending;
    private CancellationTokenSource? _searching;

    private UIElement QuickSendPanel()
    {
        var panel = new StackPanel { AllowDrop = true };
        panel.Children.Add(Row(Label("Send to a PC"), Action("Add files…", () =>
        {
            var picker = new Microsoft.Win32.OpenFileDialog { Multiselect = true };
            if (picker.ShowDialog(this) == true) StageSend(picker.FileNames);
        }), Label("Drop files or folders here")));
        panel.Background = System.Windows.Media.Brushes.Transparent;
        panel.PreviewDragOver += (_, e) =>
        {
            e.Effects = e.Data.GetDataPresent(DataFormats.FileDrop) ? DragDropEffects.Copy : DragDropEffects.None;
            e.Handled = true;
        };
        panel.Drop += (_, e) =>
        {
            e.Handled = true;
            try
            {
                if (e.Data.GetData(DataFormats.FileDrop) is string[] paths) StageSend(paths);
            }
            catch (Exception ex) { _sendStatus.Text = ex.Message; }
        };
        _sendOptions.Children.Add(_outgoing);
        _sendOptions.Children.Add(Row(_destinations,
            NetworkAction("Refresh PCs", () => FindDestinations(true), _sendStatus),
            NetworkAction("Send…", async () =>
            {
                if (_destinations.SelectedItem is not SendDestination target)
                    throw new InvalidOperationException("Choose a paired PC and folder.");
                await SendQueued(target.Peer, target.Folder.Share, "", target.Folder.Name, _sendStatus, _closing.Token);
            }, _sendStatus),
            Action("Remove selected", () =>
            {
                if (_sending != null) return;
                _pendingExplorerSend.ExceptWith(_outgoing.SelectedItems.Cast<string>().ToArray());
                RefreshQueue();
            }),
            Action("Cancel send", () => _sending?.Cancel())));
        panel.Children.Add(_sendOptions);
        panel.Children.Add(_sendStatus);
        return panel;
    }

    private void StageSend(string[] paths)
    {
        var first = _pendingExplorerSend.Count == 0;
        var fullPaths = paths.Select(Path.GetFullPath).ToArray();
        _pendingExplorerSend.UnionWith(fullPaths);
        RefreshQueue();
        _outgoing.BringIntoView();
        if (first && _pendingExplorerSend.Count > 0) _ = FindDestinations(false);
    }

    private void RefreshQueue()
    {
        _outgoing.ItemsSource = _pendingExplorerSend.ToArray();
        _sendOptions.Visibility = _pendingExplorerSend.Count > 0 ? Visibility.Visible : Visibility.Collapsed;
        if (_pendingExplorerSend.Count == 0)
        {
            _searching?.Cancel();
            _destinations.Items.Clear();
            _sendStatus.Text = "";
        }
    }

    private async Task FindDestinations(bool refresh)
    {
        if (_sending != null) return;
        _searching?.Cancel();
        using var search = CancellationTokenSource.CreateLinkedTokenSource(_closing.Token);
        _searching = search;
        _destinations.Items.Clear();
        _sendStatus.Text = "Finding upload folders on paired PCs…";
        try
        {
            if (refresh) await Discover();
            search.Token.ThrowIfCancellationRequested();
            TrustedPeer[] peers;
            lock (_settings) peers = _settings.Peers.ToArray();
            using var slots = new SemaphoreSlim(4);
            await Task.WhenAll(peers.Select(async peer =>
            {
                await slots.WaitAsync(search.Token);
                try
                {
                    var roots = await _network.Browse(peer, default, "", search.Token);
                    search.Token.ThrowIfCancellationRequested();
                    foreach (var target in SendDestination.FromRoots(peer, roots))
                        _destinations.Items.Add(target);
                }
                catch (Exception ex) when (ex is IOException or System.Net.Sockets.SocketException
                    or System.Security.Authentication.AuthenticationException or OperationCanceledException) { }
                finally { slots.Release(); }
            }));
            search.Token.ThrowIfCancellationRequested();
            if (_destinations.Items.Count == 1) _destinations.SelectedIndex = 0;
            _sendStatus.Text = peers.Length == 0 ? "Pair a PC in Devices, then refresh here."
                : _destinations.Items.Count == 0 ? "Open HomeBridge on the receiving PC, allow uploads to a folder in Files, then refresh here."
                : _destinations.Items.Count == 1 ? "Check the destination, then choose Send."
                : "Choose a PC and folder, or open a subfolder below.";
        }
        catch (OperationCanceledException) when (search.IsCancellationRequested) { }
        catch (Exception ex) { if (!search.IsCancellationRequested) _sendStatus.Text = ex.Message; }
        finally { if (_searching == search) _searching = null; }
    }

    private async Task SendQueued(TrustedPeer peer, Guid share, string path, string folder, TextBlock status, CancellationToken ct)
    {
        if (_sending != null) throw new InvalidOperationException("A send is already in progress.");
        var sources = _pendingExplorerSend.ToArray();
        if (sources.Length == 0) throw new InvalidOperationException("Add files or folders first.");
        using var send = CancellationTokenSource.CreateLinkedTokenSource(ct);
        _sending = send;
        _destinations.IsEnabled = false;
        try
        {
            var count = sources.Length == 1 ? "1 item" : $"{sources.Length} items";
            var prompt = $"Send {count} to {peer.Name} ({peer.Address})?\n{Join(folder, path)}\n\n"
                + string.Join("\n", sources.Take(5)) + (sources.Length > 5 ? $"\n… and {sources.Length - 5} more" : "");
            if (MessageBox.Show(this, prompt, "Confirm transfer", MessageBoxButton.YesNo,
                MessageBoxImage.Question, MessageBoxResult.No) != MessageBoxResult.Yes) return;
            _searching?.Cancel();
            status.Text = $"Sending to {peer.Name}…";
            await UploadPaths(peer, sources, share, path, status, send.Token, source =>
            {
                _pendingExplorerSend.Remove(source);
                RefreshQueue();
            });
        }
        finally
        {
            _sending = null;
            _destinations.IsEnabled = true;
        }
    }
}
