using System.Security.Cryptography;
using System.Text.Json;

namespace FileBridge.Windows;

public sealed record FileEntry(
    string Id,
    string Name,
    long Size,
    DateTimeOffset CreatedAt,
    string? Sha256 = null);

public sealed record UploadProgress(string Id, long Received, long Size, bool Completed);

public sealed record CreateTransferRequest(string Name, long Size, string? Sha256);

public sealed record CompleteTransferRequest(string? Sha256);

/// <summary>
/// Stockage local des transferts : reception par morceaux (reprise), verification
/// SHA-256, boite d'envoi PC -> telephone et historique.
/// </summary>
public sealed class TransferStore
{
    private const long MaxFileBytes = 2L * 1024 * 1024 * 1024;
    private readonly object _sync = new();
    private readonly Dictionary<string, UploadState> _uploads = new(StringComparer.Ordinal);
    private readonly Dictionary<string, OutboxEntry> _outbox = new(StringComparer.Ordinal);
    private readonly List<FileEntry> _history = new();
    private readonly string _historyPath;

    public TransferStore(string root)
    {
        Root = root;
        Inbox = Path.Combine(root, "Transfers");
        Outbox = Path.Combine(root, "Outbox");
        Directory.CreateDirectory(Inbox);
        Directory.CreateDirectory(Outbox);
        _historyPath = Path.Combine(root, "history.json");
        CleanupPartFiles();
        LoadHistory();
    }

    public string Root { get; }
    public string Inbox { get; }
    public string Outbox { get; }
    public long MaxBytes => MaxFileBytes;

    public IReadOnlyList<FileEntry> ListInbox()
    {
        lock (_sync)
        {
            return Directory.EnumerateFiles(Inbox)
                .Where(p => !p.EndsWith(".part", StringComparison.OrdinalIgnoreCase))
                .Select(p => new FileInfo(p))
                .OrderByDescending(f => f.LastWriteTimeUtc)
                .Select(f => new FileEntry(
                    Path.GetFileName(f.FullName),
                    StripTimestamp(Path.GetFileName(f.FullName)),
                    f.Length,
                    f.LastWriteTimeUtc))
                .ToList();
        }
    }

    public IReadOnlyList<FileEntry> ListOutbox()
    {
        lock (_sync)
        {
            return _outbox.Values
                .Where(e => File.Exists(e.Path))
                .OrderByDescending(e => e.AddedAt)
                .Select(e => new FileEntry(e.Id, e.Name, e.Size, e.AddedAt, e.Sha256))
                .ToList();
        }
    }

    public IReadOnlyList<FileEntry> ListHistory()
    {
        lock (_sync)
        {
            return _history
                .OrderByDescending(h => h.CreatedAt)
                .Take(50)
                .ToList();
        }
    }

    public IReadOnlyList<UploadProgress> ListActiveUploads()
    {
        lock (_sync)
        {
            return _uploads.Values
                .Where(u => !u.Completed)
                .Select(u => new UploadProgress(u.Id, u.Received, u.Size, u.Completed))
                .ToList();
        }
    }

    public string AddToOutbox(string sourcePath)
    {
        var info = new FileInfo(sourcePath);
        if (!info.Exists) throw new FileNotFoundException("Fichier introuvable", sourcePath);
        if (info.Length > MaxFileBytes)
            throw new InvalidOperationException("Fichier trop volumineux (max 2 Go)");

        var id = Guid.NewGuid().ToString("N");
        lock (_sync)
        {
            _outbox[id] = new OutboxEntry(id, info.Name, info.Length, info.FullName, DateTimeOffset.UtcNow);
        }
        return id;
    }

    public bool RemoveFromOutbox(string id)
    {
        lock (_sync) return _outbox.Remove(id);
    }

    public string? FindInbox(string id) => FindSafe(Inbox, id);

    public string? FindOutbox(string id)
    {
        lock (_sync)
        {
            if (!_outbox.TryGetValue(id, out var entry)) return null;
            return File.Exists(entry.Path) ? entry.Path : null;
        }
    }

    public string CreateUpload(string name, long size, string? sha256)
    {
        if (size < 0 || size > MaxFileBytes)
            throw new InvalidOperationException("Taille invalide (max 2 Go)");

        var safeName = Path.GetFileName(name);
        if (string.IsNullOrWhiteSpace(safeName)) safeName = "file.bin";

        var id = Guid.NewGuid().ToString("N");
        var part = Path.Combine(Inbox, id + ".part");
        lock (_sync) _uploads[id] = new UploadState(id, safeName, size, sha256, part);
        using (File.Create(part)) { }
        return id;
    }

    public UploadProgress? GetUpload(string id)
    {
        lock (_sync)
        {
            return _uploads.TryGetValue(id, out var upload)
                ? new UploadProgress(upload.Id, upload.Received, upload.Size, upload.Completed)
                : null;
        }
    }

    public async Task<long> AppendChunkAsync(string id, long offset, Stream body, CancellationToken ct)
    {
        UploadState? upload;
        lock (_sync) _uploads.TryGetValue(id, out upload);
        if (upload is null) throw new KeyNotFoundException("Transfert inconnu");

        await upload.Gate.WaitAsync(ct).ConfigureAwait(false);
        try
        {
            lock (_sync)
            {
                if (upload.Completed) throw new InvalidOperationException("Transfert deja termine");
                if (offset != upload.Received) throw new OffsetMismatchException(upload.Received);
            }

            await using (var output = new FileStream(upload.PartPath, FileMode.Open, FileAccess.Write, FileShare.None))
            {
                output.Seek(offset, SeekOrigin.Begin);
                await body.CopyToAsync(output, 1024 * 1024, ct).ConfigureAwait(false);
                lock (_sync) upload.Received = output.Length;
            }

            return upload.Received;
        }
        finally
        {
            upload.Gate.Release();
        }
    }

