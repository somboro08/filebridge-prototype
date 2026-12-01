package com.filebridge.android

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okio.BufferedSink
import java.util.concurrent.TimeUnit

class MainActivity : Activity() {
    private val client = OkHttpClient.Builder().connectTimeout(8, TimeUnit.SECONDS).writeTimeout(10, TimeUnit.MINUTES).build()
    private lateinit var baseUrl: EditText
    private lateinit var token: EditText
    private lateinit var status: TextView
    private lateinit var progress: ProgressBar
    private lateinit var send: Button

    override fun onCreate(savedInstanceState: Bundle?) { super.onCreate(savedInstanceState); buildUi() }

    private fun buildUi() {
        val layout = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(30, 42, 30, 30) }
        layout.addView(TextView(this).apply { text = "FileBridge"; textSize = 30f })
        layout.addView(TextView(this).apply { text = "Transfert privé, sans adresse à saisir"; textSize = 16f })

        val scan = Button(this).apply { text = "Scanner le QR code du PC" }
        layout.addView(scan)
        scan.setOnClickListener { scanPairingCode() }

        val discover = Button(this).apply { text = "Découvrir un PC sur le Wi‑Fi" }
        layout.addView(discover)
        discover.setOnClickListener { status.text = "Recherche des PC FileBridge à proximité…"; discoverOnLocalNetwork() }

        val manual = TextView(this).apply { text = "Connexion manuelle de secours"; textSize = 14f; setPadding(0, 28, 0, 4) }
        layout.addView(manual)
        baseUrl = EditText(this).apply { hint = "Adresse du PC" }; layout.addView(baseUrl)
        token = EditText(this).apply { hint = "Code de session" }; layout.addView(token)

        send = Button(this).apply { text = "Choisir un fichier"; isEnabled = false }; layout.addView(send)
        progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply { max = 100; visibility = ProgressBar.GONE }; layout.addView(progress, ViewGroup.LayoutParams(-1, 18))
        status = TextView(this).apply { text = "Scannez le QR code affiché sur Windows pour commencer." }; layout.addView(status)
        send.setOnClickListener { chooseFile() }
        setContentView(layout)
    }

    private fun scanPairingCode() {
        status.text = "Ouverture du scanner…"
        GmsBarcodeScanning.getClient(this).startScan()
            .addOnSuccessListener { barcode -> applyPairingPayload(barcode.rawValue ?: "") }
            .addOnCanceledListener { status.text = "Scan annulé." }
            .addOnFailureListener { status.text = "Scanner indisponible. Utilisez la connexion manuelle." }
    }

    private fun applyPairingPayload(raw: String) {
        try {
            val parsed = Uri.parse(raw)
            if (parsed.scheme == "filebridge") {
                baseUrl.setText(parsed.getQueryParameter("url") ?: "")
                token.setText(parsed.getQueryParameter("token") ?: "")
            } else {
                baseUrl.setText(raw.substringBefore('?'))
                token.setText(Uri.parse(raw).getQueryParameter("token") ?: "")
            }
            send.isEnabled = baseUrl.text.isNotBlank() && token.text.isNotBlank()
            status.text = "PC associé. Vous pouvez choisir un fichier."
        } catch (e: Exception) { status.text = "QR code FileBridge invalide." }
    }

    private fun discoverOnLocalNetwork() {
        Thread {
            try {
                val socket = java.net.DatagramSocket().apply { broadcast = true; soTimeout = 1800 }
                val query = java.net.DatagramPacket("FILEBRIDGE_DISCOVER".toByteArray(), 19, java.net.InetAddress.getByName("255.255.255.255"), 47822)
                socket.send(query)
                val buffer = ByteArray(4096); val response = java.net.DatagramPacket(buffer, buffer.size); socket.receive(response); socket.close()
                val offer = String(response.data, 0, response.length)
                runOnUiThread { if (offer.startsWith("FILEBRIDGE_OFFER|")) applyPairingPayload(offer.removePrefix("FILEBRIDGE_OFFER|")) else status.text = "Aucun PC FileBridge trouvé." }
            } catch (_: Exception) { runOnUiThread { status.text = "Aucun PC trouvé. Vérifiez le Wi‑Fi ou utilisez le QR code." } }
        }.start()
    }

    private fun chooseFile() { startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply { type = "*/*"; addCategory(Intent.CATEGORY_OPENABLE) }, 42) }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) { super.onActivityResult(requestCode, resultCode, data); if (requestCode == 42 && resultCode == RESULT_OK && data?.data != null) upload(data.data!!) }

    private fun upload(uri: Uri) {
        val name = uri.lastPathSegment?.substringAfterLast('/') ?: "file.bin"
        val size = contentResolver.openAssetFileDescriptor(uri, "r")?.length ?: -1L
        if (size > 2L * 1024 * 1024 * 1024) { status.text = "Fichier trop volumineux (maximum 2 Go)"; return }
        send.isEnabled = false; progress.visibility = ProgressBar.VISIBLE; progress.progress = 0; status.text = "Préparation de $name…"
        Thread {
            try {
                val body = object : RequestBody() {
                    override fun contentType() = "application/octet-stream".toMediaType()
                    override fun contentLength() = size
                    override fun writeTo(sink: BufferedSink) {
                        contentResolver.openInputStream(uri)?.use { input ->
                            val buffer = ByteArray(64 * 1024); var total = 0L; var read: Int
                            while (input.read(buffer).also { read = it } != -1) { sink.write(buffer, 0, read); total += read; if (size > 0) runOnUiThread { progress.progress = (total * 100 / size).toInt().coerceIn(0, 100) } }
                        } ?: throw IllegalStateException("Impossible de lire le fichier")
                    }
                }
                val request = Request.Builder().url(baseUrl.text.toString().trimEnd('/') + "/api/files").header("X-FileBridge-Token", token.text.toString()).header("X-File-Name", name).post(body).build()
                client.newCall(request).execute().use { response -> runOnUiThread { status.text = if (response.isSuccessful) "Transfert terminé" else "Le PC a refusé le transfert (${response.code})" } }
            } catch (e: Exception) { runOnUiThread { status.text = "Connexion impossible : ${e.message ?: "erreur inconnue"}" } }
            finally { runOnUiThread { send.isEnabled = true; progress.visibility = ProgressBar.GONE } }
        }.start()
    }
}
