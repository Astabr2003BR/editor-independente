package br.com.mangaverse.editorindependente

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.media.MediaExtractor
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.util.Base64
import androidx.media3.common.util.UnstableApi
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Exercises Transformer with actual decodable MP4/JPEG bytes, not only the EDL classifier. */
@OptIn(UnstableApi::class)
@RunWith(AndroidJUnit4::class)
class Media3TimelineExporterInstrumentedTest {
    @Test
    fun exportsRealVideoThenStillImageIntoReadableMp4() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val testDir = File(context.cacheDir, "media3-export-test").apply {
            deleteRecursively()
            check(mkdirs())
        }
        try {
            val video = File(testDir, "red-video.mp4").apply {
                writeBytes(Base64.decode(TEST_H264_MP4_BASE64, Base64.DEFAULT))
            }
            // Deliberately no suffix, like a SAF document URI; the MIME type must identify it.
            val still = File(testDir, "blue-still")
            Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888).apply {
                eraseColor(Color.BLUE)
                FileOutputStream(still).use { check(compress(Bitmap.CompressFormat.JPEG, 95, it)) }
                recycle()
            }
            val destination = File(testDir, "rendered.mp4").apply { check(createNewFile()) }
            val clips = listOf(
                TimelineClip(Uri.fromFile(video).toString(), video.name, "video/mp4"),
                TimelineClip(Uri.fromFile(still).toString(), still.name, "image/jpeg")
            )
            val prepared = Media3TimelineExporter.prepare(context.contentResolver, clips)
            assertEquals(2, prepared.clips.size)
            assertEquals(6_000_000L, prepared.clips.sumOf { it.durationUs })

            val completed = CountDownLatch(1)
            var exportedClips = -1
            var failure: String? = null
            var diagnostic: String? = null
            InstrumentationRegistry.getInstrumentation().runOnMainSync {
                Media3TimelineExporter.export(
                    context,
                    context.contentResolver,
                    prepared,
                    Uri.fromFile(destination),
                    testDir,
                    onFinished = { result -> exportedClips = result.clips; completed.countDown() },
                    onFailure = { message -> failure = message; completed.countDown() },
                    onDiagnosticForTest = { error -> diagnostic = error.stackTraceToString() }
                )
            }
            assertTrue("Transformer callback timed out", completed.await(90, TimeUnit.SECONDS))
            assertTrue("Export failed: $failure\n$diagnostic", failure == null)
            assertEquals(2, exportedClips)
            assertTrue("MP4 output is empty", destination.length() > 0L)

