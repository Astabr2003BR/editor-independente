package br.com.mangaverse.editorindependente

import android.app.Activity
import android.content.Intent
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import org.json.JSONArray
import org.json.JSONObject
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
    private val timeline = ProjectTimeline()
    private lateinit var timelineList: LinearLayout
    private lateinit var timelineCountLabel: TextView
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
    private lateinit var exportTimelineButton: Button
    private var pendingExportClips: List<TimelineClip>? = null
    private var pendingPreparedTimeline: Media3TimelineExporter.PreparedTimeline? = null
    private lateinit var mediaCountLabel: TextView
    private lateinit var trimUnavailableHint: TextView
    private var selectedVideoIndex = -1
    private var currentMediaIndex = -1
    private var videoDurationMs = 0L

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = VerseUiKit.background
        window.navigationBarColor = VerseUiKit.background
        window.decorView.systemUiVisibility = 0

        val scroll = ScrollView(this).apply {
            isFillViewport = true
            clipToPadding = false
            setBackgroundColor(VerseUiKit.background)
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(12), dp(18), dp(22))
        }

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val mark = VerseUiKit.text(this, "VS", 14f, VerseUiKit.darkInk, true).apply {
            gravity = Gravity.CENTER
            background = VerseUiKit.rounded(VerseUiKit.accent, dp(14))
        }
        header.addView(mark, LinearLayout.LayoutParams(dp(44), dp(44)))
        val brand = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(11), 0, 0, 0)
        }
        brand.addView(VerseUiKit.text(this, "Verse Studio", 21f, VerseUiKit.textPrimary, true))
        brand.addView(VerseUiKit.text(this, "EDIÇÃO LOCAL · INDEPENDENTE", 10f, VerseUiKit.textMuted, true))
        header.addView(brand, LinearLayout.LayoutParams(0, -2, 1f))
        val importButton = Button(this).apply {
            text = "+  Importar"
            VerseUiKit.actionButton(this, primary = true)
            setOnClickListener { openMediaPicker() }
        }
        header.addView(importButton)
        root.addView(header)

        val statusCard = VerseUiKit.card(this, 12).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val statusDot = VerseUiKit.text(this, "●", 12f, VerseUiKit.accent, true)
        statusCard.addView(statusDot, LinearLayout.LayoutParams(dp(20), -2))
        status = VerseUiKit.text(this, "Importe vídeos, imagens ou áudio para começar.", 13f, VerseUiKit.textMuted)
        statusCard.addView(status, LinearLayout.LayoutParams(0, -2, 1f))
        root.addView(statusCard, marginParams(top = 14, bottom = 14))

        val previewCard = VerseUiKit.card(this, 12)
        val previewHeading = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        previewHeading.addView(VerseUiKit.text(this, "PRÉVIA", 12f, VerseUiKit.textPrimary, true), LinearLayout.LayoutParams(0, -2, 1f))
        previewHeading.addView(VerseUiKit.text(this, "LOCAL", 10f, VerseUiKit.accent, true))
        previewCard.addView(previewHeading)
        previewCard.addView(VerseUiKit.space(this, 10))

        previewLabel = VerseUiKit.text(this, "Sua prévia aparece aqui", 14f, VerseUiKit.textMuted).apply {
            gravity = Gravity.CENTER
        }
        imagePreview = ImageView(this).apply {
            adjustViewBounds = false
            scaleType = ImageView.ScaleType.FIT_CENTER
            visibility = View.GONE
        }
        videoPreview = VideoView(this).apply { visibility = View.GONE }
        val preview = FrameLayout(this).apply {
            background = VerseUiKit.rounded(0xFF06080C.toInt(), dp(14), VerseUiKit.border, dp(1))
            addView(previewLabel, FrameLayout.LayoutParams(-1, -1))
            addView(imagePreview, FrameLayout.LayoutParams(-1, -1))
            addView(videoPreview, FrameLayout.LayoutParams(-1, -1))
        }
        previewCard.addView(preview, LinearLayout.LayoutParams(-1, dp(228)))
        previewCard.addView(VerseUiKit.space(this, 9))
        previewCard.addView(VerseUiKit.text(this, "Ao salvar, use outro nome para proteger o original.", 11f, VerseUiKit.textMuted))
        root.addView(previewCard, LinearLayout.LayoutParams(-1, -2))

        trimStartLabel = VerseUiKit.text(this, "Início: 00:00.000", 12f, VerseUiKit.textPrimary, true)
        trimEndLabel = VerseUiKit.text(this, "Fim: 00:00.000", 12f, VerseUiKit.textPrimary, true)
        trimStart = SeekBar(this).apply { max = SEEK_RANGE; VerseUiKit.styleSeekBar(this) }
        trimEnd = SeekBar(this).apply { max = SEEK_RANGE; progress = SEEK_RANGE; VerseUiKit.styleSeekBar(this) }
        trimButton = Button(this).apply {
            text = "Cortar e salvar MP4"
            VerseUiKit.actionButton(this, primary = true)
            setOnClickListener { requestTrimDestination() }
        }
        trimPanel = VerseUiKit.card(this, 14).apply {
            visibility = View.GONE
            addView(VerseUiKit.text(this@MainActivity, "Corte de vídeo", 16f, VerseUiKit.textPrimary, true))
            addView(VerseUiKit.text(this@MainActivity, "Ajuste o trecho; o corte é salvo como um novo MP4.", 11f, VerseUiKit.textMuted))
            addView(VerseUiKit.space(this@MainActivity, 8))
            addView(trimStartLabel)
            addView(trimStart)
            addView(trimEndLabel)
            addView(trimEnd)
            addView(trimButton, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        }
        root.addView(trimPanel, marginParams(top = 12))
        trimUnavailableHint = VerseUiKit.text(this, "Selecione um vídeo na sessão para habilitar o corte.", 12f, VerseUiKit.textMuted).apply {
            gravity = Gravity.CENTER
            background = VerseUiKit.rounded(VerseUiKit.panel, dp(13), VerseUiKit.border, dp(1))
            setPadding(dp(14), dp(13), dp(14), dp(13))
        }
        root.addView(trimUnavailableHint, marginParams(top = 12))
        attachTrimListeners()

        val libraryCard = VerseUiKit.card(this, 14)
        val libraryHeading = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        libraryHeading.addView(VerseUiKit.text(this, "Mídias da sessão", 15f, VerseUiKit.textPrimary, true), LinearLayout.LayoutParams(0, -2, 1f))
        mediaCountLabel = VerseUiKit.text(this, "0 itens", 11f, VerseUiKit.textMuted)
        libraryHeading.addView(mediaCountLabel)
        libraryCard.addView(libraryHeading)
        libraryCard.addView(VerseUiKit.text(this, "Toque em um item para abrir na prévia.", 11f, VerseUiKit.textMuted))
        libraryCard.addView(VerseUiKit.space(this, 10))
        mediaList = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val listScroll = android.widget.HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(mediaList)
        }
        libraryCard.addView(listScroll, LinearLayout.LayoutParams(-1, dp(76)))
        root.addView(libraryCard, marginParams(top = 12))

        val timelineCard = VerseUiKit.card(this, 14)
        val timelineHeader = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        timelineHeader.addView(VerseUiKit.text(this, "Timeline do projeto", 15f, VerseUiKit.textPrimary, true), LinearLayout.LayoutParams(0, -2, 1f))
        timelineCountLabel = VerseUiKit.text(this, "0 clipes", 11f, VerseUiKit.textMuted)
        timelineHeader.addView(timelineCountLabel)
        timelineCard.addView(timelineHeader)
        timelineCard.addView(VerseUiKit.text(this, "Transcodifica vídeo, imagem (5 s padrão) e áudio em sequência para MP4 H.264/AAC, conforme os codecs do Android.", 11f, VerseUiKit.textMuted))
        timelineList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        timelineCard.addView(timelineList)
        val timelineActions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val saveProjectButton = Button(this).apply {
            text = "Salvar projeto"
            VerseUiKit.actionButton(this, primary = true)
            setOnClickListener { saveProject(); status.text = "Projeto salvo neste aparelho. Os originais permanecem intactos." }
        }
        val reopenProjectButton = Button(this).apply {
            text = "Reabrir"
            VerseUiKit.actionButton(this, primary = false)
            setOnClickListener { restoreProject(); status.text = "Projeto reaberto. Confira o acesso às mídias." }
        }
        timelineActions.addView(saveProjectButton, LinearLayout.LayoutParams(0, -2, 1f))
        timelineActions.addView(reopenProjectButton, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(8) })
        timelineCard.addView(timelineActions, marginParams(top = 10))
        exportTimelineButton = Button(this).apply {
            text = "Exportar sequência MP4"
            VerseUiKit.actionButton(this, primary = true)
            setOnClickListener { requestTimelineExport() }
        }
        timelineCard.addView(exportTimelineButton, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        root.addView(timelineCard, marginParams(top = 12))

        scroll.addView(root)
        setContentView(scroll)
        restoreProject()
    }

    private fun marginParams(top: Int = 0, bottom: Int = 0): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(-1, -2).apply {
            if (top > 0) topMargin = dp(top)
            if (bottom > 0) bottomMargin = dp(bottom)
        }

    private fun openMediaPicker() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("image/*", "video/*", "audio/*"))
            putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
        }
        startActivityForResult(intent, REQUEST_MEDIA)
    }

    @Deprecated("Usa o seletor de documentos do Android para manter acesso às mídias")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQUEST_EXPORT_DESTINATION) {
            val prepared = pendingPreparedTimeline
            pendingPreparedTimeline = null
            pendingExportClips = null
            if (resultCode == RESULT_OK && data?.data != null && prepared != null) startTimelineExport(prepared, data.data!!)
            else status.text = "Exportação cancelada; nenhum original foi alterado."
            return
        }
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
        mediaCountLabel.text = if (mediaItems.size == 1) "1 item" else "${mediaItems.size} itens"
        mediaItems.forEachIndexed { index, item ->
            val kind = when (TimelineExportPlan.kindOf(TimelineClip(item.uri.toString(), item.name, item.mimeType))) {
                TimelineMediaKind.VIDEO -> "VÍDEO"
                TimelineMediaKind.IMAGE -> "IMAGEM"
                TimelineMediaKind.AUDIO -> "ÁUDIO"
                null -> "MÍDIA"
            }
            val tile = VerseUiKit.text(this, "$kind\n${item.name}", 11f, VerseUiKit.textPrimary, true).apply {
                maxLines = 2
                ellipsize = android.text.TextUtils.TruncateAt.END
                setPadding(dp(11), dp(7), dp(11), dp(7))
                VerseUiKit.clickSurface(this, this@MainActivity, selected = index == currentMediaIndex)
                setOnClickListener { showMedia(index) }
            }
            val addToTimeline = Button(this).apply {
                text = "+ Timeline"
                VerseUiKit.actionButton(this, primary = false)
                setOnClickListener {
                    val clip = TimelineClip(item.uri.toString(), item.name, item.mimeType)
                    if (timeline.add(clip)) {
                        refreshTimeline()
                        saveProject()
                        status.text = "${item.name} adicionado à timeline."
                    } else status.text = "Essa mídia já está na timeline."
                }
            }
            val mediaTile = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                addView(tile, LinearLayout.LayoutParams(-1, 0, 1f))
                addView(addToTimeline, LinearLayout.LayoutParams(-1, dp(40)))
            }
            val params = LinearLayout.LayoutParams(dp(154), -1).apply { marginEnd = dp(8) }
            mediaList.addView(mediaTile, params)
        }
    }

    private fun showMedia(index: Int) {
        val item = mediaItems.getOrNull(index) ?: return
        val itemKind = TimelineExportPlan.kindOf(TimelineClip(item.uri.toString(), item.name, item.mimeType))
        currentMediaIndex = index
        try {
            videoPreview.stopPlayback()
            videoPreview.visibility = View.GONE
            imagePreview.setImageDrawable(null)
            imagePreview.visibility = View.GONE
            previewLabel.visibility = View.GONE
            trimPanel.visibility = View.GONE
            trimUnavailableHint.visibility = View.VISIBLE
            trimUnavailableHint.text = "Selecione um vídeo na sessão para habilitar o corte."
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
                    trimUnavailableHint.visibility = View.GONE
                } else {
                    trimUnavailableHint.text = "Não foi possível ler a duração; o corte está indisponível neste vídeo."
                    status.text = "Não consegui ler a duração deste vídeo; o corte não está disponível."
                }
            } else if (itemKind == TimelineMediaKind.IMAGE) {
                imagePreview.setImageURI(item.uri)
                imagePreview.visibility = View.VISIBLE
            } else {
                previewLabel.text = "Áudio importado · será incluído na timeline"
                previewLabel.visibility = View.VISIBLE
            }
            if (status.text.isNullOrBlank() || status.text.startsWith("Importe")) {
                status.text = "${item.name} · ${when (itemKind) { TimelineMediaKind.VIDEO -> "vídeo"; TimelineMediaKind.IMAGE -> "imagem"; TimelineMediaKind.AUDIO -> "áudio"; null -> "mídia" }}"
            } else if (videoDurationMs > 0L || !isVideo(item)) {
                status.text = "${item.name} · ${when (itemKind) { TimelineMediaKind.VIDEO -> "vídeo"; TimelineMediaKind.IMAGE -> "imagem"; TimelineMediaKind.AUDIO -> "áudio"; null -> "mídia" }}"
            }
        } catch (_: Exception) {
            videoPreview.visibility = View.GONE
            imagePreview.visibility = View.GONE
            trimPanel.visibility = View.GONE
            trimUnavailableHint.visibility = View.VISIBLE
            previewLabel.text = "Não foi possível abrir esta mídia."
            previewLabel.visibility = View.VISIBLE
            status.text = "Falha ao abrir ${item.name}. Confira se o arquivo ainda está acessível."
        }
        refreshMediaList()
    }

    private fun refreshTimeline() {
        timelineList.removeAllViews()
        timelineCountLabel.text = if (timeline.items.size == 1) "1 clipe" else "${timeline.items.size} clipes"
        timeline.items.forEachIndexed { index, clip ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = VerseUiKit.rounded(VerseUiKit.panel, dp(10), VerseUiKit.border, dp(1))
                setPadding(dp(8), dp(4), dp(4), dp(4))
            }
            val kind = when (TimelineExportPlan.kindOf(clip)) {
                TimelineMediaKind.VIDEO -> "VÍDEO"
                TimelineMediaKind.IMAGE -> "IMAGEM"
                TimelineMediaKind.AUDIO -> "ÁUDIO"
                null -> "MÍDIA"
            }
            row.addView(VerseUiKit.text(this, "${index + 1}. $kind · ${clip.name}", 12f, VerseUiKit.textPrimary, true), LinearLayout.LayoutParams(0, -2, 1f))
            fun control(label: String, enabled: Boolean = true, action: () -> Unit) {
                val button = Button(this).apply {
                    text = label
                    isEnabled = enabled
                    VerseUiKit.actionButton(this, primary = false)
                    setOnClickListener { action() }
                }
                row.addView(button, LinearLayout.LayoutParams(dp(48), dp(44)))
            }
            control("↑", index > 0) { timeline.move(index, -1); refreshTimeline(); saveProject() }
            control("↓", index < timeline.items.lastIndex) { timeline.move(index, 1); refreshTimeline(); saveProject() }
            control("×") { timeline.remove(index); refreshTimeline(); saveProject() }
            timelineList.addView(row, marginParams(top = 6))
        }
    }

    private fun saveProject() {
        val json = JSONArray()
        timeline.items.forEach { clip ->
            json.put(JSONObject().put("uri", clip.uri).put("name", clip.name).put("mimeType", clip.mimeType))
        }
        getSharedPreferences(PROJECT_PREFS, MODE_PRIVATE).edit().putString(PROJECT_KEY, json.toString()).apply()
    }

    private fun restoreProject() {
        val raw = getSharedPreferences(PROJECT_PREFS, MODE_PRIVATE).getString(PROJECT_KEY, null)
        if (raw != null) {
            try {
                val json = JSONArray(raw)
                val clips = (0 until json.length()).mapNotNull { i ->
                    val obj = json.optJSONObject(i) ?: return@mapNotNull null
                    val uri = obj.optString("uri")
                    val name = obj.optString("name", "Mídia")
                    val mime = obj.optString("mimeType", "")
                    if (uri.isBlank()) null else TimelineClip(uri, name, mime)
                }
                timeline.replace(clips)
            } catch (_: Exception) {
                status.text = "Não foi possível ler o projeto salvo."
            }
        }
        timeline.items.forEach { clip ->
            val uri = Uri.parse(clip.uri)
            if (mediaItems.none { it.uri == uri }) mediaItems.add(MediaItem(uri, clip.name, clip.mimeType))
        }
        refreshTimeline()
        refreshMediaList()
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

    private fun requestTimelineExport() {
        val clips = timeline.items.toList()
        val problem = TimelineExportPlan.selectionError(clips)
        if (problem != null) { status.text = problem; return }
        exportTimelineButton.isEnabled = false
        status.text = "Validando itens e durações da timeline…"
        Thread {
            val checked = runCatching { Media3TimelineExporter.prepare(contentResolver, clips) }
            runOnUiThread {
                exportTimelineButton.isEnabled = true
                val prepared = checked.getOrNull()
                if (prepared == null) {
                    status.text = checked.exceptionOrNull()?.message ?: "A timeline não passou na validação segura."
                    return@runOnUiThread
                }
                pendingExportClips = clips
                pendingPreparedTimeline = prepared
                val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "video/mp4"
                    putExtra(Intent.EXTRA_TITLE, "VerseStudio_sequencia_${System.currentTimeMillis()}.mp4")
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
                }
                try { startActivityForResult(intent, REQUEST_EXPORT_DESTINATION) }
                catch (_: Exception) {
                    pendingExportClips = null
                    pendingPreparedTimeline = null
                    status.text = "Não foi possível abrir o seletor para salvar a sequência."
                }
            }
        }.start()
    }

    private fun startTimelineExport(prepared: Media3TimelineExporter.PreparedTimeline, destination: Uri) {
        exportTimelineButton.isEnabled = false
        status.text = "Renderizando MP4 H.264/AAC no cache privado…"
        try {
            Media3TimelineExporter.export(
                this, contentResolver, prepared, destination, cacheDir,
                onFinished = { result -> runOnUiThread {
                    exportTimelineButton.isEnabled = true
                    status.text = "MP4 exportado: ${result.clips} itens, ${result.outputBytes / 1024} KiB. Originais intactos."
                } },
                onFailure = { message -> runOnUiThread {
                    exportTimelineButton.isEnabled = true
                    status.text = message
                } }
            )
        } catch (error: Exception) {
            exportTimelineButton.isEnabled = true
            status.text = error.message ?: "Falha ao iniciar a exportação da timeline."
        }
    }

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
            var privateOutput: VideoTrimmer.PrivateOutput? = null
            var published = false
            var failure: Exception? = null
            var cleanupFailure: Exception? = null
            try {
                val output = VideoTrimmer.trimToCache(this, contentResolver, item.uri, startMs, endMs)
                privateOutput = output
                MediaStoreTrimPublisher.publish(
                    contentResolver,
                    listOf(item.uri),
                    destination,
                    output.file
                )
                published = true
            } catch (error: Exception) {
                failure = error
            } finally {
                try { privateOutput?.close() }
                catch (error: Exception) { cleanupFailure = error }
            }
            runOnUiThread {
                trimButton.isEnabled = true
                if (published) {
                    val snappedStartMs = privateOutput?.result?.actualStartUs?.div(1_000L) ?: startMs
                    status.text = if (cleanupFailure == null) {
                        "Corte salvo. O início foi ajustado ao quadro-chave ${formatTime(snappedStartMs)}."
                    } else {
                        "Corte salvo, mas não consegui limpar a cópia temporária privada."
                    }
                } else {
                    val detail = failure?.message ?: "Falha ao cortar o vídeo."
                    status.text = if (cleanupFailure == null) detail
                    else "$detail A limpeza da cópia temporária também falhou."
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
        private const val PROJECT_PREFS = "verse_studio_project"
        private const val PROJECT_KEY = "timeline_clips_v1"
        private const val REQUEST_MEDIA = 4107
        private const val REQUEST_TRIM_DESTINATION = 4108
        private const val REQUEST_EXPORT_DESTINATION = 4109
        private const val SEEK_RANGE = TrimSelection.PROGRESS_RANGE
        private val VIDEO_EXTENSIONS = setOf("mp4", "m4v", "mov", "webm", "3gp", "mkv")
    }
}
