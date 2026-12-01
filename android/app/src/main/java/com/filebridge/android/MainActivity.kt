package com.filebridge.android

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okio.BufferedSink
import java.util.concurrent.TimeUnit

class MainActivity : Activity() {

    private val client = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .writeTimeout(10, TimeUnit.MINUTES)
        .build()

    private lateinit var baseUrl: EditText
    private lateinit var token: EditText
    private lateinit var status: TextView
    private lateinit var progress: ProgressBar
    private lateinit var send: Button

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        buildUi()
    }

    private fun buildUi() {
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(30, 42, 30, 30)
        }

        layout.addView(TextView(this).apply {
            text = "FileBridge"
            textSize = 30f
        })
        layout.addView(TextView(this).apply {
            text = "Connexion privée au PC"
            textSize = 16f
        })

        baseUrl = EditText(this).apply {
            hint = "Adresse du PC, ex. http://192.168.1.10:47821"
        }
        layout.addView(baseUrl)

        token = EditText(this).apply { hint = "Code de session" }
        layout.addView(token)

        send = Button(this).apply { text = "Choisir un fichier" }
        layout.addView(send)

        progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            visibility = ProgressBar.GONE
        }
        layout.addView(progress, ViewGroup.LayoutParams(-1, 18))

        status = TextView(this).apply {
            text = "Connectez les deux appareils au même Wi‑Fi ou au point d’accès FileBridge."
        }
        layout.addView(status)

        send.setOnClickListener { chooseFile() }
        setContentView(layout)
    }

    private fun chooseFile() {
        startActivityForResult(
            Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                type = "*/*"
                addCategory(Intent.CATEGORY_OPENABLE)
            },
            42
        )
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == 42 && resultCode == RESULT_OK && data?.data != null) {
            upload(data.data!!)
        }
    }

    /** Recupere le nom affiche et la taille annoncee par le fournisseur de documents. */
    private fun queryFile(uri: Uri): Pair<String, Long> {
        var name = uri.lastPathSegment?.substringAfterLast('/') ?: "file.bin"
        var size = -1L

        contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            val sizeIndex = cursor.getColumnIndex(OpenableColumns.SIZE)
            if (cursor.moveToFirst()) {
                if (nameIndex >= 0) cursor.getString(nameIndex)?.let { name = it }
                if (sizeIndex >= 0 && !cursor.isNull(sizeIndex)) size = cursor.getLong(sizeIndex)
            }
        }
        return name to size
    }

    private fun upload(uri: Uri) {
        val (name, size) = queryFile(uri)
        val maxBytes = 2L * 1024 * 1024 * 1024

        if (size > maxBytes) {
            status.text = "Fichier trop volumineux (maximum 2 Go)"
            return
        }

        val url = baseUrl.text.toString().trim().trimEnd('/') + "/api/files"
        val sessionToken = token.text.toString().trim()

        send.isEnabled = false
        progress.visibility = ProgressBar.VISIBLE
        progress.progress = 0
        status.text = "Préparation de $name…"

        Thread {
            try {
                val body = buildBody(uri, size)
                val request = Request.Builder()
                    .url(url)
                    .header("X-FileBridge-Token", sessionToken)
                    .header("X-File-Name", name)
                    .post(body)
                    .build()

                client.newCall(request).execute().use { response ->
                    runOnUiThread {
                        status.text = if (response.isSuccessful) {
                            "Transfert terminé"
                        } else {
                            "Le PC a refusé le transfert (${response.code})"
                        }
                    }
                }
            } catch (e: Exception) {
                runOnUiThread {
                    status.text = "Connexion impossible : ${e.message ?: "erreur inconnue"}"
                }
            } finally {
                runOnUiThread {
                    send.isEnabled = true
                    progress.visibility = ProgressBar.GONE
                }
            }
        }.start()
    }

    /**
     * Envoie le fichier en flux pour eviter de charger des fichiers volumineux en memoire.
     * Si la taille est inconnue, on retombe sur une lecture complete (comme dans le prototype).
     */
    private fun buildBody(uri: Uri, size: Long): RequestBody {
        val mediaType = "application/octet-stream".toMediaType()

        if (size < 0) {
            val bytes = contentResolver.openInputStream(uri)?.use { it.readBytes() }
                ?: throw IllegalStateException("Impossible de lire le fichier")
            return bytes.toRequestBody(mediaType)
        }

        return object : RequestBody() {
            override fun contentType() = mediaType
            override fun contentLength() = size

            override fun writeTo(sink: BufferedSink) {
                contentResolver.openInputStream(uri)?.use { input ->
                    val buffer = ByteArray(64 * 1024)
                    var total = 0L
                    while (true) {
                        val read = input.read(buffer)
                        if (read == -1) break
                        sink.write(buffer, 0, read)
                        total += read
                        val percent = (total * 100 / size).toInt().coerceIn(0, 100)
                        runOnUiThread { progress.progress = percent }
                    }
                } ?: throw IllegalStateException("Impossible de lire le fichier")
            }
        }
    }
}
