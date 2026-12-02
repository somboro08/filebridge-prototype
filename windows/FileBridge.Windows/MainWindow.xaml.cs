using System.Collections.ObjectModel;
using System.Diagnostics;
using System.Net;
using System.Net.NetworkInformation;
using System.Net.Sockets;
using System.Security.Cryptography;
using System.Text;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Media.Imaging;
using QRCoder;
using Windows.ApplicationModel.DataTransfer;
using Windows.Storage;
using Windows.Storage.Pickers;
using Windows.Storage.Streams;
using Windows.System;

namespace FileBridge.Windows;

public sealed partial class MainWindow : Window
{
    private const int Port = 47821;
    private const int DiscoveryPort = 47822;
    private static readonly TimeSpan SessionLifetime = TimeSpan.FromMinutes(30);

    private readonly TransferStore _store;
    private readonly ObservableCollection<FileCategory> _categories = new();
    private readonly ObservableCollection<OutboxItem> _outbox = new();
    private readonly ObservableCollection<HistoryItem> _history = new();

    private TransferServer? _server;
    private UdpClient? _discoverySocket;
    private DispatcherTimer? _refreshTimer;
    private string _token = string.Empty;
    private string _localIp = "127.0.0.1";
    private long _expiresAtTicks;

    public MainWindow()
    {
        InitializeComponent();

        var root = Path.Combine(
            Environment.GetFolderPath(Environment.SpecialFolder.MyDocuments),
            "FileBridge");
        _store = new TransferStore(root);

        CategoryList.ItemsSource = _categories;
        OutboxList.ItemsSource = _outbox;
        HistoryList.ItemsSource = _history;

        Activated += async (_, _) => await StartSessionAsync();
        Closed += OnClosed;
    }

    private async void NewSessionButton_Click(object sender, RoutedEventArgs e)
    {
        await StopSessionAsync();
        await StartSessionAsync();
    }

    private async Task StartSessionAsync()
    {
        if (_server is not null) return;

        _token = Convert.ToHexString(RandomNumberGenerator.GetBytes(32));
        ExtendSession();
        _localIp = GetLocalIPv4() ?? "127.0.0.1";

        SessionStateText.Text = "Démarrage du serveur…";
        SessionProgress.IsIndeterminate = true;
        StatusText.Text = "Même réseau Wi‑Fi requis. La session est prolongée à chaque transfert.";

        try
        {
            var server = new TransferServer(_store, _token, Environment.MachineName) { Port = Port };
            server.OnAuthenticated = ExtendSession;
            await server.StartAsync();
            _server = server;

            var url = $"http://{_localIp}:{Port}";
            PairingUrlText.Text = url;

            // Le token n'apparait que dans le QR code (scan physique), jamais dans l'URL.
            var payload =
                $"filebridge://pair?url={Uri.EscapeDataString(url)}" +
                $"&token={_token}" +
                $"&name={Uri.EscapeDataString(Environment.MachineName)}";
            await SetQrCodeAsync(payload);

            StartDiscoveryResponder();
            StartRefreshTimer();
            RefreshAll();

            SessionStateText.Text = "Prêt — scannez le QR code avec FileBridge Android";
            SessionProgress.IsIndeterminate = false;
            StatusText.Text = "Le code de session est transmis uniquement par le QR code.";
        }
        catch (Exception ex)
        {
            _server = null;
            SessionProgress.IsIndeterminate = false;
            SessionStateText.Text = "Impossible de démarrer";
            StatusText.Text = $"Erreur : {ex.Message}";
        }
    }

    private void ExtendSession() =>
        Interlocked.Exchange(ref _expiresAtTicks, DateTimeOffset.UtcNow.Add(SessionLifetime).UtcTicks);

