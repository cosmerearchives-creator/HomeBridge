using Microsoft.Win32;
using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.IO;
using System.Linq;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Media;
using System.Threading.Tasks;
using System.Threading;
using System.Reflection;
using HomeBridge.Core;

namespace HomeBridge.Desktop;

public sealed partial class MainWindow : Window
{
    private readonly List<string> _files = new();

    private readonly TextBox _find = new() { MinWidth = 120 };
    private readonly TextBox _replace = new() { MinWidth = 120 };
    private readonly TextBox _prefix = new() { MinWidth = 120 };
    private readonly TextBox _suffix = new() { MinWidth = 120 };
    private readonly ListView _preview = new() { MinHeight = 250 };
    private IReadOnlyList<RenamePlan> _lastBatch = Array.Empty<RenamePlan>();
    private readonly List<(string Name, string Path)> _apps = new();
    private readonly ListBox _appsList = new();

    private readonly TextBlock _updateStatus = new() { Text = "Updates have not been checked.", TextWrapping = TextWrapping.Wrap };
    private readonly UpdateClient _updater = new();
    private readonly SemaphoreSlim _updateGate = new(1);
    private readonly Button _installUpdate = new() { Content = "Download and install update", IsEnabled = false, Padding = new Thickness(14, 7, 14, 7) };
    private UpdateRelease? _availableUpdate;
    private static string CurrentVersion => typeof(App).Assembly.GetCustomAttribute<AssemblyInformationalVersionAttribute>()!.InformationalVersion.Split('+')[0];

    private readonly CancellationTokenSource _closing = new();

    public MainWindow()
    {
        _settings = _store.Load();
        _identity = Identity.Load(_store);
        _network = new(_store, _settings, _identity);
        _network.ConfirmNearbyPairing = (prompt, ct) => PairingDialog.Confirm(this, prompt, ct);
        _network.EnablePairingPrompts();
        _network.ChooseReceiveFolder = ChooseReceiveFolder;
        _network.ReceiveStatus = message => Dispatcher.BeginInvoke(new Action(() => _receiveStatus.Text = message));
        Title = "HomeBridge";
        Width = 1150;
        Height = 780;
        MinWidth = 760;
        MinHeight = 540;
        SetResourceReference(BackgroundProperty, "Paper");
        SetResourceReference(ForegroundProperty, "Ink");
        FontFamily = new FontFamily("Segoe UI");
        FontSize = 14;
        var tabs = new TabControl();
        tabs.Items.Add(Tab("Overview", Overview()));
        tabs.Items.Add(Tab("Devices", DevicesPage()));
        tabs.Items.Add(Tab("Files", FilesPage()));
        tabs.Items.Add(Tab("Bulk Rename", RenamePage()));
        tabs.Items.Add(Tab("Application Launcher", AppPage()));
        tabs.Items.Add(Tab("Settings", SettingsPage()));

        var shell = new DockPanel();
        var header = new DockPanel { LastChildFill = false, Margin = new Thickness(24, 12, 24, 12) };
        var brand = new TextBlock { Text = "HomeBridge", FontFamily = new FontFamily("Georgia"), FontSize = 32 };
        header.Children.Add(brand);
        var version = new TextBlock { Text = CurrentVersion, VerticalAlignment = VerticalAlignment.Center };
        DockPanel.SetDock(version, Dock.Right);
        header.Children.Add(version);
        var masthead = new Border { Child = header, BorderThickness = new Thickness(0, 0, 0, 1) };
        masthead.SetResourceReference(Border.BackgroundProperty, "Surface");
        masthead.SetResourceReference(Border.BorderBrushProperty, "Line");
        DockPanel.SetDock(masthead, Dock.Top);
        shell.Children.Add(masthead);
        shell.Children.Add(tabs);
        Content = shell;
        ConfigureLifetime(tabs);
        Loaded += async (_, _) => { try { _network.Start(); RefreshPeers(); await Discover(); } catch (Exception ex) { _networkStatus.Text = ex.Message; } if (_settings.AutomaticUpdateChecks) await CheckUpdates(true); };
    }

    private static TabItem Tab(string header, UIElement content) => new() { Header = header, Content = content };
    private static TextBlock Label(string value) => new() { Text = value, Margin = new Thickness(0, 7, 10, 5), FontSize = 14 };
    private static Button Action(string text, Action action)
    {
        var button = new Button { Content = text, Padding = new Thickness(14, 7, 14, 7), Margin = new Thickness(0, 4, 10, 4) };
        button.Click += (_, _) => { try { action(); } catch (Exception ex) { MessageBox.Show(ex.Message, "HomeBridge", MessageBoxButton.OK, MessageBoxImage.Warning); } };
        return button;
    }
    private static WrapPanel Row(params UIElement[] items)
    {
        var row = new WrapPanel();
        foreach (var item in items) row.Children.Add(item);
        return row;
    }
    private UIElement Overview() => new StackPanel { Margin = new Thickness(28), Children = {
        new TextBlock { Text = "Your local workspace", FontFamily = new FontFamily("Georgia"), FontSize = 32, Margin = new Thickness(0, 0, 0, 14) },
        new TextBlock { Text = "Pair another computer in Devices, then open Files to browse shared folders and transfer files on your network.", TextWrapping = TextWrapping.Wrap, FontSize = 16 },
        new TextBlock { Text = "Use Bulk Rename to preview changes before renaming files, or open Application Launcher to start a local program.", TextWrapping = TextWrapping.Wrap, FontSize = 16, Margin = new Thickness(0, 12, 0, 0) }
    } };

