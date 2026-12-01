package com.filebridge.android

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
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
import okhttp3.RequestBody
import okio.BufferedSink
import java.util.concurrent.TimeUnit

class MainActivity : Activity() {
    private val client = OkHttpClient.Builder().connectTimeout(8, TimeUnit.SECONDS).writeTimeout(10, TimeUnit.MINUTES).build()
    private lateinit var baseUrl: EditText; private lateinit var token: EditText; private lateinit var status: TextView; private lateinit var progress: ProgressBar; private lateinit var send: Button
    private val navy = Color.rgb(10, 18, 32); private val surface = Color.rgb(18, 29, 49); private val blue = Color.rgb(25, 118, 255); private val muted = Color.rgb(160, 177, 201)

    override fun onCreate(savedInstanceState: Bundle?) { super.onCreate(savedInstanceState); window.statusBarColor = navy; buildUi() }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()
    private fun text(value: String, size: Float, color: Int = Color.WHITE, bold: Boolean = false) = TextView(this).apply { this.text = value; textSize = size; setTextColor(color); if (bold) typeface = Typeface.DEFAULT_BOLD }
    private fun card(): LinearLayout = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(18), dp(18), dp(18), dp(18)); background = GradientDrawable().apply { setColor(surface); cornerRadius = dp(18).toFloat() } }
    private fun primary(label: String) = Button(this).apply { text = label; isAllCaps = false; setTextColor(Color.WHITE); background = GradientDrawable().apply { setColor(blue); cornerRadius = dp(14).toFloat() }; minHeight = dp(52) }
    private fun gap(height: Int) = Space(this).apply { minimumHeight = dp(height) }

    private fun buildUi() {
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(navy) }
        val scroll = ScrollView(this); val content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(22), dp(28), dp(22), dp(18) ) }
        val header = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        header.addView(text("↔", 30f, blue, true), LinearLayout.LayoutParams(dp(42), dp(42)))
        header.addView(text("FileBridge", 28f, Color.WHITE, true).apply { setPadding(dp(10), 0, 0, 0) }, LinearLayout.LayoutParams(0, -2, 1f))
        header.addView(text("⋮", 28f, muted)); content.addView(header)
        content.addView(text("Transférez vos fichiers simplement et en privé.", 15f, muted)); content.addView(gap(20))

        val device = card(); val deviceHeader = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        deviceHeader.addView(text("T", 24f, Color.WHITE, true).apply { gravity = Gravity.CENTER; background = GradientDrawable().apply { setColor(Color.rgb(38, 65, 111)); shape = GradientDrawable.OVAL } }, LinearLayout.LayoutParams(dp(52), dp(52)))
        val deviceText = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(14), 0, 0, 0) }; deviceText.addView(text("Connecté à", 14f, muted)); deviceText.addView(text("Thomas-PC", 19f, Color.WHITE, true)); deviceHeader.addView(deviceText, LinearLayout.LayoutParams(0, -2, 1f)); deviceHeader.addView(text("● En ligne", 14f, Color.rgb(82, 214, 161), true)); device.addView(deviceHeader)
        device.addView(gap(15)); device.addView(text("⌁  Réseau direct sécurisé", 15f, Color.rgb(130, 190, 255))); content.addView(device)
        content.addView(gap(16))

        val transfer = card(); val transferTitle = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }; transferTitle.addView(text("↗", 25f, Color.WHITE, true).apply { gravity = Gravity.CENTER; background = GradientDrawable().apply { setColor(blue); shape = GradientDrawable.OVAL } }, LinearLayout.LayoutParams(dp(44), dp(44))); transferTitle.addView(text("Transfert en cours", 21f, Color.WHITE, true).apply { setPadding(dp(12), 0, 0, 0) }); transfer.addView(transferTitle)
        transfer.addView(gap(18)); transfer.addView(text("Vacances_plage.jpg", 18f, Color.WHITE, true)); transfer.addView(text("1,2 Go", 14f, muted));
        progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply { max = 100; progress = 68; progressTintList = android.content.res.ColorStateList.valueOf(blue) }; transfer.addView(progress, ViewGroup.LayoutParams(-1, dp(12)))
        val stats = LinearLayout(this).apply { gravity = Gravity.CENTER; setPadding(0, dp(18), 0, dp(18) ) }
        stats.addView(text("1,4 Go sur 2,1 Go", 13f, muted).apply { gravity = Gravity.CENTER }, LinearLayout.LayoutParams(0, -2, 1f)); stats.addView(text("32,5 Mo/s", 13f, muted).apply { gravity = Gravity.CENTER }, LinearLayout.LayoutParams(0, -2, 1f)); stats.addView(text("22 secondes restantes", 13f, muted).apply { gravity = Gravity.CENTER }, LinearLayout.LayoutParams(0, -2, 1f)); transfer.addView(stats)
        val pause = primary("Ⅱ  Mettre en pause"); transfer.addView(pause); val cancel = Button(this).apply { text = "✕  Annuler"; isAllCaps = false; setTextColor(Color.WHITE); background = GradientDrawable().apply { setColor(Color.TRANSPARENT); setStroke(dp(1), Color.rgb(78, 105, 150)); cornerRadius = dp(14).toFloat() } }; transfer.addView(cancel); content.addView(transfer)
        content.addView(gap(16))

        val pairing = card(); pairing.addView(text("Associer un nouvel appareil", 18f, Color.WHITE, true)); pairing.addView(text("Le QR code évite toute saisie d’adresse ou de token.", 13f, muted)); pairing.addView(gap(10)); val scan = primary("▣  Scanner le QR code du PC"); pairing.addView(scan); scan.setOnClickListener { scanPairingCode() }
        val discover = Button(this).apply { text = "Découvrir automatiquement sur le Wi‑Fi"; isAllCaps = false; setTextColor(Color.rgb(130, 190, 255)); background = GradientDrawable().apply { setColor(Color.TRANSPARENT); setStroke(dp(1), Color.rgb(55, 94, 150)); cornerRadius = dp(14).toFloat() } }; pairing.addView(discover); discover.setOnClickListener { status.text = "Recherche des PC FileBridge à proximité…"; discoverOnLocalNetwork() }
        val manual = text("Connexion manuelle de secours", 13f, muted, true); manual.setPadding(0, dp(18), 0, dp(4)); pairing.addView(manual)
        baseUrl = EditText(this).apply { hint = "Adresse du PC"; setTextColor(Color.WHITE); setHintTextColor(muted) }; pairing.addView(baseUrl)
        token = EditText(this).apply { hint = "Code de session"; setTextColor(Color.WHITE); setHintTextColor(muted) }; pairing.addView(token)
        send = primary("Choisir un fichier"); send.isEnabled = false; pairing.addView(send); content.addView(pairing)
        progress.visibility = View.GONE
        status = text("Scannez le QR code affiché sur Windows pour commencer.", 13f, muted); status.setPadding(0, dp(12), 0, 0); content.addView(status)
        content.addView(gap(12)); scroll.addView(content); root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        val bottom = LinearLayout(this).apply { setPadding(dp(8), dp(8), dp(8), dp(8)); setBackgroundColor(Color.rgb(12, 22, 39)) }
        listOf("↟\nTransférer", "□\nFichiers", "⚙\nParamètres").forEachIndexed { index, label -> bottom.addView(text(label, 12f, if (index == 0) Color.rgb(95, 166, 255) else muted).apply { gravity = Gravity.CENTER; setPadding(0, dp(6), 0, dp(6)) }, LinearLayout.LayoutParams(0, dp(55), 1f)) }; root.addView(bottom); setContentView(root)
        send.setOnClickListener { chooseFile() }
    }

    private fun scanPairingCode() { status.text = "Ouverture du scanner…"; GmsBarcodeScanning.getClient(this).startScan().addOnSuccessListener { applyPairingPayload(it.rawValue ?: "") }.addOnCanceledListener { status.text = "Scan annulé." }.addOnFailureListener { status.text = "Scanner indisponible. Utilisez la connexion manuelle." } }
    private fun applyPairingPayload(raw: String) { try { val parsed = Uri.parse(raw); if (parsed.scheme == "filebridge") { baseUrl.setText(parsed.getQueryParameter("url") ?: ""); token.setText(parsed.getQueryParameter("token") ?: "") } else { baseUrl.setText(raw.substringBefore('?')); token.setText(Uri.parse(raw).getQueryParameter("token") ?: "") }; send.isEnabled = baseUrl.text.isNotBlank() && token.text.isNotBlank(); status.text = "PC associé. Vous pouvez choisir un fichier." } catch (_: Exception) { status.text = "QR code FileBridge invalide." } }
    private fun discoverOnLocalNetwork() { Thread { try { val socket = java.net.DatagramSocket().apply { broadcast = true; soTimeout = 1800 }; val bytes = "FILEBRIDGE_DISCOVER".toByteArray(); socket.send(java.net.DatagramPacket(bytes, bytes.size, java.net.InetAddress.getByName("255.255.255.255"), 47822)); val buffer = ByteArray(4096); val response = java.net.DatagramPacket(buffer, buffer.size); socket.receive(response); socket.close(); val offer = String(response.data, 0, response.length); runOnUiThread { if (offer.startsWith("FILEBRIDGE_OFFER|")) applyPairingPayload(offer.removePrefix("FILEBRIDGE_OFFER|")) else status.text = "Aucun PC FileBridge trouvé." } } catch (_: Exception) { runOnUiThread { status.text = "Aucun PC trouvé. Vérifiez le Wi‑Fi ou utilisez le QR code." } } }.start() }
    private fun chooseFile() { startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply { type = "*/*"; addCategory(Intent.CATEGORY_OPENABLE) }, 42) }
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) { super.onActivityResult(requestCode, resultCode, data); if (requestCode == 42 && resultCode == RESULT_OK && data?.data != null) upload(data.data!!) }
    private fun upload(uri: Uri) { val name = uri.lastPathSegment?.substringAfterLast('/') ?: "file.bin"; val size = contentResolver.openAssetFileDescriptor(uri, "r")?.length ?: -1L; if (size > 2L * 1024 * 1024 * 1024) { status.text = "Fichier trop volumineux (maximum 2 Go)"; return }; send.isEnabled = false; progress.visibility = View.VISIBLE; progress.progress = 0; status.text = "Préparation de $name…"; Thread { try { val body = object : RequestBody() { override fun contentType() = "application/octet-stream".toMediaType(); override fun contentLength() = size; override fun writeTo(sink: BufferedSink) { contentResolver.openInputStream(uri)?.use { input -> val buffer = ByteArray(64 * 1024); var total = 0L; var read: Int; while (input.read(buffer).also { read = it } != -1) { sink.write(buffer, 0, read); total += read; if (size > 0) runOnUiThread { progress.progress = (total * 100 / size).toInt().coerceIn(0, 100) } } } ?: throw IllegalStateException("Impossible de lire le fichier") } }; val request = Request.Builder().url(baseUrl.text.toString().trimEnd('/') + "/api/files").header("X-FileBridge-Token", token.text.toString()).header("X-File-Name", name).post(body).build(); client.newCall(request).execute().use { response -> runOnUiThread { status.text = if (response.isSuccessful) "Transfert terminé" else "Le PC a refusé le transfert (${response.code})" } } } catch (e: Exception) { runOnUiThread { status.text = "Connexion impossible : ${e.message ?: "erreur inconnue"}" } } finally { runOnUiThread { send.isEnabled = true; progress.visibility = View.GONE } } }.start() }
}