    private async Task SetQrCodeAsync(string payload)
    {
        try
        {
            using var generator = new QRCodeGenerator();
            using var data = generator.CreateQrCode(payload, QRCodeGenerator.ECCLevel.Q);
            var png = new PngByteQRCode(data).GetGraphic(8);

            using var stream = new InMemoryRandomAccessStream();
            using (var writer = new DataWriter(stream.GetOutputStreamAt(0)))
            {
                writer.WriteBytes(png);
                await writer.StoreAsync();
                await writer.FlushAsync();
            }

            stream.Seek(0);
            var bitmap = new BitmapImage();
            await bitmap.SetSourceAsync(stream);
            QrCodeImage.Source = bitmap;
        }
        catch
        {
            StatusText.Text = "QR code indisponible ; utilisez l'adresse affichée.";
        }
    }

    private void StartDiscoveryResponder()
    {
        try
        {
            var socket = new UdpClient();
            socket.Client.SetSocketOption(SocketOptionLevel.Socket, SocketOptionName.ReuseAddress, true);
            socket.Client.Bind(new IPEndPoint(IPAddress.Any, DiscoveryPort));
            socket.EnableBroadcast = true;
            _discoverySocket = socket;

            _ = Task.Run(async () =>
            {
                while (true)
                {
                    try
                    {
                        var request = await socket.ReceiveAsync().ConfigureAwait(false);
                        if (Encoding.UTF8.GetString(request.Buffer) != "FILEBRIDGE_DISCOVER") continue;

                        // Jamais de token dans la decouverte : uniquement l'adresse.
                        var offer = $"FILEBRIDGE_OFFER|http://{_localIp}:{Port}|{Environment.MachineName}";
                        var response = Encoding.UTF8.GetBytes(offer);
                        await socket.SendAsync(response, response.Length, request.RemoteEndPoint).ConfigureAwait(false);
                    }
                    catch
                    {
                        break;
                    }
                }
            });
        }
        catch (SocketException)
        {
            StatusText.Text = "QR actif ; découverte réseau indisponible sur ce PC.";
        }
    }

    private void StartRefreshTimer()
    {
        if (_refreshTimer is not null) return;
        _refreshTimer = new DispatcherTimer { Interval = TimeSpan.FromSeconds(2) };
        _refreshTimer.Tick += (_, _) => RefreshAll();
        _refreshTimer.Start();
    }

    private void RefreshAll()
    {
        try
        {
            RefreshCategories();
            RefreshOutbox();
            RefreshHistory();
            UpdateTransferStatus();
        }
        catch
        {
            // Le dossier peut etre verrouille ponctuellement : on reessaiera.
        }

        if (_server is not null && DateTimeOffset.UtcNow.UtcTicks > Interlocked.Read(ref _expiresAtTicks))
        {
            SessionStateText.Text = "Session expirée";
            StatusText.Text = "Cliquez sur « Nouveau transfert » pour créer une nouvelle session.";
            _ = StopSessionAsync();
        }
    }

    private void RefreshCategories()
    {
        var groups = _store.ListInbox()
            .Select(f => new TransferFile(f.Name, f.Size))
            .GroupBy(f => CategoryFor(f.Name))
            .OrderBy(g => g.Key)
            .ToList();

        _categories.Clear();
        foreach (var group in groups)
            _categories.Add(new FileCategory(group.Key, group.ToList()));
    }

    private void RefreshOutbox()
    {
        _outbox.Clear();
        foreach (var entry in _store.ListOutbox())
            _outbox.Add(new OutboxItem(entry.Id, entry.Name, FormatSize(entry.Size)));

        OutboxEmptyText.Visibility = _outbox.Count == 0 ? Visibility.Visible : Visibility.Collapsed;
    }

    private void RefreshHistory()
    {
        _history.Clear();
        foreach (var entry in _store.ListHistory())
        {
            _history.Add(new HistoryItem(
                entry.Name,
                FormatSize(entry.Size),
                entry.CreatedAt.ToLocalTime().ToString("dd/MM HH:mm")));
        }

        HistoryEmptyText.Visibility = _history.Count == 0 ? Visibility.Visible : Visibility.Collapsed;
    }

