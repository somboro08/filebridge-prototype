using System.Text.Json;
using Microsoft.AspNetCore.Builder;
using Microsoft.AspNetCore.Hosting;
using Microsoft.AspNetCore.Http;
using Microsoft.Extensions.Hosting;
using Microsoft.Extensions.Logging;

namespace FileBridge.Windows;

/// <summary>
/// Serveur HTTP local (Kestrel). Contrairement a HttpListener, il ne demande ni
/// droits administrateur ni reservation d'URL, et il gere les transferts par
/// morceaux avec reprise.
/// </summary>
public sealed class TransferServer : IAsyncDisposable
{
    private static readonly JsonSerializerOptions JsonOptions = new(JsonSerializerDefaults.Web);
    private readonly TransferStore _store;
    private readonly string _token;
    private readonly string _deviceName;
    private WebApplication? _app;

    public TransferServer(TransferStore store, string token, string deviceName)
    {
        _store = store;
        _token = token;
        _deviceName = deviceName;
    }

    public int Port { get; set; } = 47821;

    public bool IsRunning => _app is not null;

    /// <summary>Appele a chaque requete authentifiee (permet de prolonger la session).</summary>
    public Action? OnAuthenticated { get; set; }

    public async Task StartAsync(CancellationToken ct = default)
    {
        if (_app is not null) return;

        var builder = WebApplication.CreateBuilder(new WebApplicationOptions
        {
            ContentRootPath = AppContext.BaseDirectory,
            EnvironmentName = Environments.Production,
        });

        builder.Logging.ClearProviders();
        builder.WebHost.UseUrls($"http://0.0.0.0:{Port}");
        builder.WebHost.ConfigureKestrel(options =>
        {
            options.Limits.MaxRequestBodySize = _store.MaxBytes + (16L * 1024 * 1024);
            options.AddServerHeader = false;
        });

        var app = builder.Build();
        MapRoutes(app);

        await app.StartAsync(ct).ConfigureAwait(false);
        _app = app;
    }

    public async Task StopAsync()
    {
        var app = _app;
        if (app is null) return;
        _app = null;

        try
        {
            await app.StopAsync(TimeSpan.FromSeconds(3)).ConfigureAwait(false);
        }
        catch
        {
            // Arret force : on ignore les erreurs de fermeture.
        }

        await app.DisposeAsync().ConfigureAwait(false);
    }

    public async ValueTask DisposeAsync() => await StopAsync().ConfigureAwait(false);

    private bool IsAuthorized(HttpContext context)
    {
        if (!context.Request.Headers.TryGetValue("X-FileBridge-Token", out var values)) return false;
        if (!string.Equals(values.ToString(), _token, StringComparison.Ordinal)) return false;

        try
        {
            OnAuthenticated?.Invoke();
        }
        catch
        {
            // Le callback ne doit jamais casser une requete.
        }

        return true;
    }

