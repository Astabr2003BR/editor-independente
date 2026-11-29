package br.com.mangaverse.editorindependente

import android.content.ContentResolver
import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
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
        MediaStoreTrimPublisher.verifyFreshDestination(
            resolver,
            prepared.clips.map { Uri.parse(it.source.uri) },
            destination
        )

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
                                val bytes = MediaStoreTrimPublisher.publish(
                                    resolver,
                                    prepared.clips.map { Uri.parse(it.source.uri) },
                                    destination,
                                    temp
                                )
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

}