    private void UpdateTransferStatus()
    {
        var active = _store.ListActiveUploads();
        if (active.Count == 0)
        {
            TransferStatusText.Text = "Aucun transfert en cours.";
            return;
        }

        var received = active.Sum(u => u.Received);
        var total = active.Sum(u => u.Size);
        TransferStatusText.Text =
            $"{active.Count} transfert(s) en cours · {FormatSize(received)} / {FormatSize(total)}";
    }

    private async Task StopSessionAsync()
    {
        _refreshTimer?.Stop();
        _refreshTimer = null;

        var socket = _discoverySocket;
        _discoverySocket = null;
        try { socket?.Dispose(); } catch { }

        var server = _server;
        _server = null;
        if (server is not null) await server.StopAsync();

        _token = string.Empty;
    }

    private void OnClosed(object sender, WindowEventArgs args)
    {
        _refreshTimer?.Stop();
        try { _discoverySocket?.Dispose(); } catch { }

        var server = _server;
        _server = null;
        if (server is not null) _ = server.StopAsync();
    }

    private async void SendFilesButton_Click(object sender, RoutedEventArgs e)
    {
        var picker = new FileOpenPicker
        {
            ViewMode = PickerViewMode.List,
            SuggestedStartLocation = PickerLocationId.DocumentsLibrary,
        };
        picker.FileTypeFilter.Add("*");

        var hwnd = WinRT.Interop.WindowNative.GetWindowHandle(this);
        WinRT.Interop.InitializeWithWindow.Initialize(picker, hwnd);

        var files = await picker.PickMultipleFilesAsync();
        if (files is null || files.Count == 0) return;

        var added = 0;
        foreach (var file in files)
        {
            try
            {
                _store.AddToOutbox(file.Path);
                added++;
            }
            catch
            {
                // Fichier inaccessible ou trop volumineux : ignore.
            }
        }

        RefreshOutbox();
        StatusText.Text = $"{added} fichier(s) ajouté(s) à la file d'envoi.";
    }

    private void RemoveOutboxButton_Click(object sender, RoutedEventArgs e)
    {
        if (sender is FrameworkElement { Tag: string id })
        {
            _store.RemoveFromOutbox(id);
            RefreshOutbox();
        }
    }

    private void Outbox_DragOver(object sender, DragEventArgs e)
    {
        if (!e.DataView.Contains(StandardDataFormats.StorageItems)) return;
        e.AcceptedOperation = DataPackageOperation.Copy;
        e.DragUIOverride.Caption = "Ajouter à la file d'envoi";
        e.DragUIOverride.IsCaptionVisible = true;
    }

    private async void Outbox_Drop(object sender, DragEventArgs e)
    {
        if (!e.DataView.Contains(StandardDataFormats.StorageItems)) return;

        var items = await e.DataView.GetStorageItemsAsync();
        var added = 0;
        foreach (var item in items)
        {
            if (item is not StorageFile file) continue;
            try
            {
                _store.AddToOutbox(file.Path);
                added++;
            }
            catch
            {
                // Dossier ou fichier non lisible : ignore.
            }
        }

        RefreshOutbox();
        StatusText.Text = $"{added} fichier(s) ajouté(s) à la file d'envoi.";
    }

    private void OpenFolderButton_Click(object sender, RoutedEventArgs e)
    {
        try
        {
            Process.Start(new ProcessStartInfo
            {
                FileName = _store.Inbox,
                UseShellExecute = true,
            });
        }
        catch (Exception ex)
        {
            StatusText.Text = $"Impossible d'ouvrir le dossier : {ex.Message}";
        }
    }

    private void CopyUrlButton_Click(object sender, RoutedEventArgs e)
    {
        var package = new DataPackage();
        package.SetText(PairingUrlText.Text ?? string.Empty);
        Clipboard.SetContent(package);
        StatusText.Text = "Adresse copiée dans le presse-papiers.";
    }

