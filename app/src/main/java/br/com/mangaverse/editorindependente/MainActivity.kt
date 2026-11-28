package br.com.mangaverse.editorindependente

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.MediaController
import android.widget.ScrollView
import android.widget.TextView
import android.widget.VideoView

class MainActivity : Activity() {
    private data class MediaItem(val uri: Uri, val name: String, val mimeType: String)

    private val mediaItems = mutableListOf<MediaItem>()
    private lateinit var status: TextView
    private lateinit var previewLabel: TextView
    private lateinit var imagePreview: ImageView
    private lateinit var videoPreview: VideoView
    private lateinit var mediaList: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(12))
        }
        val title = TextView(this).apply {
            text = getString(br.com.mangaverse.editorindependente.R.string.app_name)
            textSize = 22f
            setPadding(0, 0, 0, dp(8))
        }
        status = TextView(this).apply {
            text = "Importe imagens ou vídeos para começar."
            textSize = 15f
            setPadding(0, 0, 0, dp(8))
        }
        val importButton = Button(this).apply {
            text = "Importar imagens e vídeos"
            setOnClickListener { openMediaPicker() }
        }
        previewLabel = TextView(this).apply {
            text = "Pré-visualização"
            gravity = Gravity.CENTER
            textSize = 16f
        }
        imagePreview = ImageView(this).apply {
            adjustViewBounds = true
            scaleType = ImageView.ScaleType.FIT_CENTER
            visibility = View.GONE
        }
        videoPreview = VideoView(this).apply { visibility = View.GONE }
        val preview = FrameLayout(this).apply {
            setBackgroundColor(0xFFF1F3F5.toInt())
            addView(previewLabel, FrameLayout.LayoutParams(-1, -1))
            addView(imagePreview, FrameLayout.LayoutParams(-1, -1))
            addView(videoPreview, FrameLayout.LayoutParams(-1, -1))
        }
        val listTitle = TextView(this).apply {
            text = "Mídias importadas (toque para abrir)"
            textSize = 15f
            setPadding(0, dp(10), 0, dp(4))
        }
        mediaList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val listScroll = ScrollView(this).apply { addView(mediaList) }

        root.addView(title)
        root.addView(status)
        root.addView(importButton)
        root.addView(preview, LinearLayout.LayoutParams(-1, 0, 1f))
        root.addView(listTitle)
        root.addView(listScroll, LinearLayout.LayoutParams(-1, dp(150)))
        setContentView(root)
    }

    private fun openMediaPicker() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("image/*", "video/*"))
            putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
        }
        startActivityForResult(intent, REQUEST_MEDIA)
    }

    @Deprecated("Usa o seletor de documentos do Android para manter acesso às mídias")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQUEST_MEDIA || resultCode != RESULT_OK || data == null) return

        val selected = mutableListOf<Uri>()
        data.clipData?.let { clip ->
            for (index in 0 until clip.itemCount) selected.add(clip.getItemAt(index).uri)
        }
        if (selected.isEmpty()) data.data?.let { selected.add(it) }
        if (selected.isEmpty()) {
            status.text = "Nenhuma mídia foi selecionada."
            return
        }

        val readFlags = data.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION
        selected.forEach { uri ->
            try {
                contentResolver.takePersistableUriPermission(uri, readFlags)
            } catch (_: SecurityException) {
                // Alguns provedores não oferecem permissão persistente; ainda tentamos usar a URI nesta sessão.
            } catch (_: IllegalArgumentException) {
                // A URI continua podendo ser aberta se o provedor mantiver o acesso concedido.
            }
            if (mediaItems.none { it.uri == uri }) {
                mediaItems.add(MediaItem(uri, displayName(uri), contentResolver.getType(uri).orEmpty()))
            }
        }
        status.text = "${mediaItems.size} mídia(s) na lista. Os arquivos originais não foram copiados nem alterados."
        refreshMediaList()
        if (mediaItems.isNotEmpty()) showMedia(mediaItems.lastIndex)
    }

    private fun displayName(uri: Uri): String {
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val column = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (column >= 0) cursor.getString(column)?.let { return it }
            }
        }
        return uri.lastPathSegment ?: "Mídia sem nome"
    }

    private fun refreshMediaList() {
        mediaList.removeAllViews()
        mediaItems.forEachIndexed { index, item ->
            val kind = if (isVideo(item)) "Vídeo" else "Imagem"
            mediaList.addView(Button(this).apply {
                text = "$kind · ${item.name}"
                isAllCaps = false
                setOnClickListener { showMedia(index) }
            })
        }
    }

    private fun showMedia(index: Int) {
        val item = mediaItems.getOrNull(index) ?: return
        try {
            videoPreview.stopPlayback()
            videoPreview.visibility = View.GONE
            imagePreview.setImageDrawable(null)
            imagePreview.visibility = View.GONE
            previewLabel.visibility = View.GONE

            if (isVideo(item)) {
                val controls = MediaController(this)
                controls.setAnchorView(videoPreview)
                videoPreview.setMediaController(controls)
                videoPreview.setVideoURI(item.uri)
                videoPreview.visibility = View.VISIBLE
            } else {
                imagePreview.setImageURI(item.uri)
                imagePreview.visibility = View.VISIBLE
            }
            status.text = "${item.name} · ${if (isVideo(item)) "vídeo" else "imagem"}"
        } catch (_: Exception) {
            previewLabel.text = "Não foi possível abrir esta mídia."
            previewLabel.visibility = View.VISIBLE
            status.text = "Falha ao abrir ${item.name}. Confira se o arquivo ainda está acessível."
        }
    }

    private fun isVideo(item: MediaItem): Boolean =
        item.mimeType.startsWith("video/") || VIDEO_EXTENSIONS.any { item.name.endsWith(".$it", ignoreCase = true) }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    companion object {
        private const val REQUEST_MEDIA = 4107
        private val VIDEO_EXTENSIONS = setOf("mp4", "m4v", "mov", "webm", "3gp", "mkv")
    }
}
