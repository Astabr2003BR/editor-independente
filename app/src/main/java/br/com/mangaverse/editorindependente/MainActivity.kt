package br.com.mangaverse.editorindependente

import android.app.Activity
import android.content.Intent
import android.media.MediaMetadataRetriever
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
import android.widget.SeekBar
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
    private lateinit var trimPanel: LinearLayout
    private lateinit var trimStart: SeekBar
    private lateinit var trimEnd: SeekBar
    private lateinit var trimStartLabel: TextView
    private lateinit var trimEndLabel: TextView
    private lateinit var trimButton: Button
    private var selectedVideoIndex = -1
    private var videoDurationMs = 0L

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

        trimStartLabel = TextView(this)
        trimEndLabel = TextView(this)
        trimStart = SeekBar(this).apply { max = SEEK_RANGE }
        trimEnd = SeekBar(this).apply { max = SEEK_RANGE; progress = SEEK_RANGE }
        trimButton = Button(this).apply {
            text = "Cortar e salvar vídeo…"
            setOnClickListener { requestTrimDestination() }
        }
        trimPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setPadding(0, dp(4), 0, dp(4))
            addView(trimStartLabel)
            addView(trimStart)
            addView(trimEndLabel)
            addView(trimEnd)
            addView(trimButton)
        }
        attachTrimListeners()

        val listTitle = TextView(this).apply {
            text = "Mídias importadas (toque para abrir)"
            textSize = 15f
            setPadding(0, dp(6), 0, dp(4))
        }
        mediaList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val listScroll = ScrollView(this).apply { addView(mediaList) }

        root.addView(title)
        root.addView(status)
        root.addView(importButton)
        root.addView(preview, LinearLayout.LayoutParams(-1, 0, 1f))
        root.addView(trimPanel)
        root.addView(listTitle)
        root.addView(listScroll, LinearLayout.LayoutParams(-1, dp(125)))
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
        if (requestCode == REQUEST_TRIM_DESTINATION) {
            if (resultCode == RESULT_OK && data?.data != null) startTrim(data.data!!)
            return
        }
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
            trimPanel.visibility = View.GONE
            selectedVideoIndex = -1
            videoDurationMs = 0L

            if (isVideo(item)) {
                val controls = MediaController(this)
                controls.setAnchorView(videoPreview)
                videoPreview.setMediaController(controls)
                videoPreview.setVideoURI(item.uri)
                videoPreview.visibility = View.VISIBLE
                videoDurationMs = readDurationMs(item.uri)
                if (videoDurationMs > 0L) {
                    selectedVideoIndex = index
                    trimStart.progress = 0
                    trimEnd.progress = SEEK_RANGE
                    updateTrimLabels()
                    trimPanel.visibility = View.VISIBLE
                } else {
                    status.text = "Não consegui ler a duração deste vídeo; o corte não está disponível."
                }
            } else {
                imagePreview.setImageURI(item.uri)
                imagePreview.visibility = View.VISIBLE
            }
            if (status.text.isNullOrBlank() || status.text.startsWith("Importe")) {
                status.text = "${item.name} · ${if (isVideo(item)) "vídeo" else "imagem"}"
            } else if (videoDurationMs > 0L || !isVideo(item)) {
                status.text = "${item.name} · ${if (isVideo(item)) "vídeo" else "imagem"}"
            }
        } catch (_: Exception) {
            previewLabel.text = "Não foi possível abrir esta mídia."
            previewLabel.visibility = View.VISIBLE
            status.text = "Falha ao abrir ${item.name}. Confira se o arquivo ainda está acessível."
        }
    }

    private fun readDurationMs(uri: Uri): Long {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(this, uri)
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
        } catch (_: Exception) {
            0L
        } finally {
            try { retriever.release() } catch (_: Exception) { }
        }
    }

    private fun attachTrimListeners() {
        trimStart.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar, progress: Int, fromUser: Boolean) {
                if (fromUser && progress >= trimEnd.progress) seekBar.progress = (trimEnd.progress - 1).coerceAtLeast(0)
                updateTrimLabels()
                if (fromUser && videoDurationMs > 0L) videoPreview.seekTo(progressToMs(seekBar.progress).coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
            }
            override fun onStartTrackingTouch(seekBar: SeekBar) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar) = Unit
        })
        trimEnd.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar, progress: Int, fromUser: Boolean) {
                if (fromUser && progress <= trimStart.progress) seekBar.progress = (trimStart.progress + 1).coerceAtMost(SEEK_RANGE)
                updateTrimLabels()
                if (fromUser && videoDurationMs > 0L) videoPreview.seekTo(progressToMs(seekBar.progress).coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
            }
            override fun onStartTrackingTouch(seekBar: SeekBar) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar) = Unit
        })
    }

    private fun updateTrimLabels() {
        trimStartLabel.text = "Início: ${formatTime(progressToMs(trimStart.progress))}"
        trimEndLabel.text = "Fim: ${formatTime(progressToMs(trimEnd.progress))}"
    }

    private fun progressToMs(progress: Int): Long = TrimSelection.toMilliseconds(videoDurationMs, progress)

    private fun requestTrimDestination() {
        if (selectedVideoIndex !in mediaItems.indices) return
        if (!TrimSelection.isValid(videoDurationMs, trimStart.progress, trimEnd.progress)) {
            status.text = "Escolha um trecho maior que zero."
            return
        }
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "video/mp4"
            putExtra(Intent.EXTRA_TITLE, "VerseStudio_cortado.mp4")
            addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        }
        try {
            startActivityForResult(intent, REQUEST_TRIM_DESTINATION)
        } catch (_: Exception) {
            status.text = "Não foi possível abrir o seletor para salvar o vídeo."
        }
    }

    private fun startTrim(destination: Uri) {
        val item = mediaItems.getOrNull(selectedVideoIndex) ?: return
        val startMs = progressToMs(trimStart.progress)
        val endMs = progressToMs(trimEnd.progress)
        if (!TrimSelection.isValid(videoDurationMs, trimStart.progress, trimEnd.progress)) {
            status.text = "Escolha um trecho maior que zero."
            return
        }
        trimButton.isEnabled = false
        status.text = "Cortando vídeo… não feche o app."
        Thread {
            try {
                val result = VideoTrimmer.trim(contentResolver, item.uri, destination, startMs, endMs)
                runOnUiThread {
                    trimButton.isEnabled = true
                    val snappedStartMs = result.actualStartUs / 1_000L
                    status.text = "Corte salvo. O início foi ajustado ao quadro-chave ${formatTime(snappedStartMs)}."
                }
            } catch (error: Exception) {
                runOnUiThread {
                    trimButton.isEnabled = true
                    status.text = error.message ?: "Falha ao cortar o vídeo."
                }
            }
        }.start()
    }

    private fun formatTime(milliseconds: Long): String {
        val totalSeconds = milliseconds / 1_000L
        val minutes = totalSeconds / 60L
        val seconds = totalSeconds % 60L
        val millis = milliseconds % 1_000L
        return String.format(java.util.Locale.ROOT, "%02d:%02d.%03d", minutes, seconds, millis)
    }

    private fun isVideo(item: MediaItem): Boolean =
        item.mimeType.startsWith("video/") || VIDEO_EXTENSIONS.any { item.name.endsWith(".$it", ignoreCase = true) }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    companion object {
        private const val REQUEST_MEDIA = 4107
        private const val REQUEST_TRIM_DESTINATION = 4108
        private const val SEEK_RANGE = TrimSelection.PROGRESS_RANGE
        private val VIDEO_EXTENSIONS = setOf("mp4", "m4v", "mov", "webm", "3gp", "mkv")
    }
}