    private async void WifiSettingsButton_Click(object sender, RoutedEventArgs e)
    {
        await Launcher.LaunchUriAsync(new Uri("ms-settings:network-wifi"));
    }

    private static string CategoryFor(string name)
    {
        var extension = Path.GetExtension(name).ToLowerInvariant();
        if (new[] { ".jpg", ".jpeg", ".png", ".gif", ".webp", ".heic" }.Contains(extension)) return "Images";
        if (new[] { ".mp4", ".mov", ".mkv", ".webm" }.Contains(extension)) return "Vidéos";
        if (new[] { ".mp3", ".wav", ".m4a", ".flac", ".ogg" }.Contains(extension)) return "Audio";
        if (new[] { ".pdf", ".doc", ".docx", ".txt", ".xlsx", ".pptx" }.Contains(extension)) return "Documents";
        if (new[] { ".zip", ".rar", ".7z", ".tar", ".gz" }.Contains(extension)) return "Archives";
        return "Autres";
    }

    private static string FormatSize(long bytes)
    {
        if (bytes >= 1L << 30) return $"{bytes / (double)(1L << 30):0.0} Go";
        if (bytes >= 1L << 20) return $"{bytes / (double)(1L << 20):0.0} Mo";
        if (bytes >= 1L << 10) return $"{bytes / 1024.0:0.0} Ko";
        return $"{bytes} o";
    }

    private static string? GetLocalIPv4()
    {
        try
        {
            var candidates = NetworkInterface.GetAllNetworkInterfaces()
                .Where(n => n.OperationalStatus == OperationalStatus.Up)
                .Where(n => n.NetworkInterfaceType is NetworkInterfaceType.Wireless80211
                    or NetworkInterfaceType.Ethernet
                    or NetworkInterfaceType.GigabitEthernet)
                .Where(n => !IsVirtualAdapter(n))
                .SelectMany(n => n.GetIPProperties().UnicastAddresses)
                .Select(a => a.Address)
                .Where(a => a.AddressFamily == AddressFamily.InterNetwork && !IPAddress.IsLoopback(a))
                .ToList();

            return candidates.FirstOrDefault(IsPrivateAddress)?.ToString()
                ?? candidates.FirstOrDefault()?.ToString();
        }
        catch
        {
            return null;
        }
    }

    private static bool IsVirtualAdapter(NetworkInterface adapter)
    {
        var description = adapter.Description ?? string.Empty;
        return description.Contains("Virtual", StringComparison.OrdinalIgnoreCase)
            || description.Contains("Hyper-V", StringComparison.OrdinalIgnoreCase)
            || description.Contains("VMware", StringComparison.OrdinalIgnoreCase)
            || description.Contains("VirtualBox", StringComparison.OrdinalIgnoreCase)
            || description.Contains("WSL", StringComparison.OrdinalIgnoreCase)
            || description.Contains("TAP-", StringComparison.OrdinalIgnoreCase)
            || description.Contains("Tailscale", StringComparison.OrdinalIgnoreCase)
            || description.Contains("ZeroTier", StringComparison.OrdinalIgnoreCase)
            || description.Contains("Loopback", StringComparison.OrdinalIgnoreCase);
    }

    private static bool IsPrivateAddress(IPAddress address)
    {
        var bytes = address.GetAddressBytes();
        return bytes[0] == 10
            || (bytes[0] == 192 && bytes[1] == 168)
            || (bytes[0] == 172 && bytes[1] >= 16 && bytes[1] <= 31);
    }

    private sealed record TransferFile(string Name, long Size)
    {
        public string SizeLabel => FormatSize(Size);
    }

    private sealed record FileCategory(string Title, List<TransferFile> Files)
    {
        public string Summary => $"{Files.Count} fichier(s) · {FormatSize(Files.Sum(f => f.Size))}";
    }

    private sealed record OutboxItem(string Id, string Name, string SizeLabel);

    private sealed record HistoryItem(string Name, string SizeLabel, string DateLabel);
}
