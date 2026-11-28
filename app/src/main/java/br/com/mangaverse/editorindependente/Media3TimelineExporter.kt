package br.com.mangaverse.editorindependente

import android.content.ContentResolver
import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.system.Os
import android.system.OsConstants
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.Transformer
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean

/** Transcodes an ordered video/image/audio sequence to a private MP4 before copying to a fresh SAF target. */
@OptIn(UnstableApi::class)
internal object Media3TimelineExporter {
    const val DEFAULT_IMAGE_DURATION_MS = 5_000L

    internal data class PreparedClip(
        val source: TimelineClip,
        val kind: TimelineMediaKind,
        val durationUs: Long
    )

    internal data class PreparedTimeline(val clips: List<PreparedClip>)
    data class Result(val clips: Int, val durationUs: Long, val outputBytes: Long)

    /** Read-only preflight. No destination is created or opened here. */
    fun prepare(resolver: ContentResolver, clips: List<TimelineClip>): PreparedTimeline {
        TimelineExportPlan.selectionError(clips)?.let { throw IOException(it) }
        val prepared = clips.map { clip ->
            val kind = TimelineExportPlan.kindOf(clip)
                ?: throw IOException("Tipo de mídia não reconhecido: ${clip.name}.")
            if (kind == TimelineMediaKind.IMAGE) {
                resolver.openAssetFileDescriptor(Uri.parse(clip.uri), "r")?.use { }
                    ?: throw IOException("Imagem inacessível: ${clip.name}.")
                PreparedClip(clip, kind, DEFAULT_IMAGE_DURATION_MS * 1_000L)
            } else {
                PreparedClip(clip, kind, readDurationUs(resolver, clip))
            }
        }
        try {
            prepared.fold(0L) { total, clip -> Math.addExact(total, clip.durationUs) }
        } catch (e: ArithmeticException) {
            throw IOException("A duração total da timeline excede o limite seguro.", e)
        }
        return PreparedTimeline(prepared)
    }

    /** Must be called on the application thread, as required by Media3 Transformer. */
    fun export(
        context: Context,
        resolver: ContentResolver,
        prepared: PreparedTimeline,
        destination: Uri,
        cacheDir: File,
        onFinished: (Result) -> Unit,
        onFailure: (String) -> Unit
    ) {
        if (prepared.clips.isEmpty()) throw IOException("A timeline está vazia.")
        rejectSourceDestinationCollision(resolver, prepared, destination)
        ensureEmptySeekableDestination(resolver, destination)

        if (!cacheDir.exists() && !cacheDir.mkdirs()) throw IOException("Não foi possível criar o cache privado de exportação.")
        val privateCache = cacheDir.canonicalFile
        val temp = File.createTempFile("verse-studio-render-", ".mp4", privateCache)
        if (temp.canonicalFile.parentFile != privateCache) {
            temp.delete()
            throw IOException("O arquivo temporário saiu do cache privado do app.")
        }

        val mediaItems = try {
            prepared.clips.map { item ->
                val uri = Uri.parse(item.source.uri)
                val mediaItem = if (item.kind == TimelineMediaKind.IMAGE) {
                    val mimeType = TimelineExportPlan.imageMimeType(item.source)
                        ?: throw IOException("Não foi possível identificar o formato da imagem ${item.source.name}.")
                    MediaItem.Builder()
                        .setUri(uri)
                        .setMimeType(mimeType)
                        .setImageDurationMs(DEFAULT_IMAGE_DURATION_MS)
                        .build()
                } else {
                    MediaItem.fromUri(uri)
                }
                val builder = EditedMediaItem.Builder(mediaItem)
                if (item.kind == TimelineMediaKind.IMAGE) {
                    builder.setFrameRate(30)
                } else {
                    builder.setDurationUs(item.durationUs)
                }
                builder.build()
            }
        } catch (e: Exception) {
            temp.delete()
            throw IOException("Não foi possível preparar as mídias para o Transformer.", e)
        }

        val composition = try {
            Composition.Builder(
                EditedMediaItemSequence.withAudioAndVideoFrom(mediaItems)
            ).build()
        } catch (e: Exception) {
            temp.delete()
            throw IOException("Não foi possível montar a sequência de mídia.", e)
        }
        val completedOnce = AtomicBoolean(false)
        val transformer = try {
            Transformer.Builder(context)
                .setVideoMimeType(MimeTypes.VIDEO_H264)
                .setAudioMimeType(MimeTypes.AUDIO_AAC)
                .addListener(object : Transformer.Listener {
                    override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                        if (!completedOnce.compareAndSet(false, true)) return
                        Thread {
                            try {
                                rejectSourceDestinationCollision(resolver, prepared, destination)
                                val bytes = copyToFreshDestination(resolver, destination, temp)
                                onFinished(Result(prepared.clips.size, prepared.clips.sumOf { it.durationUs }, bytes))
                            } catch (e: Exception) {
                                onFailure(e.message ?: "Não foi possível gravar o MP4 final; nenhum original foi alterado.")
                            } finally {
                                temp.delete()
                            }
                        }.start()
                    }

                    override fun onError(
                        composition: Composition,
                        exportResult: ExportResult,
                        exportException: ExportException
                    ) {
                        if (!completedOnce.compareAndSet(false, true)) return
                        temp.delete()
                        val detail = exportException.message?.takeIf { it.isNotBlank() }
                        onFailure(
                            if (detail == null) {
                                "O Android não conseguiu decodificar ou codificar uma das mídias. Confira o arquivo e os codecs disponíveis neste aparelho."
                            } else {
                                "Falha de decodificação/codec na exportação: $detail"
                            }
                        )
                    }
                })
                .build()
        } catch (e: Exception) {
            temp.delete()
            throw IOException("Este aparelho não conseguiu iniciar o exportador H.264/AAC.", e)
        }