            val extractor = MediaExtractor()
            try {
                extractor.setDataSource(destination.absolutePath)
                val videoTrack = (0 until extractor.trackCount).firstOrNull {
                    extractor.getTrackFormat(it).getString("mime")?.startsWith("video/") == true
                }
                assertNotNull("Output has no video track", videoTrack)
                extractor.selectTrack(videoTrack!!)
                assertTrue("Output has no encoded samples", extractor.sampleTrackIndex >= 0)
            } finally {
                extractor.release()
            }

            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(destination.absolutePath)
                val durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)!!.toLong()
                assertTrue("Expected roughly 1s video + 5s still; got ${durationMs}ms", durationMs in 5_500L..7_500L)
                val videoFrame = retriever.getFrameAtTime(500_000L, MediaMetadataRetriever.OPTION_CLOSEST)
                val stillFrame = retriever.getFrameAtTime(3_000_000L, MediaMetadataRetriever.OPTION_CLOSEST)
                assertNotNull("Video segment did not decode", videoFrame)
                assertNotNull("Still-image segment did not decode", stillFrame)
                assertColorDominant(videoFrame!!, red = true)
                assertColorDominant(stillFrame!!, red = false)
                videoFrame.recycle()
                stillFrame.recycle()
            } finally {
                retriever.release()
            }
        } finally {
            testDir.deleteRecursively()
        }
    }

    @Test
    fun trimProducesPrivateOutputAndDoesNotModifySource() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val source = File(context.cacheDir, "trim-source-${System.nanoTime()}.mp4").apply {
            writeBytes(Base64.decode(TEST_H264_MP4_BASE64, Base64.DEFAULT))
        }
        val original = source.readBytes()
        val result = VideoTrimmer.trimToCache(context, context.contentResolver, Uri.fromFile(source), 0L, 900L)
        try {
            assertTrue("Trim result must live inside the app-private cache", result.file.canonicalPath.startsWith(context.cacheDir.canonicalPath + File.separator))
            assertTrue("Trim result should be a complete non-empty file", result.file.isFile && result.file.length() > 0L)
            assertEquals("Source media bytes changed during trim", original.toList(), source.readBytes().toList())
            val extractor = MediaExtractor()
            try {
                extractor.setDataSource(result.file.absolutePath)
                assertTrue("Trimmed output must contain a video track", (0 until extractor.trackCount).any {
                    extractor.getTrackFormat(it).getString("mime")?.startsWith("video/") == true
                })
            } finally {
                extractor.release()
            }
        } finally {
            result.close()
            source.delete()
        }
        assertTrue("Private trim output should be deleted when closed", !result.file.exists())
    }

    @Test
    fun trimRejectsMillisecondToMicrosecondOverflowBeforeOpeningSource() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        var failure: IOException? = null
        try {
            VideoTrimmer.trimToCache(
                context,
                context.contentResolver,
                Uri.parse("content://unavailable.invalid/source"),
                Long.MAX_VALUE / 2,
                Long.MAX_VALUE
            )
        } catch (error: IOException) {
            failure = error
        }
        assertNotNull("Overflowing time range should fail before opening source", failure)
    }

    private fun assertColorDominant(bitmap: Bitmap, red: Boolean) {
        val pixel = bitmap.getPixel(bitmap.width / 2, bitmap.height / 2)
        val first = if (red) Color.red(pixel) else Color.blue(pixel)
        val other = if (red) Color.blue(pixel) else Color.red(pixel)
        assertTrue("Decoded frame has the wrong segment color: #${Integer.toHexString(pixel)}", first > other + 50)
    }

    private companion object {
        // One-second, 64x64 red H.264 baseline clip generated by ffmpeg; deliberately tiny and checked in as text.
        val TEST_H264_MP4_BASE64 = """
            AAAAIGZ0eXBpc29tAAACAGlzb21pc28yYXZjMW1wNDEAAAM3bW9vdgAAAGxtdmhkAAAAAAAAAAAAAAAAAAAD6AAAA+gAAQAAAQAA
            AAAAAAAAAAAAAAEAAAAAAAAAAAAAAAAAAAABAAAAAAAAAAAAAAAAAABAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAgAA
            AmJ0cmFrAAAAXHRraGQAAAADAAAAAAAAAAAAAAABAAAAAAAAA+gAAAAAAAAAAAAAAAAAAAAAAAEAAAAAAAAAAAAAAAAAAAABAAAA
            AAAAAAAAAAAAAABAAAAAAEAAAABAAAAAAAAkZWR0cwAAABxlbHN0AAAAAAAAAAEAAAPoAAAAAAABAAAAAAHabWRpYQAAACBtZGhk
            AAAAAAAAAAAAAAAAAAAoAAAAKABVxAAAAAAALWhkbHIAAAAAAAAAAHZpZGUAAAAAAAAAAAAAAABWaWRlb0hhbmRsZXIAAAABhW1p
            bmYAAAAUdm1oZAAAAAEAAAAAAAAAAAAAACRkaW5mAAAAHGRyZWYAAAAAAAAAAQAAAAx1cmwgAAAAAQAAAUVzdGJsAAAAuXN0c2QA
            AAAAAAAAAQAAAKlhdmMxAAAAAAAAAAEAAAAAAAAAAAAAAAAAAAAAAEAAQABIAAAASAAAAAAAAAABFUxhdmM2MS4xOS4xMDEgbGli
            eDI2NAAAAAAAAAAAAAAAGP//AAAAL2F2Y0MBQsAK/+EAF2dCwArZBCbARAAAAwAEAAADACg8SJkgAQAFaMuDyyAAAAAQcGFzcAAA
            AAEAAAABAAAAFGJ0cnQAAAAAAAAWCAAAAAAAAAAYc3R0cwAAAAAAAAABAAAABQAACAAAAAAUc3RzcwAAAAAAAAABAAAAAQAAABxz
            dHNjAAAAAAAAAAEAAAABAAAABQAAAAEAAAAoc3RzegAAAAAAAAAAAAAABQAAApgAAAAKAAAACwAAAAoAAAAKAAAAFHN0Y28AAAAA
            AAAAAQAAA2cAAABhdWR0YQAAAFltZXRhAAAAAAAAACFoZGxyAAAAAAAAAABtZGlyYXBwbAAAAAAAAAAAAAAAACxpbHN0AAAAJKl0
            b28AAAAcZGF0YQAAAAEAAAAATGF2ZjYxLjcuMTAwAAAACGZyZWUAAALJbWRhdAAAAnAGBf//bNxF6b3m2Ui3lizYINkj7u94MjY0
            IC0gY29yZSAxNjQgcjMxMDggMzFlMTlmOSAtIEguMjY0L01QRUctNCBBVkMgY29kZWMgLSBDb3B5bGVmdCAyMDAzLTIwMjMgLSBo
            dHRwOi8vd3d3LnZpZGVvbGFuLm9yZy94MjY0Lmh0bWwgLSBvcHRpb25zOiBjYWJhYz0wIHJlZj0zIGRlYmxvY2s9MTowOjAgYW5h
            bHlzZT0weDE6MHgxMTEgbWU9aGV4IHN1Ym1lPTcgcHN5PTEgcHN5X3JkPTEuMDA6MC4wMCBtaXhlZF9yZWY9MSBtZV9yYW5nZT0x
            NiBjaHJvbWFfbWU9MSB0cmVsbGlzPTEgOHg4ZGN0PTAgY3FtPTAgZGVhZHpvbmU9MjEsMTEgZmFzdF9wc2tpcD0xIGNocm9tYV9x
            cF9vZmZzZXQ9LTIgdGhyZWFkcz0xIGxvb2thaGVhZF90aHJlYWRzPTEgc2xpY2VkX3RocmVhZHM9MCBucj0wIGRlY2ltYXRlPTEg
            aW50ZXJsYWNlZD0wIGJsdXJheV9jb21wYXQ9MCBjb25zdHJhaW5lZF9pbnRyYT0wIGJmcmFtZXM9MCB3ZWlnaHRwPTAga2V5aW50
            PTI1MCBrZXlpbnRfbWluPTUgc2NlbmVjdXQ9NDAgaW50cmFfcmVmcmVzaD0wIHJjX2xvb2thaGVhZD00MCByYz1jcmYgbWJ0cmVl
            PTEgY3JmPTIzLjAgcWNvbXA9MC42MCBxcG1pbj0wIHFwbWF4PTY5IHFwc3RlcD00IGlwX3JhdGlvPTEuNDAgYXE9MToxLjAwAIAA
            AAAgZYiEBHxGKAAKSccAASOY4AAtrScnJ1111111111114AAAAAGQZo4CPhGAAAAB0GaVAI+EYAAAAAGQZpgEPCMAAAABkGagD/C
            MA==
        """.trimIndent().replace("\n", "")
    }
}