    public async Task<FileEntry> CompleteUploadAsync(string id, string? clientSha256, CancellationToken ct)
    {
        UploadState? upload;
        lock (_sync) _uploads.TryGetValue(id, out upload);
        if (upload is null) throw new KeyNotFoundException("Transfert inconnu");

        await upload.Gate.WaitAsync(ct).ConfigureAwait(false);
        try
        {
            lock (_sync)
            {
                if (upload.Received != upload.Size)
                    throw new InvalidOperationException("Transfert incomplet");
            }

            var expected = string.IsNullOrWhiteSpace(upload.Sha256) ? clientSha256 : upload.Sha256;
            var actual = await ComputeSha256Async(upload.PartPath, ct).ConfigureAwait(false);
            if (!string.IsNullOrWhiteSpace(expected) &&
                !string.Equals(actual, expected, StringComparison.OrdinalIgnoreCase))
            {
                TryDelete(upload.PartPath);
                lock (_sync) _uploads.Remove(id);
                throw new InvalidDataException("SHA-256 invalide : fichier corrompu");
            }

            var finalPath = BuildFinalPath(upload.Name);
            var finalName = Path.GetFileName(finalPath);
            File.Move(upload.PartPath, finalPath, overwrite: false);

            var entry = new FileEntry(finalName, upload.Name, upload.Size, DateTimeOffset.UtcNow, actual);
            lock (_sync)
            {
                upload.Completed = true;
                _uploads.Remove(id);
                _history.Add(entry);
            }
            SaveHistory();
            return entry;
        }
        finally
        {
            upload.Gate.Release();
        }
    }

    private string BuildFinalPath(string name)
    {
        var stamp = DateTime.UtcNow.ToString("yyyyMMddHHmmss");
        var path = Path.Combine(Inbox, $"{stamp}_{name}");
        if (!File.Exists(path)) return path;

        var baseName = Path.GetFileNameWithoutExtension(name);
        var extension = Path.GetExtension(name);
        for (var i = 1; i < 10_000; i++)
        {
            var candidate = Path.Combine(Inbox, $"{stamp}_{baseName} ({i}){extension}");
            if (!File.Exists(candidate)) return candidate;
        }
        return Path.Combine(Inbox, $"{stamp}_{Guid.NewGuid():N}_{name}");
    }

    private static string StripTimestamp(string fileName)
    {
        var index = fileName.IndexOf('_');
        return index > 0 && fileName[..index].Length == 14 ? fileName[(index + 1)..] : fileName;
    }

    private static string? FindSafe(string folder, string id)
    {
        var safe = Path.GetFileName(id);
        if (string.IsNullOrWhiteSpace(safe)) return null;
        var path = Path.Combine(folder, safe);
        return File.Exists(path) ? path : null;
    }

    private static async Task<string> ComputeSha256Async(string path, CancellationToken ct)
    {
        using var hasher = IncrementalHash.CreateHash(HashAlgorithmName.SHA256);
        await using var stream = File.OpenRead(path);
        var buffer = new byte[1024 * 1024];
        int read;
        while ((read = await stream.ReadAsync(buffer, ct).ConfigureAwait(false)) > 0)
            hasher.AppendData(buffer, 0, read);
        return Convert.ToHexString(hasher.GetHashAndReset());
    }

    private void CleanupPartFiles()
    {
        foreach (var part in Directory.EnumerateFiles(Inbox, "*.part")) TryDelete(part);
    }

    private static void TryDelete(string path)
    {
        try { if (File.Exists(path)) File.Delete(path); } catch { }
    }

    private void LoadHistory()
    {
        try
        {
            if (!File.Exists(_historyPath)) return;
            var items = JsonSerializer.Deserialize<List<FileEntry>>(File.ReadAllText(_historyPath));
            if (items is not null) _history.AddRange(items);
        }
        catch { }
    }

    private void SaveHistory()
    {
        try
        {
            lock (_sync)
            {
                File.WriteAllText(_historyPath, JsonSerializer.Serialize(_history.TakeLast(200)));
            }
        }
        catch { }
    }

    public sealed class OffsetMismatchException : Exception
    {
        public OffsetMismatchException(long expected) : base($"Offset attendu : {expected}")
        {
            Expected = expected;
        }

        public long Expected { get; }
    }

    private sealed class UploadState
    {
        public UploadState(string id, string name, long size, string? sha256, string partPath)
        {
            Id = id;
            Name = name;
            Size = size;
            Sha256 = sha256;
            PartPath = partPath;
        }

        public string Id { get; }
        public string Name { get; }
        public long Size { get; }
        public string? Sha256 { get; }
        public string PartPath { get; }
        public long Received { get; set; }
        public bool Completed { get; set; }
        public SemaphoreSlim Gate { get; } = new(1, 1);
    }

    private sealed record OutboxEntry(string Id, string Name, long Size, string Path, DateTimeOffset AddedAt)
    {
        public string? Sha256 => null;
    }
}
