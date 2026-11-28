package br.com.mangaverse.editorindependente

import android.content.ContentResolver
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import android.net.Uri
import android.os.Build
import android.os.ParcelFileDescriptor
import android.system.Os
import android.provider.DocumentsContract
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.nio.ByteBuffer

/** Conservative, real MP4 sequence export by remuxing compatible encoded tracks (no transcoding). */
internal object TimelineExporter {
    data class Result(val clips: Int, val videoSamples: Int, val audioSamples: Int, val outputBytes: Long)

    private data class Track(val index: Int, val mime: String, val format: MediaFormat, val signature: List<String>)
    private data class Source(val clip: TimelineClip, val durationUs: Long, val rotation: Int, val tracks: List<Track>)

    /** Preflight before asking the user to create an output document. */
    fun inspect(resolver: ContentResolver, clips: List<TimelineClip>) {
        val problem = TimelineExportPlan.selectionError(clips)
        if (problem != null) throw IOException(problem)
        inspectSources(resolver, clips)
    }

    /** Writes a complete private MP4 first; the SAF URI is opened only after successful muxing. */
    fun export(resolver: ContentResolver, clips: List<TimelineClip>, destination: Uri, cacheDir: File): Result {
        val sources = inspectSources(resolver, clips)
        rejectDestinationCollision(resolver, sources, destination)
        val temp = try { File.createTempFile("verse-sequence-", ".mp4", cacheDir) }
        catch (e: Exception) { throw IOException("Não foi possível preparar o arquivo temporário privado.", e) }
        var muxer: MediaMuxer? = null
        var started = false
        try {
            val output = MediaMuxer(temp.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            muxer = output
            val rotation = sources.first().rotation
            if (rotation in setOf(90, 180, 270)) output.setOrientationHint(rotation)
            val outputTrackByMime = sources.first().tracks.associate { it.mime to output.addTrack(it.format) }
            output.start()
            started = true

            var offsetUs = 0L
            var videoSamples = 0
            var audioSamples = 0
            for (source in sources) {
                val extractor = MediaExtractor()
                try {
                    setDataSource(extractor, resolver, Uri.parse(source.clip.uri))
                    val trackMap = IntArray(extractor.trackCount) { -1 }
                    source.tracks.forEach { track -> trackMap[track.index] = outputTrackByMime.getValue(track.mime) }
                    source.tracks.forEach { extractor.selectTrack(it.index) }
                    var buffer = ByteBuffer.allocateDirect(INITIAL_BUFFER_BYTES)
                    val info = MediaCodec.BufferInfo()
                    while (true) {
                        val inputTrack = extractor.sampleTrackIndex
                        if (inputTrack < 0) break
                        val sampleTimeUs = extractor.sampleTime
                        if (sampleTimeUs < 0L) break
                        val outputTrack = trackMap.getOrNull(inputTrack) ?: -1
                        if (outputTrack >= 0) {
                            if ((extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_ENCRYPTED) != 0) {
                                throw IOException("Vídeos protegidos não podem ser incluídos na exportação.")
                            }
                            val sampleSize = if (Build.VERSION.SDK_INT >= 28) extractor.sampleSize else -1L
                            if (sampleSize > MAX_SAMPLE_SIZE_BYTES || sampleSize > Int.MAX_VALUE) {
                                throw IOException("Um quadro excede o limite seguro de 64 MiB.")
                            }
                            if (sampleSize > buffer.capacity()) buffer = ByteBuffer.allocateDirect(sampleSize.toInt())
                            val sample = readSample(extractor, buffer)
                            buffer = sample.first
                            val bytesRead = sample.second
                            if (bytesRead < 0) break
                            if (bytesRead > MAX_SAMPLE_SIZE_BYTES) throw IOException("Amostra acima do limite seguro de 64 MiB.")
                            val mime = source.tracks.firstOrNull { it.index == inputTrack }?.mime.orEmpty()
                            val flags = if ((extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC) != 0) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0
                            info.set(0, bytesRead, offsetUs + sampleTimeUs, flags)
                            buffer.position(0)
                            buffer.limit(bytesRead)
                            output.writeSampleData(outputTrack, buffer, info)
                            if (mime.startsWith("video/")) videoSamples++ else audioSamples++
                        }
                        if (!extractor.advance()) break
                    }
                } finally {
                    extractor.release()
                }
                offsetUs = Math.addExact(offsetUs, source.durationUs)
            }
            if (videoSamples == 0) throw IOException("A sequência não gerou quadros de vídeo.")
            output.stop()
            started = false
            output.release()
            muxer = null

            // SAF CREATE_DOCUMENT creates a new document; reject source aliases and non-empty targets too.
            rejectDestinationCollision(resolver, sources, destination)
            resolver.openFileDescriptor(destination, "r")?.use { descriptor ->
                if (descriptor.statSize > 0L) throw IOException("O destino não está vazio; escolha um novo arquivo para não sobrescrevê-lo.")
            }
            val outDescriptor = resolver.openFileDescriptor(destination, "w")
                ?: throw IOException("Não foi possível abrir o destino para gravação.")
            FileInputStream(temp).use { input ->
                ParcelFileDescriptor.AutoCloseOutputStream(outDescriptor).use { outputStream ->
                    input.copyTo(outputStream)
                    outputStream.flush()
                }
            }
            return Result(sources.size, videoSamples, audioSamples, temp.length())
        } catch (e: IOException) {
            throw e
        } catch (e: Exception) {
            throw IOException("Falha ao exportar esta sequência. Os formatos podem não ser compatíveis.", e)
        } finally {
            if (started) try { muxer?.stop() } catch (_: Exception) { }
            try { muxer?.release() } catch (_: Exception) { }
            try { temp.delete() } catch (_: Exception) { }
        }
    }

    private fun inspectSources(resolver: ContentResolver, clips: List<TimelineClip>): List<Source> {
        val problem = TimelineExportPlan.selectionError(clips)
        if (problem != null) throw IOException(problem)
        val sources = clips.map { describe(resolver, it) }
        val reference = sources.first()
        for (source in sources.drop(1)) {
            if (source.rotation != reference.rotation || source.tracks.map { it.mime }.toSet() != reference.tracks.map { it.mime }.toSet()) {
                throw IOException("Os vídeos precisam ter a mesma orientação e as mesmas faixas de áudio/vídeo.")
            }
            for (track in source.tracks) {
                val expected = reference.tracks.first { it.mime == track.mime }
                if (track.signature != expected.signature) {
                    throw IOException("Formato de faixa incompatível (${track.mime}). Use vídeos com codec e parâmetros iguais.")
                }
            }
        }
        return sources
    }

    private fun describe(resolver: ContentResolver, clip: TimelineClip): Source {
        val uri = Uri.parse(clip.uri)
        val retriever = MediaMetadataRetriever()
        val durationUs: Long
        val rotation: Int
        try {
            resolver.openAssetFileDescriptor(uri, "r")?.use { afd ->
                retriever.setDataSource(afd.fileDescriptor)
                durationUs = (retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L) * 1_000L
                rotation = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
            } ?: throw IOException("Mídia inacessível: ${clip.name}")
        } catch (e: IOException) { throw e }
        catch (e: Exception) { throw IOException("Não foi possível ler ${clip.name}.", e) }
        finally { try { retriever.release() } catch (_: Exception) { } }
        if (durationUs <= 0L) throw IOException("Não foi possível determinar a duração de ${clip.name}.")
        if (rotation !in setOf(0, 90, 180, 270)) throw IOException("Orientação não suportada em ${clip.name}.")

        val extractor = MediaExtractor()
        try {
            setDataSource(extractor, resolver, uri)
            val tracks = mutableListOf<Track>()
            var videoCount = 0
            var audioCount = 0
            for (index in 0 until extractor.trackCount) {
                val format = extractor.getTrackFormat(index)
                val mime = format.getString(MediaFormat.KEY_MIME).orEmpty()
                if (mime.startsWith("video/")) {
                    videoCount++
                    if (mime != "video/avc") throw IOException("Codec de vídeo não suportado em ${clip.name}; esta exportação aceita somente H.264/AVC.")
                } else if (mime.startsWith("audio/")) {
                    audioCount++
                    if (mime != "audio/mp4a-latm") throw IOException("Codec de áudio não suportado em ${clip.name}; esta exportação aceita somente AAC.")
                } else {
                    throw IOException("Faixa não suportada em ${clip.name}; remova legendas ou faixas de dados.")
                }
                if (videoCount > 1 || audioCount > 1) throw IOException("Mais de uma faixa do mesmo tipo não é suportada em ${clip.name}.")
                tracks.add(Track(index, mime, format, signature(format)))
            }
            if (videoCount != 1) throw IOException("${clip.name} precisa conter exatamente uma faixa de vídeo.")
            if (tracks.none { it.mime == "video/avc" }) throw IOException("Nenhuma faixa H.264 foi encontrada em ${clip.name}.")
            return Source(clip, durationUs, rotation, tracks)
        } finally { extractor.release() }
    }

    private fun signature(format: MediaFormat): List<String> {
        val keys = listOf(MediaFormat.KEY_MIME, MediaFormat.KEY_WIDTH, MediaFormat.KEY_HEIGHT,
            MediaFormat.KEY_FRAME_RATE, MediaFormat.KEY_PROFILE, MediaFormat.KEY_LEVEL,
            MediaFormat.KEY_SAMPLE_RATE, MediaFormat.KEY_CHANNEL_COUNT, MediaFormat.KEY_PCM_ENCODING)
        val values = keys.filter { format.containsKey(it) }.map { key -> "$key=${runCatching { format.getString(key) }.getOrNull() ?: runCatching { format.getInteger(key).toString() }.getOrNull()}" }.toMutableList()
        listOf(MediaFormat.KEY_CSD_0, MediaFormat.KEY_CSD_1, MediaFormat.KEY_CSD_2).forEach { key ->
            if (format.containsKey(key)) {
                val bytes = runCatching { format.getByteBuffer(key)?.duplicate()?.let { b -> ByteArray(b.remaining()).also { b.get(it) } } }.getOrNull()
                values.add("$key=${bytes?.joinToString("") { "%02x".format(it) } ?: "missing"}")
            }
        }
        return values
    }

    private fun rejectDestinationCollision(resolver: ContentResolver, sources: List<Source>, destination: Uri) {
        for (source in sources) {
            val input = Uri.parse(source.clip.uri)
            if (input == destination) throw IOException("O destino é um dos vídeos de origem. Escolha um arquivo novo.")
            if (!input.authority.isNullOrBlank() && input.authority == destination.authority) {
                val inputId = runCatching { DocumentsContract.getDocumentId(input) }.getOrNull()
                val outputId = runCatching { DocumentsContract.getDocumentId(destination) }.getOrNull()
                if (inputId != null && inputId == outputId) throw IOException("O destino aponta para um original; escolha um arquivo novo.")
            }
            val a = descriptorStat(resolver, input)
            val b = descriptorStat(resolver, destination)
            if (a != null && a == b) throw IOException("O destino aponta para um original; escolha um arquivo novo.")
        }
    }

    private fun descriptorStat(resolver: ContentResolver, uri: Uri): Pair<Long, Long>? = try {
        resolver.openFileDescriptor(uri, "r")?.use { val stat = Os.fstat(it.fileDescriptor); stat.st_dev to stat.st_ino }
    } catch (_: Exception) { null }

    private fun readSample(extractor: MediaExtractor, initial: ByteBuffer): Pair<ByteBuffer, Int> {
        var buffer = initial
        while (true) {
            buffer.clear()
            try { return buffer to extractor.readSampleData(buffer, 0) }
            catch (e: IllegalArgumentException) {
                if (buffer.capacity() >= MAX_SAMPLE_SIZE_BYTES) throw IOException("Amostra acima do limite seguro de 64 MiB.", e)
                val next = (buffer.capacity().toLong() * 2L).coerceAtMost(MAX_SAMPLE_SIZE_BYTES.toLong()).toInt()
                buffer = ByteBuffer.allocateDirect(next)
            }
        }
    }

    private fun setDataSource(extractor: MediaExtractor, resolver: ContentResolver, uri: Uri) {
        val afd = resolver.openAssetFileDescriptor(uri, "r") ?: throw IOException("Vídeo de origem indisponível.")
        afd.use { if (it.length >= 0L) extractor.setDataSource(it.fileDescriptor, it.startOffset, it.length) else extractor.setDataSource(it.fileDescriptor) }
    }

    private const val INITIAL_BUFFER_BYTES = 1 shl 20
    private const val MAX_SAMPLE_SIZE_BYTES = 64 * 1024 * 1024
}
