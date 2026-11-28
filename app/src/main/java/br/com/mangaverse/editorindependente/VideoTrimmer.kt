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
import java.io.IOException
import java.nio.ByteBuffer

/** Cuts an already-encoded video without re-encoding its audio/video streams. */
internal object VideoTrimmer {
    data class Result(val actualStartUs: Long, val endUs: Long, val videoSamples: Int, val audioSamples: Int)

    fun trim(
        resolver: ContentResolver,
        source: Uri,
        destination: Uri,
        requestedStartMs: Long,
        requestedEndMs: Long
    ): Result {
        require(requestedStartMs >= 0L && requestedEndMs > requestedStartMs) {
            "O trecho selecionado é inválido."
        }
        if (source == destination) throw IOException("Escolha outro arquivo para preservar o vídeo original.")
        val startUs = requestedStartMs * 1_000L
        val endUs = requestedEndMs * 1_000L
        val videoTrack = findVideoTrack(resolver, source)
        val actualStartUs = findNextVideoSync(resolver, source, videoTrack, startUs)
        if (actualStartUs >= endUs) throw IOException("Não há um quadro-chave dentro do trecho escolhido. Aumente a duração do corte.")
        val rotation = readRotation(resolver, source)

        val extractor = MediaExtractor()
        var muxer: MediaMuxer? = null
        var descriptor: ParcelFileDescriptor? = null
        var muxerStarted = false
        var completed = false
        try {
            setDataSource(extractor, resolver, source)
            descriptor = resolver.openFileDescriptor(destination, "w")
                ?: throw IOException("Não foi possível criar o arquivo de saída.")
            val outputMuxer = MediaMuxer(descriptor.fileDescriptor, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            muxer = outputMuxer
            if (rotation in setOf(90, 180, 270)) outputMuxer.setOrientationHint(rotation)

            val trackMap = IntArray(extractor.trackCount) { -1 }
            var videoInputTrack = -1
            for (i in 0 until extractor.trackCount) {
                val format = extractor.getTrackFormat(i)
                val mime = format.getString(MediaFormat.KEY_MIME).orEmpty()
                if (!mime.startsWith("video/") && !mime.startsWith("audio/")) continue
                // O ponto de busca vem da primeira faixa de vídeo; faixas de vídeo adicionais
                // podem ter keyframes diferentes e não devem entrar no muxer por engano.
                if (mime.startsWith("video/") && i != videoTrack) continue
                try {
                    trackMap[i] = outputMuxer.addTrack(format)
                    if (mime.startsWith("video/")) videoInputTrack = i
                } catch (e: Exception) {
                    if (mime.startsWith("video/")) {
                        throw IOException("O formato de vídeo não pode ser salvo como MP4: $mime", e)
                    }
                    // If an optional audio codec is not supported by the MP4 muxer, keep video.
                    trackMap[i] = -1
                }
            }
            if (videoInputTrack < 0) throw IOException("Não foi possível preparar a faixa de vídeo para o corte.")
            outputMuxer.start()
            muxerStarted = true

            for (i in trackMap.indices) if (trackMap[i] >= 0) extractor.selectTrack(i)
            extractor.seekTo(actualStartUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)

            var buffer = ByteBuffer.allocateDirect(1 shl 20)
            val info = MediaCodec.BufferInfo()
            var videoSamples = 0
            var audioSamples = 0
            while (true) {
                val inputTrack = extractor.sampleTrackIndex
                val sampleTimeUs = extractor.sampleTime
                if (inputTrack < 0 || sampleTimeUs < 0L) break
                val outputTrack = trackMap.getOrNull(inputTrack) ?: -1
                if (outputTrack >= 0 && sampleTimeUs >= actualStartUs && sampleTimeUs < endUs) {
                    // getSampleSize() existe somente desde a API 28; nas APIs 26–27,
                    // aumentamos o buffer quando o extractor informa que ele é pequeno.
                    val sampleSize = if (Build.VERSION.SDK_INT >= 28) extractor.sampleSize else -1L
                    if (sampleSize > MAX_SAMPLE_SIZE_BYTES || sampleSize > Int.MAX_VALUE) {
                        throw IOException("Um quadro do vídeo é grande demais para processar.")
                    }
                    if (sampleSize >= 0L && sampleSize.toInt() > buffer.capacity()) {
                        buffer = ByteBuffer.allocateDirect(sampleSize.toInt())
                    }
                    var bytesRead: Int
                    while (true) {
                        buffer.clear()
                        try {
                            bytesRead = extractor.readSampleData(buffer, 0)
                            break
                        } catch (error: IllegalArgumentException) {
                            if (Build.VERSION.SDK_INT >= 28 || buffer.capacity() >= MAX_SAMPLE_SIZE_BYTES) {
                                throw IOException("Um quadro do vídeo é grande demais para processar.", error)
                            }
                            val nextCapacity = (buffer.capacity().toLong() * 2L)
                                .coerceAtMost(MAX_SAMPLE_SIZE_BYTES.toLong()).toInt()
                            buffer = ByteBuffer.allocateDirect(nextCapacity)
                        }
                    }
                    if (bytesRead < 0) break
                    if (bytesRead > MAX_SAMPLE_SIZE_BYTES) {
                        throw IOException("Um quadro do vídeo é grande demais para processar.")
                    }
                    if ((extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_ENCRYPTED) != 0) {
                        throw IOException("Este vídeo está protegido e não pode ser cortado pelo app.")
                    }
                    val flags = if ((extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC) != 0) {
                        MediaCodec.BUFFER_FLAG_KEY_FRAME
                    } else 0
                    info.set(0, bytesRead, sampleTimeUs - actualStartUs, flags)
                    buffer.position(0)
                    buffer.limit(bytesRead)
                    outputMuxer.writeSampleData(outputTrack, buffer, info)
                    if (inputTrack == videoInputTrack) videoSamples++
                    else if (extractor.getTrackFormat(inputTrack).getString(MediaFormat.KEY_MIME).orEmpty().startsWith("audio/")) audioSamples++
                }
                if (!extractor.advance()) break
            }
            if (videoSamples == 0) throw IOException("O corte não gerou quadros. Tente selecionar um trecho maior.")
            muxer.stop()
            muxerStarted = false
            completed = true
            return Result(actualStartUs, endUs, videoSamples, audioSamples)
        } catch (e: IOException) {
            throw e
        } catch (e: Exception) {
            throw IOException("Falha ao cortar este arquivo. Verifique se o formato é compatível e tente outro vídeo.", e)
        } finally {
            if (muxerStarted) try { muxer?.stop() } catch (_: Exception) { }
            try { muxer?.release() } catch (_: Exception) { }
            try { descriptor?.close() } catch (_: Exception) { }
            try { extractor.release() } catch (_: Exception) { }
            if (!completed) try { resolver.delete(destination, null, null) } catch (_: Exception) { }
        }
    }

    private fun findVideoTrack(resolver: ContentResolver, source: Uri): Int {
        val extractor = MediaExtractor()
        try {
            setDataSource(extractor, resolver, source)
            for (i in 0 until extractor.trackCount) {
                if (extractor.getTrackFormat(i).getString(MediaFormat.KEY_MIME).orEmpty().startsWith("video/")) return i
            }
            throw IOException("O arquivo não contém uma faixa de vídeo compatível.")
        } finally {
            extractor.release()
        }
    }

    private fun findNextVideoSync(resolver: ContentResolver, source: Uri, videoTrack: Int, requestedStartUs: Long): Long {
        val extractor = MediaExtractor()
        try {
            setDataSource(extractor, resolver, source)
            extractor.selectTrack(videoTrack)
            extractor.seekTo(requestedStartUs, MediaExtractor.SEEK_TO_NEXT_SYNC)
            while (extractor.sampleTrackIndex >= 0) {
                if (extractor.sampleTrackIndex == videoTrack &&
                    (extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC) != 0) return extractor.sampleTime
                if (!extractor.advance()) break
            }
            throw IOException("Não foi encontrado um quadro-chave depois do início selecionado.")
        } finally {
            extractor.release()
        }
    }

    private fun readRotation(resolver: ContentResolver, source: Uri): Int {
        val retriever = MediaMetadataRetriever()
        return try {
            resolver.openAssetFileDescriptor(source, "r")?.use { afd ->
                retriever.setDataSource(afd.fileDescriptor)
                retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
            } ?: 0
        } catch (_: Exception) {
            0
        } finally {
            try { retriever.release() } catch (_: Exception) { }
        }
    }

    private fun setDataSource(extractor: MediaExtractor, resolver: ContentResolver, uri: Uri) {
        val afd = resolver.openAssetFileDescriptor(uri, "r")
            ?: throw IOException("O vídeo original não está acessível.")
        afd.use {
            if (it.length >= 0L) extractor.setDataSource(it.fileDescriptor, it.startOffset, it.length)
            else extractor.setDataSource(it.fileDescriptor)
        }
    }

    private const val MAX_SAMPLE_SIZE_BYTES = 64 * 1024 * 1024
}
