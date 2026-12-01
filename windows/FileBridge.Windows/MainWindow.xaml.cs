using System.Collections.ObjectModel;
using System.Net;
using System.Net.NetworkInformation;
using System.Net.Sockets;
using System.Security.Cryptography;
using System.Text;
using System.Text.Json;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Media.Imaging;
using QRCoder;
using Windows.Storage.Streams;
using Windows.System;

namespace FileBridge.Windows;

public sealed partial class MainWindow : Window
{
    private const int Port = 47821;
    private const long MaxFileBytes = 2L * 1024 * 1024 * 1024;
    private static readonly TimeSpan SessionLifetime = TimeSpan.FromMinutes(10);
    private readonly string _transferFolder = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.MyDocuments), "FileBridge", "Transfers");
    private readonly ObservableCollection<FileCategory> _categories = new();
    private HttpListener? _listener;
    private UdpClient? _discoverySocket;
    private string _token = string.Empty;
    private string _pairingCode = string.Empty;
    private DateTimeOffset _expiresAt;

    public MainWindow()
    {
        InitializeComponent();
        CategoryList.ItemsSource = _categories;
        Activated += async (_, _) => await StartSessionAsync();
        Closed += (_, _) => StopSession();
    }

    private async void NewSessionButton_Click(object sender, RoutedEventArgs e) { StopSession(); await StartSessionAsync(); }

    private async Task StartSessionAsync()
    {
        if (_listener is not null) return;
        Directory.CreateDirectory(_transferFolder);
        _token = Convert.ToHexString(RandomNumberGenerator.GetBytes(32));
        _expiresAt = DateTimeOffset.UtcNow.Add(SessionLifetime);
        SessionStateText.Text = "Connexion sécurisée en préparation";
        StatusText.Text = "Utilisez le Wi‑Fi direct ou le même réseau Wi‑Fi. La session expire dans 10 minutes.";
        SessionProgress.IsIndeterminate = true;
        var ip = GetLocalIPv4() ?? "127.0.0.1";
        _listener = new HttpListener(); _listener.Prefixes.Add($"http://+:{Port}/");
        try
        {
            _listener.Start();
            PairingUrlText.Text = $"http://{ip}:{Port}/?token={_token}";
            _pairingCode = $"filebridge://pair?url={Uri.EscapeDataString(PairingUrlText.Text)}&token={_token}";
            _ = SetQrCodeAsync(_pairingCode);
            StartDiscoveryResponder();
            SessionStateText.Text = "Prêt — scannez ou ouvrez cette adresse sur Android";
            SessionProgress.IsIndeterminate = false;
            _ = Task.Run(ListenLoopAsync);
            RefreshCategories();
        }
        catch (HttpListenerException ex)
        {
            _listener = null;
            SessionStateText.Text = "Impossible de démarrer";
            StatusText.Text = ex.ErrorCode == 5
                ? $"Accès refusé au port {Port}. Exécutez une fois scripts/add-urlacl.ps1 en administrateur, puis réessayez."
                : ex.Message;
        }
        await Task.CompletedTask;
    }

    private async Task SetQrCodeAsync(string payload)
    {
        using var generator = new QRCodeGenerator();
        using var data = generator.CreateQrCode(payload, QRCodeGenerator.ECCLevel.Q);
        var png = new PngByteQRCode(data).GetGraphic(8);
        using var stream = new InMemoryRandomAccessStream();
        using var writer = new DataWriter(stream.GetOutputStreamAt(0));
        writer.WriteBytes(png);
        await writer.StoreAsync();
        await writer.FlushAsync();
        stream.Seek(0);
        var bitmap = new BitmapImage();
        await bitmap.SetSourceAsync(stream);
        QrCodeImage.Source = bitmap;
    }

    private async void WifiSettingsButton_Click(object sender, RoutedEventArgs e)
    {
        await Launcher.LaunchUriAsync(new Uri("ms-settings:network-wifi"));
    }

    private void StopSession() { try { _listener?.Stop(); _discoverySocket?.Dispose(); } catch { } _listener = null; _discoverySocket = null; _token = string.Empty; _pairingCode = string.Empty; }

    private void StartDiscoveryResponder()
    {
        try
        {
            _discoverySocket = new UdpClient(47822) { EnableBroadcast = true };
            _ = Task.Run(async () =>
            {
                while (_discoverySocket is not null)
                {
                    var request = await _discoverySocket.ReceiveAsync();
                    if (Encoding.UTF8.GetString(request.Buffer) != "FILEBRIDGE_DISCOVER") continue;
                    var response = Encoding.UTF8.GetBytes($"FILEBRIDGE_OFFER|{_pairingCode}");
                    await _discoverySocket.SendAsync(response, response.Length, request.RemoteEndPoint);
                }
            });
        }
        catch (SocketException) { StatusText.Text = "QR actif ; découverte réseau indisponible sur ce PC."; }
    }

    private async Task ListenLoopAsync()
    {
        while (_listener?.IsListening == true && DateTimeOffset.UtcNow < _expiresAt)
        {
            try { var context = await _listener.GetContextAsync(); _ = Task.Run(() => HandleAsync(context)); } catch { break; }
        }
        _ = DispatcherQueue.TryEnqueue(() => { SessionStateText.Text = "Session expirée"; PairingUrlText.Text = "Créez une nouvelle session pour continuer."; });
    }

    private async Task HandleAsync(HttpListenerContext context)
    {
        try
        {
            if (DateTimeOffset.UtcNow >= _expiresAt || context.Request.Headers["X-FileBridge-Token"] != _token && context.Request.QueryString["token"] != _token) { context.Response.StatusCode = 401; context.Response.Close(); return; }
            var path = context.Request.Url?.AbsolutePath ?? "/";
            if (path == "/api/files" && context.Request.HttpMethod == "GET") await ListAsync(context);
            else if (path == "/api/files" && context.Request.HttpMethod == "POST") await UploadAsync(context);
            else if (path.StartsWith("/api/files/", StringComparison.Ordinal) && context.Request.HttpMethod == "GET") await DownloadAsync(context, Uri.UnescapeDataString(path[11..]));
            else { context.Response.StatusCode = 404; context.Response.Close(); }
        }
        catch { context.Response.StatusCode = 500; context.Response.Close(); }
    }

    private async Task ListAsync(HttpListenerContext c)
    { await JsonResponseAsync(c, new { files = Directory.EnumerateFiles(_transferFolder).Where(p => !p.EndsWith(".part")).Select(p => new { id = Path.GetFileName(p), name = Path.GetFileName(p), size = new FileInfo(p).Length }) }); }

    private async Task UploadAsync(HttpListenerContext c)
    {
        if (c.Request.ContentLength64 < 0 || c.Request.ContentLength64 > MaxFileBytes) { c.Response.StatusCode = 413; c.Response.Close(); return; }
        var name = Path.GetFileName(c.Request.Headers["X-File-Name"] ?? "file.bin");
        if (string.IsNullOrWhiteSpace(name)) name = "file.bin";
        var finalPath = Path.Combine(_transferFolder, $"{DateTime.UtcNow:yyyyMMddHHmmss}_{name}"); var partPath = finalPath + ".part";
        try
        {
            await using (var output = File.Create(partPath)) await c.Request.InputStream.CopyToAsync(output);
            File.Move(partPath, finalPath, true); await JsonResponseAsync(c, new { ok = true, name });
            _ = DispatcherQueue.TryEnqueue(RefreshCategories);
        }
        finally { if (File.Exists(partPath)) File.Delete(partPath); }
    }

    private async Task DownloadAsync(HttpListenerContext c, string id)
    {
        var safeName = Path.GetFileName(id);
        var path = Directory.EnumerateFiles(_transferFolder).FirstOrDefault(p => Path.GetFileName(p) == safeName && !p.EndsWith(".part"));
        if (path is null) { c.Response.StatusCode = 404; c.Response.Close(); return; }
        c.Response.ContentType = "application/octet-stream";
        c.Response.ContentLength64 = new FileInfo(path).Length;
        await using var input = File.OpenRead(path);
        await input.CopyToAsync(c.Response.OutputStream);
        c.Response.Close();
    }

    private async Task JsonResponseAsync(HttpListenerContext c, object value)
    { var bytes = JsonSerializer.SerializeToUtf8Bytes(value); c.Response.ContentType = "application/json"; c.Response.ContentLength64 = bytes.Length; await c.Response.OutputStream.WriteAsync(bytes); c.Response.Close(); }

    private void RefreshCategories()
    {
        _categories.Clear(); var groups = Directory.EnumerateFiles(_transferFolder).Where(p => !p.EndsWith(".part")).Select(p => new TransferFile(Path.GetFileName(p), new FileInfo(p).Length)).GroupBy(f => CategoryFor(f.Name));
        foreach (var g in groups.OrderBy(g => g.Key)) _categories.Add(new FileCategory(g.Key, g.ToList()));
    }
    private static string CategoryFor(string name) { var e = Path.GetExtension(name).ToLowerInvariant(); if (new[] { ".jpg", ".jpeg", ".png", ".gif", ".webp" }.Contains(e)) return "Images"; if (new[] { ".mp4", ".mov", ".mkv" }.Contains(e)) return "Vidéos"; if (new[] { ".mp3", ".wav", ".m4a" }.Contains(e)) return "Audio"; if (new[] { ".pdf", ".doc", ".docx", ".txt", ".xlsx" }.Contains(e)) return "Documents"; if (new[] { ".zip", ".rar", ".7z" }.Contains(e)) return "Archives"; return "Autres"; }
    private static string? GetLocalIPv4() => NetworkInterface.GetAllNetworkInterfaces().SelectMany(n => n.GetIPProperties().UnicastAddresses).FirstOrDefault(a => a.Address.AddressFamily == AddressFamily.InterNetwork && !IPAddress.IsLoopback(a.Address))?.Address.ToString();
    private sealed record TransferFile(string Name, long Size) { public string SizeLabel => $"{Size / 1024.0:0.0} Ko"; }
    private sealed record FileCategory(string Title, List<TransferFile> Files) { public string Summary => $"{Files.Count} fichier(s) · {Files.Sum(f => f.Size) / 1024.0:0.0} Ko"; }
}