    private void MapRoutes(WebApplication app)
    {
        // Informations publiques : jamais de token ici.
        app.MapGet("/api/v2/info", () => Results.Json(new
        {
            name = _deviceName,
            version = "2.0",
            protocol = 2,
            port = Port,
            maxFileBytes = _store.MaxBytes,
            features = new[] { "chunks", "resume", "sha256", "outbox" },
        }, JsonOptions));

        app.MapGet("/api/v2/files", (HttpContext context) =>
            !IsAuthorized(context)
                ? Results.Unauthorized()
                : Results.Json(new { files = _store.ListInbox() }, JsonOptions));

        app.MapGet("/api/v2/outbox", (HttpContext context) =>
            !IsAuthorized(context)
                ? Results.Unauthorized()
                : Results.Json(new { files = _store.ListOutbox() }, JsonOptions));

        app.MapGet("/api/v2/outbox/{id}", (HttpContext context, string id) =>
        {
            if (!IsAuthorized(context)) return Results.Unauthorized();
            var path = _store.FindOutbox(id);
            if (path is null) return Results.NotFound();
            return Results.File(path, "application/octet-stream", enableRangeProcessing: true);
        });

        app.MapPost("/api/v2/transfers", async (HttpContext context) =>
        {
            if (!IsAuthorized(context)) return Results.Unauthorized();

            CreateTransferRequest? request;
            try
            {
                request = await context.Request.ReadFromJsonAsync<CreateTransferRequest>(JsonOptions, context.RequestAborted)
                    .ConfigureAwait(false);
            }
            catch (JsonException)
            {
                return Results.BadRequest(new { error = "Corps JSON invalide." });
            }

            if (request is null) return Results.BadRequest(new { error = "Corps JSON manquant." });

            try
            {
                var id = _store.CreateUpload(request.Name, request.Size, request.Sha256);
                return Results.Json(new { id, offset = 0L, size = request.Size }, JsonOptions);
            }
            catch (InvalidOperationException ex)
            {
                return Results.BadRequest(new { error = ex.Message });
            }
        });

        app.MapGet("/api/v2/transfers/{id}", (HttpContext context, string id) =>
        {
            if (!IsAuthorized(context)) return Results.Unauthorized();
            var progress = _store.GetUpload(id);
            return progress is null
                ? Results.NotFound()
                : Results.Json(new { id = progress.Id, received = progress.Received, size = progress.Size }, JsonOptions);
        });

        app.MapPut("/api/v2/transfers/{id}/chunks", async (HttpContext context, string id) =>
        {
            if (!IsAuthorized(context)) return Results.Unauthorized();
            if (!long.TryParse(context.Request.Headers["X-Chunk-Offset"].ToString(), out var offset) || offset < 0)
                return Results.BadRequest(new { error = "En-tete X-Chunk-Offset invalide." });

            try
            {
                var received = await _store.AppendChunkAsync(id, offset, context.Request.Body, context.RequestAborted)
                    .ConfigureAwait(false);
                return Results.Json(new { received }, JsonOptions);
            }
            catch (KeyNotFoundException)
            {
                return Results.NotFound(new { error = "Transfert inconnu." });
            }
            catch (TransferStore.OffsetMismatchException ex)
            {
                return Results.Conflict(new { error = ex.Message, received = ex.Expected });
            }
            catch (InvalidOperationException ex)
            {
                return Results.Conflict(new { error = ex.Message, received = _store.GetUpload(id)?.Received ?? 0 });
            }
        });

        app.MapPost("/api/v2/transfers/{id}/complete", async (HttpContext context, string id) =>
        {
            if (!IsAuthorized(context)) return Results.Unauthorized();

            string? sha256 = null;
            try
            {
                var request = await context.Request.ReadFromJsonAsync<CompleteTransferRequest>(JsonOptions, context.RequestAborted)
                    .ConfigureAwait(false);
                sha256 = request?.Sha256;
            }
            catch (JsonException)
            {
                // Corps vide accepte : le SHA-256 peut avoir ete fourni a la creation.
            }

            try
            {
                var entry = await _store.CompleteUploadAsync(id, sha256, context.RequestAborted).ConfigureAwait(false);
                return Results.Json(entry, JsonOptions);
            }
            catch (KeyNotFoundException)
            {
                return Results.NotFound(new { error = "Transfert inconnu." });
            }
            catch (InvalidDataException ex)
            {
                return Results.BadRequest(new { error = ex.Message });
            }
            catch (InvalidOperationException ex)
            {
                return Results.Conflict(new { error = ex.Message });
            }
        });

        // --- Compatibilite avec le protocole v1 (anciens clients) ---

        app.MapGet("/api/files", (HttpContext context) =>
            !IsAuthorized(context)
                ? Results.Unauthorized()
                : Results.Json(new
                {
                    files = _store.ListInbox().Select(f => new { id = f.Id, name = f.Name, size = f.Size }),
                }, JsonOptions));

        app.MapGet("/api/files/{id}", (HttpContext context, string id) =>
        {
            if (!IsAuthorized(context)) return Results.Unauthorized();
            var path = _store.FindInbox(id);
            if (path is null) return Results.NotFound();
            return Results.File(path, "application/octet-stream", enableRangeProcessing: true);
        });

        app.MapPost("/api/files", async (HttpContext context) =>
        {
            if (!IsAuthorized(context)) return Results.Unauthorized();

            var name = context.Request.Headers["X-File-Name"].ToString();
            var size = context.Request.ContentLength ?? -1;

            try
            {
                var id = _store.CreateUpload(name, size, null);
                await _store.AppendChunkAsync(id, 0, context.Request.Body, context.RequestAborted).ConfigureAwait(false);
                var entry = await _store.CompleteUploadAsync(id, null, context.RequestAborted).ConfigureAwait(false);
                return Results.Json(new { ok = true, name = entry.Name }, JsonOptions);
            }
            catch (Exception ex) when (ex is InvalidOperationException or InvalidDataException or KeyNotFoundException)
            {
                return Results.BadRequest(new { error = ex.Message });
            }
        });
    }
}