        try {
            transformer.start(composition, temp.absolutePath)
        } catch (e: Exception) {
            if (completedOnce.compareAndSet(false, true)) temp.delete()
            throw IOException("Não foi possível iniciar a transcodificação H.264/AAC.", e)
        }
    }

    private fun readDurationUs(resolver: ContentResolver, clip: TimelineClip): Long {
        val retriever = MediaMetadataRetriever()
        try {
            val afd = resolver.openAssetFileDescriptor(Uri.parse(clip.uri), "r")
                ?: throw IOException("Mídia inacessível: ${clip.name}.")
            afd.use {
                if (it.length >= 0L) retriever.setDataSource(it.fileDescriptor, it.startOffset, it.length)
                else retriever.setDataSource(it.fileDescriptor)
            }
            val durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
                ?: throw IOException("Não foi possível identificar a duração de ${clip.name}.")
            if (durationMs <= 0L) throw IOException("A duração de ${clip.name} é inválida.")
            return try { Math.multiplyExact(durationMs, 1_000L) }
            catch (e: ArithmeticException) { throw IOException("A duração de ${clip.name} excede o limite seguro.", e) }
        } catch (e: IOException) {
            throw e
        } catch (e: Exception) {
            throw IOException("Não foi possível ler ${clip.name}; o arquivo pode estar corrompido ou usar um codec não disponível.", e)
        } finally {
            try { retriever.release() } catch (_: Exception) { }
        }
    }

    private fun rejectSourceDestinationCollision(
        resolver: ContentResolver,
        prepared: PreparedTimeline,
        destination: Uri
    ) {
        prepared.clips.forEach { preparedClip ->
            val source = Uri.parse(preparedClip.source.uri)
            if (source == destination) throw IOException("O destino é uma mídia de origem. Escolha um arquivo novo.")
            if (source.authority == destination.authority && !source.authority.isNullOrBlank()) {
                val sourceId = runCatching { android.provider.DocumentsContract.getDocumentId(source) }.getOrNull()
                val outputId = runCatching { android.provider.DocumentsContract.getDocumentId(destination) }.getOrNull()
                if (sourceId != null && sourceId == outputId) {
                    throw IOException("O destino aponta para um original. Escolha um arquivo novo.")
                }
            }
            val sourceStat = descriptorStat(resolver, source)
            val destinationStat = descriptorStat(resolver, destination)
            if (sourceStat != null && sourceStat == destinationStat) {
                throw IOException("O destino aponta para um original. Escolha um arquivo novo.")
            }
        }
    }

    private fun descriptorStat(resolver: ContentResolver, uri: Uri): Pair<Long, Long>? = try {
        resolver.openFileDescriptor(uri, "r")?.use {
            val stat = Os.fstat(it.fileDescriptor)
            stat.st_dev to stat.st_ino
        }
    } catch (_: Exception) {
        null
    }

    /** Fails closed for non-empty, non-seekable, or uninspectable destinations; never truncates them. */
    private fun ensureEmptySeekableDestination(resolver: ContentResolver, uri: Uri) {
        val descriptor = try { resolver.openFileDescriptor(uri, "rw") }
        catch (e: Exception) { throw IOException("Não foi possível verificar um destino novo e gravável. Escolha outro arquivo.", e) }
            ?: throw IOException("Não foi possível abrir o destino para verificar que está vazio.")
        descriptor.use {
            val size = try { Os.fstat(it.fileDescriptor).st_size }
            catch (e: Exception) { throw IOException("Não foi possível verificar com segurança o tamanho do destino.", e) }
            if (size != 0L) throw IOException("O destino já contém dados; escolha um arquivo novo para não sobrescrevê-lo.")
            try { Os.lseek(it.fileDescriptor, 0L, OsConstants.SEEK_SET) }
            catch (e: Exception) { throw IOException("O destino não permite gravação segura; escolha outro arquivo.", e) }
        }
    }

    private fun copyToFreshDestination(resolver: ContentResolver, destination: Uri, temp: File): Long {
        ensureEmptySeekableDestination(resolver, destination)
        val descriptor = try { resolver.openFileDescriptor(destination, "rw") }
        catch (e: Exception) { throw IOException("Não foi possível abrir o destino sem truncá-lo.", e) }
            ?: throw IOException("Não foi possível abrir o destino para gravação.")
        try {
            val size = Os.fstat(descriptor.fileDescriptor).st_size
            if (size != 0L) throw IOException("O destino deixou de estar vazio; não foi sobrescrito.")
            Os.lseek(descriptor.fileDescriptor, 0L, OsConstants.SEEK_SET)
            val expectedBytes = temp.length()
            FileInputStream(temp).use { input ->
                ParcelFileDescriptor.AutoCloseOutputStream(descriptor).use { output ->
                    input.copyTo(output)
                    output.flush()
                    val written = Os.fstat(descriptor.fileDescriptor).st_size
                    if (written != expectedBytes) throw IOException("A gravação do MP4 ficou incompleta; confira o destino antes de reutilizá-lo.")
                }
            }
            return expectedBytes
        } catch (e: IOException) {
            try { descriptor.close() } catch (_: Exception) { }
            throw e
        } catch (e: Exception) {
            try { descriptor.close() } catch (_: Exception) { }
            throw IOException("Não foi possível copiar o MP4 final ao destino escolhido.", e)
        }
    }
}