    private UIElement RenamePage()
    {
        var page = new DockPanel { Margin = new Thickness(18) };
        var top = new StackPanel();
        DockPanel.SetDock(top, Dock.Top);
        top.Children.Add(Label("Rename local files — extensions are preserved"));
        top.Children.Add(Row(Action("Choose files…", SelectFiles), Action("Clear", () => { _files.Clear(); _preview.ItemsSource = null; })));
        top.Children.Add(Row(Label("Find"), _find, Label("Replace"), _replace));
        top.Children.Add(Row(Label("Prefix"), _prefix, Label("Suffix"), _suffix));
        top.Children.Add(Row(Action("Preview", RefreshPreview), Action("Apply rename", ApplyRename), Action("Undo last batch", UndoRename)));
        page.Children.Add(top);
        _preview.Margin = new Thickness(0, 18, 0, 0);
        var view = new GridView();
        view.Columns.Add(new GridViewColumn { Header = "Original", DisplayMemberBinding = new System.Windows.Data.Binding(nameof(RenamePlan.Original)), Width = 395 });
        view.Columns.Add(new GridViewColumn { Header = "New", DisplayMemberBinding = new System.Windows.Data.Binding(nameof(RenamePlan.Destination)), Width = 395 });
        _preview.View = view;
        page.Children.Add(_preview);
        return page;
    }
    private void SelectFiles()
    {
        var dialog = new OpenFileDialog { Multiselect = true, Title = "Choose files to rename" };
        if (dialog.ShowDialog() == true)
        {
            foreach (var file in dialog.FileNames)
                if (!_files.Contains(file, StringComparer.OrdinalIgnoreCase)) _files.Add(file);
            RefreshPreview();
        }
    }
    private IReadOnlyList<RenamePlan> CreatePreview() =>
        RenameEngine.Preview(_files, new RenameRule(_find.Text, _replace.Text, _prefix.Text, _suffix.Text));
    private void RefreshPreview() => _preview.ItemsSource = CreatePreview();
    private void ApplyRename()
    {
        if (_files.Count == 0) return;
        var plans = CreatePreview();
        if (MessageBox.Show($"Rename {plans.Count} selected files?", "Confirm", MessageBoxButton.YesNo, MessageBoxImage.Question) != MessageBoxResult.Yes) return;
        _lastBatch = RenameEngine.Apply(plans);
        _files.Clear();
        _files.AddRange(plans.Select(p => p.Destination));
        RefreshPreview();
    }
    private void UndoRename()
    {
        if (_lastBatch.Count == 0) { MessageBox.Show("No rename batch to undo."); return; }
        RenameEngine.Undo(_lastBatch);
        _files.Clear();
        _files.AddRange(_lastBatch.Select(p => p.Original));
        _lastBatch = Array.Empty<RenamePlan>();
        RefreshPreview();
    }
    private UIElement SettingsPage()
    {
        var panel = new StackPanel { Margin = new Thickness(24) };
        panel.Children.Add(Label("Computer display name"));
        var name = new TextBox { Text = _settings.DeviceName, MaxLength = 80, MaxWidth = 400, HorizontalAlignment = HorizontalAlignment.Left };
        panel.Children.Add(name);
        panel.Children.Add(Label("Settings are stored for your Windows account in LocalAppData\\HomeBridge."));
        panel.Children.Add(Action("Save settings", () => {
            if (string.IsNullOrWhiteSpace(name.Text)) throw new InvalidDataException("Enter a computer display name.");
            _settings.DeviceName = name.Text.Trim();
            _store.Save(_settings);
            MessageBox.Show("Saved. Reopen HomeBridge to update its advertised name.");
        }));
        panel.Children.Add(Action("Toggle sharing after closing the window", ToggleTraySharing));
        panel.Children.Add(Label("HomeBridge " + CurrentVersion));
        var automatic = new CheckBox { Content = "Automatically check for updates when HomeBridge opens", IsChecked = _settings.AutomaticUpdateChecks, Margin = new Thickness(0, 14, 0, 8) };
        var previews = new CheckBox { Content = "Include preview releases", IsChecked = _settings.IncludePreviewUpdates, Margin = new Thickness(0, 0, 0, 8) };
        panel.Children.Add(automatic); panel.Children.Add(previews);
        panel.Children.Add(Action("Save update preferences", () => {
            lock (_settings) {
                var oldAutomatic = _settings.AutomaticUpdateChecks; var oldPreview = _settings.IncludePreviewUpdates;
                _settings.AutomaticUpdateChecks = automatic.IsChecked == true; _settings.IncludePreviewUpdates = previews.IsChecked == true;
                try { _store.Save(_settings); } catch { _settings.AutomaticUpdateChecks = oldAutomatic; _settings.IncludePreviewUpdates = oldPreview; throw; }
            }
            _availableUpdate = null; _installUpdate.IsEnabled = false; _updateStatus.Text = "Update preferences saved.";
        }));
        var check = new Button { Content = "Check for updates", Padding = new Thickness(14, 7, 14, 7), Margin = new Thickness(0, 10, 10, 10) };
        check.Click += async (_, _) => { check.IsEnabled = false; try { await CheckUpdates(false); } finally { check.IsEnabled = true; } };
        _installUpdate.Click += async (_, _) => await InstallUpdate();
        panel.Children.Add(Row(check, _installUpdate)); panel.Children.Add(_updateStatus);
        panel.Children.Add(new TextBlock { Text = "Updates come from the HomeBridge GitHub Releases page. Installation closes HomeBridge and clears in-session rename undo. Windows will ask for administrator approval. Your saved settings and discovery service are kept.", TextWrapping = TextWrapping.Wrap, Margin = new Thickness(0, 10, 0, 0) });
        return panel;
    }
    private async Task CheckUpdates(bool automatic)
    {
        if (!await _updateGate.WaitAsync(0)) return;
        _installUpdate.IsEnabled = false; _availableUpdate = null;
        try {
            _updateStatus.Text = "Checking for updates…";
            _availableUpdate = await _updater.Check(CurrentVersion, _settings.IncludePreviewUpdates, _closing.Token);
            _updateStatus.Text = _availableUpdate is null ? "No newer release is available." : $"HomeBridge {_availableUpdate.Tag} is available. Choose Download and install update when ready.";
            _installUpdate.IsEnabled = _availableUpdate is not null;
            if (automatic && _availableUpdate is not null && !_closing.IsCancellationRequested)
                MessageBox.Show(_updateStatus.Text + "\nOpen Settings to install it.", "HomeBridge update available");
        }
        catch (Exception ex) { if (!_closing.IsCancellationRequested) _updateStatus.Text = "Could not check for updates. " + ex.Message; }
        finally { _updateGate.Release(); }
    }
    private async Task InstallUpdate()
    {
        if (!await _updateGate.WaitAsync(0)) return;
        var release = _availableUpdate;
        _installUpdate.IsEnabled = false;
        try {
            if (release is null) return;
            if (MessageBox.Show($"Download and install HomeBridge {release.Tag}? HomeBridge will close, and in-session rename undo will be cleared. Windows will request administrator approval.", "Install update", MessageBoxButton.YesNo) != MessageBoxResult.Yes) return;
            _updateStatus.Text = "Downloading and verifying the update…";
            using var installer = await _updater.Download(release, _store.DirectoryPath, _closing.Token);
            try {
                _closing.Token.ThrowIfCancellationRequested();
                var process = Process.Start(new ProcessStartInfo(installer.Path) {
                    UseShellExecute = true, Verb = "runas", Arguments = "/SP- /NORESTART",
                    WorkingDirectory = Path.GetDirectoryName(installer.Path)!
                }) ?? throw new IOException("The installer could not be started.");
                process.Dispose(); ExitHomeBridge();
            }
            catch { installer.Delete(); throw; }
        }
        catch (System.ComponentModel.Win32Exception ex) when (ex.NativeErrorCode == 1223) { _updateStatus.Text = "Installation canceled. Your current version is still installed."; }
        catch (Exception ex) { if (!_closing.IsCancellationRequested) _updateStatus.Text = "Update not installed. " + ex.Message; }
        finally { if (!_closing.IsCancellationRequested) _installUpdate.IsEnabled = _availableUpdate is not null; _updateGate.Release(); }
    }
    private UIElement AppPage()
    {
        var panel = new StackPanel { Margin = new Thickness(24) };
        panel.Children.Add(Label("Local application launcher — remote launching is not yet migrated"));
        panel.Children.Add(Row(Action("Add EXE…", () => {
            var dialog = new OpenFileDialog { Filter = "Windows applications (*.exe)|*.exe", Title = "Select an application" };
            if (dialog.ShowDialog() == true) { _apps.Add((Path.GetFileNameWithoutExtension(dialog.FileName), dialog.FileName)); _appsList.Items.Add(dialog.FileName); }
        }), Action("Launch selected", () => {
            var index = _appsList.SelectedIndex;
            if (index < 0) return;
            Process.Start(new ProcessStartInfo(_apps[index].Path) { UseShellExecute = true });
        })));
        _appsList.MinHeight = 240;
        panel.Children.Add(_appsList);
        return panel;
    }
}
