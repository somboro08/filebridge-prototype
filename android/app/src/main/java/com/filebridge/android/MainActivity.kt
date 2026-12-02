package com.filebridge.android

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.Space
import android.widget.TextView
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

class MainActivity : Activity() {
    private val client = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(2, TimeUnit.MINUTES)
        .writeTimeout(2, TimeUnit.MINUTES)
        .build()

    private val navy = Color.rgb(10, 18, 32)
    private val surface = Color.rgb(18, 29, 49)
    private val blue = Color.rgb(25, 118, 255)
    private val muted = Color.rgb(160, 177, 201)

    private lateinit var baseUrl: EditText
    private lateinit var token: EditText
    private lateinit var status: TextView
    private lateinit var progress: ProgressBar
    private lateinit var progressLabel: TextView
    private lateinit var send: Button
    private lateinit var deviceLabel: TextView
    private lateinit var outboxContainer: LinearLayout
    private lateinit var historyContainer: LinearLayout

    @Volatile private var apiBase: String = ""
    @Volatile private var apiToken: String = ""
    @Volatile private var connected: Boolean = false
    private var pendingShare: Uri? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = navy
        buildUi()
        handleShareIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleShareIntent(intent)
    }

    private fun handleShareIntent(intent: Intent?) {
        if (intent == null) return

        when (intent.action) {
            Intent.ACTION_SEND -> {
                val uri = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)
                }
                if (uri != null) queueShare(uri)
            }
            Intent.ACTION_SEND_MULTIPLE -> {
                val uris = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM)
                }
                uris?.firstOrNull()?.let { queueShare(it) }
            }
        }
    }

    private fun queueShare(uri: Uri) {
        if (connected && apiBase.isNotBlank()) {
            upload(uri)
        } else {
            pendingShare = uri
            status.text = "Fichier partagé. Associez un PC pour l'envoyer."
        }
    }

    // ---------------------------------------------------------------- UI

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    private fun text(value: String, size: Float, color: Int = Color.WHITE, bold: Boolean = false) =
        TextView(this).apply {
            text = value
            textSize = size
            setTextColor(color)
            if (bold) typeface = Typeface.DEFAULT_BOLD
        }

    private fun card(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(18), dp(18), dp(18), dp(18))
        background = GradientDrawable().apply {
            setColor(surface)
            cornerRadius = dp(18).toFloat()
        }
    }

    private fun primary(label: String) = Button(this).apply {
        text = label
        isAllCaps = false
        setTextColor(Color.WHITE)
        background = GradientDrawable().apply {
            setColor(blue)
            cornerRadius = dp(14).toFloat()
        }
        minHeight = dp(52)
    }

    private fun outline(label: String) = Button(this).apply {
        text = label
        isAllCaps = false
        setTextColor(Color.rgb(130, 190, 255))
        background = GradientDrawable().apply {
            setColor(Color.TRANSPARENT)
            setStroke(dp(1), Color.rgb(55, 94, 150))
            cornerRadius = dp(14).toFloat()
        }
        minHeight = dp(48)
    }

    private fun gap(height: Int) = Space(this).apply { minimumHeight = dp(height) }

    private fun buildUi() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(navy)
        }
        val scroll = ScrollView(this)
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(28), dp(22), dp(18))
        }

        val header = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        header.addView(text("↔", 30f, blue, true), LinearLayout.LayoutParams(dp(42), dp(42)))
        header.addView(
            text("FileBridge", 28f, Color.WHITE, true).apply { setPadding(dp(10), 0, 0, 0) },
            LinearLayout.LayoutParams(0, -2, 1f)
        )
        header.addView(text("v2", 13f, muted))
        content.addView(header)
        content.addView(text("Transférez vos fichiers simplement et en privé.", 15f, muted))
        content.addView(gap(20))

        // Appareil connecte
        val device = card()
        val deviceHeader = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        deviceHeader.addView(
            text("T", 24f, Color.WHITE, true).apply {
                gravity = Gravity.CENTER
                background = GradientDrawable().apply {
                    setColor(Color.rgb(38, 65, 111))
                    shape = GradientDrawable.OVAL
                }
            },
            LinearLayout.LayoutParams(dp(52), dp(52))
        )
        val deviceText = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), 0, 0, 0)
        }
        deviceText.addView(text("Connecté à", 14f, muted))
        deviceLabel = text("Aucun PC associé", 19f, Color.WHITE, true)
        deviceText.addView(deviceLabel)
        deviceHeader.addView(deviceText, LinearLayout.LayoutParams(0, -2, 1f))
        device.addView(deviceHeader)
        device.addView(gap(12))
        device.addView(text("⌁  Réseau local direct · sans cloud", 14f, Color.rgb(130, 190, 255)))
        content.addView(device)
        content.addView(gap(16))

        // Envoi
        val transfer = card()
        transfer.addView(text("Envoyer un fichier", 20f, Color.WHITE, true))
        transfer.addView(text("Morceaux de 1 Mo, reprise automatique et vérification SHA-256.", 13f, muted))
        transfer.addView(gap(14))
        progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progressTintList = android.content.res.ColorStateList.valueOf(blue)
            visibility = View.GONE
        }
        transfer.addView(progress, ViewGroup.LayoutParams(-1, dp(12)))
        progressLabel = text("", 12f, muted)
        transfer.addView(progressLabel)
        transfer.addView(gap(10))
        send = primary("Choisir un fichier")
        send.isEnabled = false
        transfer.addView(send)
        content.addView(transfer)
        content.addView(gap(16))

        // Boite d'envoi du PC
        val outbox = card()
        val outboxHeader = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        outboxHeader.addView(
            text("Fichiers proposés par le PC", 18f, Color.WHITE, true),
            LinearLayout.LayoutParams(0, -2, 1f)
        )
        val refresh = outline("Rafraîchir")
        outboxHeader.addView(refresh)
        outbox.addView(outboxHeader)
        outbox.addView(text("Téléchargez un fichier préparé sur Windows.", 13f, muted))
        outbox.addView(gap(8))
        outboxContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        outbox.addView(outboxContainer)
        content.addView(outbox)
        content.addView(gap(16))

        // Historique local
        val history = card()
        history.addView(text("Historique récent", 18f, Color.WHITE, true))
        history.addView(gap(8))
        historyContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        history.addView(historyContainer)
        content.addView(history)
        content.addView(gap(16))

        // Appairage
        val pairing = card()
        pairing.addView(text("Associer un PC", 18f, Color.WHITE, true))
        pairing.addView(text("Scannez le QR code affiché sur Windows.", 13f, muted))
        pairing.addView(gap(10))
        val scan = primary("▣  Scanner le QR code")
        pairing.addView(scan)
        scan.setOnClickListener { scanPairingCode() }
        val discover = outline("Découvrir automatiquement sur le Wi‑Fi")
        pairing.addView(discover)
        discover.setOnClickListener { discoverOnLocalNetwork() }

        val manual = text("Connexion manuelle", 13f, muted, true)
        manual.setPadding(0, dp(18), 0, dp(4))
        pairing.addView(manual)
        baseUrl = EditText(this).apply {
            hint = "Adresse du PC (http://192.168.1.10:47821)"
            setTextColor(Color.WHITE)
            setHintTextColor(muted)
        }
        pairing.addView(baseUrl)
        token = EditText(this).apply {
            hint = "Code de session"
            setTextColor(Color.WHITE)
            setHintTextColor(muted)
        }
        pairing.addView(token)
        val connect = outline("Se connecter")
        pairing.addView(connect)
        connect.setOnClickListener { connectAndLoad() }
        content.addView(pairing)

        status = text("Scannez le QR code affiché sur Windows pour commencer.", 13f, muted)
        status.setPadding(0, dp(14), 0, 0)
        content.addView(status)

        content.addView(gap(12))
        scroll.addView(content)
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))

        val bottom = LinearLayout(this).apply {
            setPadding(dp(8), dp(8), dp(8), dp(8))
            setBackgroundColor(Color.rgb(12, 22, 39))
        }
        listOf("↟\nTransférer", "□\nFichiers", "⚙\nParamètres").forEachIndexed { index, label ->
            bottom.addView(
                text(label, 12f, if (index == 0) Color.rgb(95, 166, 255) else muted).apply {
                    gravity = Gravity.CENTER
                    setPadding(0, dp(6), 0, dp(6))
                },
                LinearLayout.LayoutParams(0, dp(55), 1f)
            )
        }
        root.addView(bottom)
        setContentView(root)

        refresh.setOnClickListener {
            if (connected) loadOutbox() else status.text = "Associez d'abord un PC."
        }
        send.setOnClickListener { chooseFile() }
        renderHistory()
    }

    // ------------------------------------------------------------ Appairage

    private fun scanPairingCode() {
        status.text = "Ouverture du scanner…"
        GmsBarcodeScanning.getClient(this).startScan()
            .addOnSuccessListener { applyPairingPayload(it.rawValue ?: "") }
            .addOnCanceledListener { status.text = "Scan annulé." }
            .addOnFailureListener {
                status.text = "Scanner indisponible. Utilisez la saisie manuelle."
            }
    }

    private fun applyPairingPayload(raw: String) {
        try {
            val parsed = Uri.parse(raw)
            var url: String? = null
            var code: String? = null
            if (parsed.scheme == "filebridge") {
                url = parsed.getQueryParameter("url")
                code = parsed.getQueryParameter("token")
                val name = parsed.getQueryParameter("name")
                if (!name.isNullOrBlank()) deviceLabel.text = name
            } else {
                url = raw.substringBefore('?')
                code = Uri.parse(raw).getQueryParameter("token")
            }

            baseUrl.setText(url.orEmpty())
            token.setText(code.orEmpty())
            apiBase = url.orEmpty()
            apiToken = code.orEmpty()

            if (url.isNullOrBlank() || code.isNullOrBlank()) {
                send.isEnabled = false
                status.text = "QR code incomplet : adresse ou code manquant."
                return
            }

            status.text = "PC associé. Connexion…"
            connectAndLoad()
        } catch (_: Exception) {
            status.text = "QR code FileBridge invalide."
        }
    }

    private fun connectAndLoad() {
        val url = baseUrl.text.toString().trim()
        val code = token.text.toString().trim()
        if (url.isBlank() || code.isBlank()) {
            status.text = "Renseignez l'adresse du PC et le code de session."
            return
        }

        apiBase = url
        apiToken = code
        status.text = "Connexion au PC…"

        Thread {
            try {
                val infoBody = client.newCall(request("/api/v2/info").get().build()).execute().use { response ->
                    val body = response.body?.string().orEmpty()
                    if (!response.isSuccessful) {
                        ui { status.text = "PC injoignable : ${errorMessage(body, response.code)}" }
                        return@use ""
                    }
                    body
                }
                if (infoBody.isNotBlank()) {
                    val name = JSONObject(infoBody).optString("name", "PC FileBridge")

                    // Verifie que le code de session est valide avant d'activer l'envoi.
                    val authorized = client.newCall(request("/api/v2/files").get().build()).execute().use { check ->
                        val body = check.body?.string().orEmpty()
                        when {
                            check.code == 401 -> {
                                ui {
                                    connected = false
                                    send.isEnabled = false
                                    status.text = "Code de session invalide. Rescannez le QR code."
                                }
                                false
                            }
                            !check.isSuccessful -> {
                                ui { status.text = "PC injoignable : ${errorMessage(body, check.code)}" }
                                false
                            }
                            else -> true
                        }
                    }

                    if (authorized) {
                        ui {
                            deviceLabel.text = name
                            connected = true
                            send.isEnabled = true
                            status.text = "Connecté à $name."

                            val shared = pendingShare
                            pendingShare = null
                            if (shared != null) upload(shared)
                        }
                        loadOutbox()
                    }
                }
            } catch (e: Exception) {
                ui {
                    connected = false
                    send.isEnabled = false
                    status.text = "Connexion impossible : ${e.message ?: "erreur inconnue"}"
                }
            }
        }.start()
    }

    private fun discoverOnLocalNetwork() {
        status.text = "Recherche des PC FileBridge…"
        Thread {
            try {
                java.net.DatagramSocket().use { socket ->
                    socket.broadcast = true
                    socket.soTimeout = 2000
                    val bytes = "FILEBRIDGE_DISCOVER".toByteArray()
                    socket.send(
                        java.net.DatagramPacket(
                            bytes, bytes.size,
                            java.net.InetAddress.getByName("255.255.255.255"), 47822
                        )
                    )
                    val buffer = ByteArray(4096)
                    val response = java.net.DatagramPacket(buffer, buffer.size)
                    socket.receive(response)
                    val offer = String(response.data, 0, response.length)
                    if (offer.startsWith("FILEBRIDGE_OFFER|")) {
                        val parts = offer.removePrefix("FILEBRIDGE_OFFER|").split("|")
                        val url = parts.getOrNull(0).orEmpty()
                        val name = parts.getOrNull(1).orEmpty()
                        apiBase = url
                        ui {
                            baseUrl.setText(url)
                            deviceLabel.text = name.ifBlank { "PC FileBridge" }
                            status.text = "PC trouvé : $url\nScannez son QR code pour le code de session."
                        }
                    } else {
                        ui { status.text = "Aucun PC FileBridge trouvé." }
                    }
                }
            } catch (_: Exception) {
                ui { status.text = "Aucun PC trouvé. Vérifiez le Wi‑Fi ou scannez le QR code." }
            }
        }.start()
    }

    // ------------------------------------------------------------ Transfert

    private fun chooseFile() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            type = "*/*"
            addCategory(Intent.CATEGORY_OPENABLE)
        }
        startActivityForResult(intent, REQUEST_PICK)
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQUEST_PICK && resultCode == RESULT_OK) {
            data?.data?.let { upload(it) }
        }
    }

    private fun upload(uri: Uri) {
        val (name, size) = queryFile(uri)
        if (size <= 0L) {
            status.text = "Impossible de lire ce fichier."
            return
        }
        if (size > 2L * 1024 * 1024 * 1024) {
            status.text = "Fichier trop volumineux (max 2 Go)."
            return
        }

        send.isEnabled = false
        progress.visibility = View.VISIBLE
        progress.progress = 0
        progressLabel.text = "Préparation…"

        Thread {
            try {
                val createJson = JSONObject()
                    .put("name", name)
                    .put("size", size)
                    .toString()
                val createBody = createJson.toRequestBody("application/json".toMediaType())

                val transferId: String
                client.newCall(request("/api/v2/transfers").post(createBody).build()).execute().use { response ->
                    val body = response.body?.string().orEmpty()
                    if (!response.isSuccessful) {
                        throw IllegalStateException(errorMessage(body, response.code))
                    }
                    transferId = JSONObject(body).getString("id")
                }

                val started = System.currentTimeMillis()
                val sha256 = uploadChunks(transferId, uri, size, started)

                val completeJson = JSONObject().put("sha256", sha256).toString()
                val completeBody = completeJson.toRequestBody("application/json".toMediaType())
                client.newCall(
                    request("/api/v2/transfers/$transferId/complete").post(completeBody).build()
                ).execute().use { response ->
                    val body = response.body?.string().orEmpty()
                    if (!response.isSuccessful) {
                        throw IllegalStateException(errorMessage(body, response.code))
                    }
                }

                ui {
                    progress.progress = 100
                    progressLabel.text = "Vérifié SHA-256"
                    status.text = "Transfert terminé : $name"
                    send.isEnabled = true
                    appendHistory(name, size, "up")
                }
            } catch (e: Exception) {
                ui {
                    progress.visibility = View.GONE
                    progressLabel.text = ""
                    status.text = "Échec du transfert : ${e.message ?: "erreur inconnue"}"
                    send.isEnabled = true
                }
            }
        }.start()
    }

    private fun uploadChunks(transferId: String, uri: Uri, size: Long, started: Long): String {
        var lastError: Exception? = null
        repeat(3) {
            try {
                var offset = getTransferOffset(transferId)
                val digest = MessageDigest.getInstance("SHA-256")
                val stream = contentResolver.openInputStream(uri)
                    ?: throw IllegalStateException("Impossible d'ouvrir le fichier")

                stream.use { input ->
                    val buffer = ByteArray(CHUNK_SIZE)

                    // Reprise : on relit et re-hache le prefixe deja recu par le PC.
                    var skipped = 0L
                    while (skipped < offset) {
                        val want = minOf(offset - skipped, buffer.size.toLong()).toInt()
                        val read = input.read(buffer, 0, want)
                        if (read <= 0) throw IllegalStateException("Flux tronqué")
                        digest.update(buffer, 0, read)
                        skipped += read
                    }

                    while (true) {
                        val read = input.read(buffer)
                        if (read <= 0) break
                        digest.update(buffer, 0, read)
                        offset = putChunk(transferId, offset, buffer.copyOf(read))
                        updateProgress(offset, size, started)
                    }
                }

                return hex(digest.digest())
            } catch (e: Exception) {
                lastError = e
                Thread.sleep(700)
            }
        }
        throw lastError ?: IllegalStateException("Échec du transfert")
    }

    private fun putChunk(transferId: String, offset: Long, chunk: ByteArray): Long {
        val body = chunk.toRequestBody("application/octet-stream".toMediaType())
        val request = request("/api/v2/transfers/$transferId/chunks")
            .header("X-Chunk-Offset", offset.toString())
            .put(body)
            .build()

        client.newCall(request).execute().use { response ->
            val text = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                // 409 = le PC n'a pas le meme offset : on relance une reprise complete.
                if (response.code == 409) throw ResumeException()
                throw IllegalStateException(errorMessage(text, response.code))
            }
            return JSONObject(text).optLong("received", offset + chunk.size)
        }
    }

    private fun getTransferOffset(transferId: String): Long {
        client.newCall(request("/api/v2/transfers/$transferId").get().build()).execute().use { response ->
            val text = response.body?.string().orEmpty()
            if (!response.isSuccessful) throw IllegalStateException(errorMessage(text, response.code))
            return JSONObject(text).optLong("received", 0L)
        }
    }

    private fun updateProgress(done: Long, total: Long, started: Long) {
        val elapsed = (System.currentTimeMillis() - started).coerceAtLeast(1L) / 1000.0
        val speed = (done / elapsed).toLong()
        val remaining = if (speed > 0 && total > done) (total - done) / speed else 0L
        val eta = if (remaining > 0) " · ${remaining}s restantes" else ""

        ui {
            progress.visibility = View.VISIBLE
            progress.progress =
                if (total > 0) ((done * 100) / total).toInt().coerceIn(0, 100) else 0
            progressLabel.text =
                "${formatSize(done)} / ${formatSize(total)} · ${formatSize(speed)}/s$eta"
        }
    }

    private fun queryFile(uri: Uri): Pair<String, Long> {
        var name = uri.lastPathSegment?.substringAfterLast('/') ?: "file.bin"
        var size = -1L
        contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val sizeIndex = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (nameIndex >= 0) name = cursor.getString(nameIndex) ?: name
                if (sizeIndex >= 0 && !cursor.isNull(sizeIndex)) size = cursor.getLong(sizeIndex)
            }
        }
        if (size <= 0L) {
            size = contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length } ?: -1L
        }
        return name to size
    }

    // -------------------------------------------------------- Boite d'envoi

    private fun loadOutbox() {
        Thread {
            try {
                client.newCall(request("/api/v2/outbox").get().build()).execute().use { response ->
                    if (!response.isSuccessful) return@use
                    val files = JSONObject(response.body?.string().orEmpty()).optJSONArray("files")
                    ui { renderOutbox(files) }
                }
            } catch (_: Exception) {
                // Silencieux : le rafraichissement est manuel.
            }
        }.start()
    }

    private fun renderOutbox(files: JSONArray?) {
        outboxContainer.removeAllViews()
        if (files == null || files.length() == 0) {
            outboxContainer.addView(text("Aucun fichier proposé pour le moment.", 13f, muted))
            return
        }

        for (i in 0 until files.length()) {
            val item = files.optJSONObject(i) ?: continue
            val id = item.optString("id")
            val name = item.optString("name")
            val size = item.optLong("size", 0L)
            if (id.isBlank()) continue

            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(6), 0, dp(6))
            }
            val info = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            info.addView(text(name, 14f, Color.WHITE, true))
            info.addView(text(formatSize(size), 12f, muted))
            row.addView(info, LinearLayout.LayoutParams(0, -2, 1f))

            val download = Button(this).apply {
                text = "↓"
                isAllCaps = false
                setTextColor(Color.WHITE)
                background = GradientDrawable().apply {
                    setColor(blue)
                    cornerRadius = dp(10).toFloat()
                }
            }
            download.setOnClickListener { downloadOutbox(id, name, size) }
            row.addView(download, LinearLayout.LayoutParams(dp(52), dp(44)))
            outboxContainer.addView(row)
        }
    }

    private fun downloadOutbox(id: String, name: String, size: Long) {
        status.text = "Téléchargement de $name…"
        progress.visibility = View.VISIBLE
        progress.progress = 0
        progressLabel.text = ""

        Thread {
            try {
                client.newCall(request("/api/v2/outbox/$id").get().build()).execute().use { response ->
                    if (!response.isSuccessful) {
                        val text = response.body?.string().orEmpty()
                        ui { status.text = "Téléchargement refusé : ${errorMessage(text, response.code)}" }
                        return@use
                    }
                    val body = response.body ?: return@use

                    val dir = File(getExternalFilesDir(null) ?: filesDir, "FileBridge")
                    dir.mkdirs()
                    val target = uniqueFile(dir, name)

                    var done = 0L
                    val started = System.currentTimeMillis()
                    body.byteStream().use { input ->
                        target.outputStream().use { output ->
                            val buffer = ByteArray(CHUNK_SIZE)
                            var read: Int
                            while (input.read(buffer).also { read = it } != -1) {
                                output.write(buffer, 0, read)
                                done += read
                                updateProgress(done, size, started)
                            }
                        }
                    }

                    ui {
                        progress.visibility = View.GONE
                        progressLabel.text = ""
                        status.text = "Reçu : ${target.name}\n${target.parent}"
                        appendHistory(target.name, done, "down")
                    }
                }
            } catch (e: Exception) {
                ui {
                    progress.visibility = View.GONE
                    progressLabel.text = ""
                    status.text = "Échec du téléchargement : ${e.message ?: "erreur inconnue"}"
                }
            }
        }.start()
    }

    // ------------------------------------------------------------ Historique

    private fun appendHistory(name: String, size: Long, direction: String) {
        val prefs = getSharedPreferences("filebridge", MODE_PRIVATE)
        val current = try {
            JSONArray(prefs.getString("history", "[]"))
        } catch (_: Exception) {
            JSONArray()
        }

        val next = JSONArray()
        next.put(
            JSONObject()
                .put("name", name)
                .put("size", size)
                .put("time", System.currentTimeMillis())
                .put("direction", direction)
        )
        for (i in 0 until minOf(current.length(), 19)) next.put(current.get(i))

        prefs.edit().putString("history", next.toString()).apply()
        renderHistory()
    }

    private fun renderHistory() {
        historyContainer.removeAllViews()
        val prefs = getSharedPreferences("filebridge", MODE_PRIVATE)
        val items = try {
            JSONArray(prefs.getString("history", "[]"))
        } catch (_: Exception) {
            JSONArray()
        }

        if (items.length() == 0) {
            historyContainer.addView(text("Aucun transfert terminé.", 13f, muted))
            return
        }

        for (i in 0 until items.length()) {
            val item = items.optJSONObject(i) ?: continue
            val name = item.optString("name")
            val size = item.optLong("size", 0L)
            val direction = if (item.optString("direction") == "down") "↓ Reçu" else "↑ Envoyé"

            val row = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(0, dp(5), 0, dp(5))
            }
            row.addView(text(name, 14f, Color.WHITE, true))
            row.addView(text("$direction · ${formatSize(size)}", 12f, muted))
            historyContainer.addView(row)
        }
    }

    // -------------------------------------------------------------- Outils

    private fun request(path: String): Request.Builder =
        Request.Builder()
            .url(apiBase.trimEnd('/') + path)
            .header("X-FileBridge-Token", apiToken)

    private fun errorMessage(body: String, code: Int): String = try {
        JSONObject(body).optString("error").ifBlank { "HTTP $code" }
    } catch (_: Exception) {
        "HTTP $code"
    }

    private fun formatSize(bytes: Long): String = when {
        bytes >= 1L shl 30 -> String.format("%.1f Go", bytes / (1L shl 30).toDouble())
        bytes >= 1L shl 20 -> String.format("%.1f Mo", bytes / (1L shl 20).toDouble())
        bytes >= 1L shl 10 -> String.format("%.0f Ko", bytes / 1024.0)
        else -> "$bytes o"
    }

    private fun hex(bytes: ByteArray): String {
        val builder = StringBuilder(bytes.size * 2)
        for (byte in bytes) builder.append(String.format("%02x", byte.toInt() and 0xff))
        return builder.toString()
    }

    private fun uniqueFile(directory: File, name: String): File {
        val safe = name.replace(Regex("""[\\/:*?"<>|]"""), "_").ifBlank { "file.bin" }
        var target = File(directory, safe)
        var index = 1
        while (target.exists()) {
            val dot = safe.lastIndexOf('.')
            val base = if (dot > 0) safe.substring(0, dot) else safe
            val extension = if (dot > 0) safe.substring(dot) else ""
            target = File(directory, "$base ($index)$extension")
            index++
        }
        return target
    }

    private fun ui(block: () -> Unit) = runOnUiThread(block)

    private class ResumeException : Exception("Reprise nécessaire")

    companion object {
        private const val REQUEST_PICK = 42
        private const val CHUNK_SIZE = 1024 * 1024
    }
}
