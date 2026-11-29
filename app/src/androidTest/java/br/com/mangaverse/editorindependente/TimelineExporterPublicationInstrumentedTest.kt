package br.com.mangaverse.editorindependente

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.pm.ProviderInfo
import android.database.Cursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.test.mock.MockContentResolver
import android.util.Base64
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Exercises the production timeline exporter only against disposable files behind a fake SAF provider. */
@RunWith(AndroidJUnit4::class)
class TimelineExporterPublicationInstrumentedTest {
    @Test
    fun successfulExportLeavesProviderSourceByteForByteUnchanged() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dir = freshTestDir(context, "timeline-publication-success")
        val provider = FakeTimelineExportProvider(dir, failOutputAfterBytes = null)
        try {
            val original = provider.sourceBytes()
            val result = TimelineExporter.export(
                provider.resolver(context), listOf(provider.clip()), provider.destinationUri, dir
            )

            assertEquals(1, result.clips)
            assertTrue("Expected a non-empty private MP4 publication", result.outputBytes > 0L)
            assertTrue("Fake provider received no output", provider.publishedBytes() > 0L)
            assertEquals("Source document changed during successful export", original.toList(), provider.sourceBytes().toList())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun nonSeekableDestinationFailsClosedWithoutChangingSource() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dir = freshTestDir(context, "timeline-publication-failure")
        val provider = FakeTimelineExportProvider(dir, failOutputAfterBytes = 256)
        try {
            val original = provider.sourceBytes()
            var failure: IOException? = null
            try {
                TimelineExporter.export(
                    provider.resolver(context), List(256) { provider.clip() }, provider.destinationUri, dir
                )
            } catch (e: IOException) {
                failure = e
            }

            assertTrue("Expected the non-seekable destination to be rejected", failure != null)
            assertTrue("Failure injector did not reach its partial-write point", provider.awaitInjectedFailure())
            assertEquals("Non-seekable destination must be rejected before any publication", 0L, provider.publishedBytes())
            assertEquals("Source document was truncated or modified by destination failure", original.toList(), provider.sourceBytes().toList())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun rejectsNonEmptyDestinationWithoutOverwritingIt() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dir = freshTestDir(context, "timeline-publication-existing-destination")
        val provider = FakeTimelineExportProvider(dir, failOutputAfterBytes = null)
        val existing = byteArrayOf(9, 8, 7, 6)
        provider.seedDestination(existing)
        try {
            val original = provider.sourceBytes()
            var failure: IOException? = null
            try {
                TimelineExporter.export(
                    provider.resolver(context), listOf(provider.clip()), provider.destinationUri, dir
                )
            } catch (error: IOException) {
                failure = error
            }

            assertTrue("Expected the non-empty target to be rejected", failure != null)
            assertEquals(existing.toList(), provider.destinationBytes().toList())
            assertEquals(original.toList(), provider.sourceBytes().toList())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun unknownSourceIdentityFailsClosedWithoutPublishingOrChangingSource() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dir = freshTestDir(context, "timeline-publication-unknown-source-identity")
        val provider = FakeTimelineExportProvider(dir, failOutputAfterBytes = null, unknownSourceIdentity = true)
        val render = File(dir, "completed-private-render.mp4").apply { writeBytes(ByteArray(1024) { it.toByte() }) }
        try {
            val original = provider.sourceBytes()
            var failure: IOException? = null
            try {
                MediaStoreTrimPublisher.publish(
                    provider.resolver(context), listOf(Uri.parse(provider.clip().uri)),
                    provider.destinationUri, render
                )
            } catch (error: IOException) {
                failure = error
            }

            assertTrue("Unknown source identity must block publication", failure != null)
            assertTrue(failure?.message.orEmpty().contains("originais", ignoreCase = true))
            assertEquals("Destination must remain empty when source identity is unknown", 0L, provider.publishedBytes())
            assertEquals("Source changed after identity refusal", original.toList(), provider.sourceBytes().toList())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun unknownDestinationIdentityFailsClosedWithoutPublishingOrChangingSource() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dir = freshTestDir(context, "timeline-publication-unknown-destination-identity")
        val provider = FakeTimelineExportProvider(dir, failOutputAfterBytes = null, unknownDestinationIdentity = true)
        val render = File(dir, "completed-private-render.mp4").apply { writeBytes(ByteArray(1024) { it.toByte() }) }
        try {
            val original = provider.sourceBytes()
            var failure: IOException? = null
            try {
                MediaStoreTrimPublisher.publish(
                    provider.resolver(context), listOf(Uri.parse(provider.clip().uri)),
                    provider.destinationUri, render
                )
            } catch (error: IOException) {
                failure = error
            }

            assertTrue("Unknown destination identity must block publication", failure != null)
            assertTrue(failure?.message.orEmpty().contains("identidade", ignoreCase = true))
            assertEquals("Destination must remain empty when its identity is unknown", 0L, provider.publishedBytes())
            assertEquals("Source changed after identity refusal", original.toList(), provider.sourceBytes().toList())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun partialPublicationIsPreservedAndSourceRemainsUnchanged() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dir = freshTestDir(context, "timeline-publication-cleanup")
        val provider = FakeTimelineExportProvider(dir, failOutputAfterBytes = null)
        val render = File(dir, "completed-private-render.mp4").apply { writeBytes(ByteArray(1024) { it.toByte() }) }
        try {
            val original = provider.sourceBytes()
            var failure: IOException? = null
            try {
                MediaStoreTrimPublisher.publish(
                    provider.resolver(context),
                    listOf(Uri.parse(provider.clip().uri)),
                    provider.destinationUri,
                    render
                ) { _, descriptor ->
                    FileOutputStream(descriptor.fileDescriptor).use { it.write(byteArrayOf(1, 2, 3, 4)) }
                    throw IOException("injected write failure after a prefix")
                }
            } catch (error: IOException) {
                failure = error
            }

            assertTrue("Expected injected partial publication failure", failure != null)
            assertEquals("Partial destination must be preserved; cleanup is forbidden", 4L, provider.publishedBytes())
            assertEquals("Source changed after partial publication failure", original.toList(), provider.sourceBytes().toList())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun rejectsDestinationAliasOfSourceWithoutChangingOriginal() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dir = freshTestDir(context, "timeline-publication-alias")
        val provider = FakeTimelineExportProvider(dir, failOutputAfterBytes = null)
        try {
            val original = provider.sourceBytes()
            var failure: IOException? = null
            try {
                TimelineExporter.export(
                    provider.resolver(context), listOf(provider.clip()), provider.sourceAliasUri, dir
                )
            } catch (e: IOException) {
                failure = e
            }

            assertTrue("Expected the source inode alias to be rejected", failure != null)
            assertTrue(failure?.message.orEmpty().contains("original", ignoreCase = true))
            assertEquals("Aliased source document changed after refusal", original.toList(), provider.sourceBytes().toList())
            assertEquals("No bytes should have been published to a source alias", 0L, provider.publishedBytes())
        } finally {
            dir.deleteRecursively()
        }
    }

    private fun freshTestDir(context: Context, name: String) = File(context.cacheDir, name).apply {
        deleteRecursively()
        check(mkdirs())
    }

    private class FakeTimelineExportProvider(
        private val testDir: File,
        private val failOutputAfterBytes: Int?,
        private val unknownSourceIdentity: Boolean = false,
        private val unknownDestinationIdentity: Boolean = false
    ) : ContentProvider() {
        private val sourceFile = File(testDir, "disposable-source.mp4").apply {
            writeBytes(Base64.decode(TEST_H264_MP4_BASE64, Base64.DEFAULT))
        }
        private val outputFile = File(testDir, "disposable-destination.mp4")
        private val failureReached = CountDownLatch(if (failOutputAfterBytes == null) 0 else 1)
        val destinationUri: Uri = Uri.parse("content://$AUTHORITY/destination")
        val sourceAliasUri: Uri = Uri.parse("content://$AUTHORITY/source-alias")

        fun resolver(context: Context): MockContentResolver {
            val info = ProviderInfo().apply { authority = AUTHORITY }
            attachInfo(context, info)
            return MockContentResolver(context).apply { addProvider(AUTHORITY, this@FakeTimelineExportProvider) }
        }

        fun clip() = TimelineClip(Uri.parse("content://$AUTHORITY/source").toString(), "disposable-source.mp4", "video/mp4")
        fun sourceBytes() = sourceFile.readBytes()
        fun seedDestination(bytes: ByteArray) { outputFile.writeBytes(bytes) }
        fun destinationBytes() = outputFile.readBytes()
        fun publishedBytes() = outputFile.length()
        fun awaitInjectedFailure() = failureReached.await(5, TimeUnit.SECONDS)

        override fun onCreate() = true
        override fun getType(uri: Uri) = if (uri.path == "/source" || uri.path == "/source-alias") "video/mp4" else "video/mp4"
        override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor? = null
        override fun insert(uri: Uri, values: ContentValues?) = throw UnsupportedOperationException()
        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String?>?): Int =
            if (uri.path == "/destination" && outputFile.exists() && outputFile.delete()) 1 else 0
        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String?>?) = throw UnsupportedOperationException()

        override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
            val path = uri.path
            if (path == "/source" || path == "/source-alias") {
                if (mode != "r") throw IOException("Fake source is read-only")
                if (unknownSourceIdentity) throw IOException("Injected inability to prove source identity")
                return ParcelFileDescriptor.open(sourceFile, ParcelFileDescriptor.MODE_READ_ONLY)
            }
            if (path != "/destination") throw IOException("Unknown fake document: $uri")
            if (mode == "r") {
                if (!outputFile.exists()) outputFile.createNewFile()
                return ParcelFileDescriptor.open(outputFile, ParcelFileDescriptor.MODE_READ_ONLY)
            }
            if (mode != "rw") throw IOException("Unexpected fake destination mode: $mode")

            if (failOutputAfterBytes == null) {
                if (!outputFile.exists()) outputFile.createNewFile()
                val descriptor = ParcelFileDescriptor.open(outputFile, ParcelFileDescriptor.MODE_READ_WRITE)
                if (unknownDestinationIdentity) descriptor.close()
                return descriptor
            }

            // The receiver stores an initial prefix, then reports a provider-side failure to the writer.
            // This models a document provider that accepted part of the file before the transport failed.
            val (readEnd, writeEnd) = ParcelFileDescriptor.createReliablePipe()
            Thread({
                try {
                    // Do not drain initially: the large test sequence fills the pipe and blocks publication.
                    Thread.sleep(200)
                    val input = FileInputStream(readEnd.fileDescriptor)
                    FileOutputStream(outputFile).use { persisted ->
                        val buffer = ByteArray(64)
                        var remaining = failOutputAfterBytes
                        while (remaining > 0) {
                            val count = input.read(buffer, 0, minOf(buffer.size, remaining))
                            if (count < 0) break
                            persisted.write(buffer, 0, count)
                            persisted.flush()
                            remaining -= count
                        }
                    }
                    // Keep the descriptor open until closeWithError communicates the provider failure.
                    readEnd.closeWithError("injected partial publication failure")
                } catch (_: Exception) {
                    runCatching { readEnd.closeWithError("injected partial publication failure") }
                } finally {
                    failureReached.countDown()
                }
            }, "fake-timeline-provider-failure").start()
            return writeEnd
        }

        private companion object {
            const val AUTHORITY = "br.com.mangaverse.editorindependente.timelineexporttest"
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
}
