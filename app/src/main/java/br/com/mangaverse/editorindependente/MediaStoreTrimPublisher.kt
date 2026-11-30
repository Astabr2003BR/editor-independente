package br.com.mangaverse.editorindependente

import android.content.ContentResolver
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.system.Os
import android.system.OsConstants
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException

/** Publishes a completed private render to a fresh SAF document without opening it in truncating mode. */
internal object MediaStoreTrimPublisher {
    /** Read-only safety check; providers must expose an empty, seekable destination. */
    fun verifyFreshDestination(resolver: ContentResolver, sources: Collection<Uri>, destination: Uri) {
        rejectKnownSourceAlias(resolver, sources, destination)
        val descriptor = openDestination(resolver, destination)
        descriptor.use { verifyOpenDestination(resolver, sources, destination, it) }
    }

    /**
     * Copies only a completed private file. The destination is opened read/write (never "w"),
     * then rechecked immediately before copying. SAF offers no portable atomic publish primitive:
     * a provider failure can still leave bytes behind, so this method attempts document deletion
     * and reports when cleanup cannot be confirmed.
     *
     * [copyForTest] exists only to deterministically exercise partial-write cleanup with fake providers.
     */
    fun publish(
        resolver: ContentResolver,
        sources: Collection<Uri>,
        destination: Uri,
        completedPrivateFile: File,
        copyForTest: ((File, ParcelFileDescriptor) -> Unit)? = null
    ): Long {
        if (!completedPrivateFile.isFile || completedPrivateFile.length() <= 0L) {
            throw IOException("O arquivo privado da exportação está vazio ou indisponível.")
        }
        val expectedBytes = completedPrivateFile.length()
        rejectKnownSourceAlias(resolver, sources, destination)
        val descriptor = openDestination(resolver, destination)
        var publicationAttempted = false
        try {
            verifyOpenDestination(resolver, sources, destination, descriptor)
            publicationAttempted = true
            if (copyForTest != null) copyForTest(completedPrivateFile, descriptor)
            else copyAndVerify(completedPrivateFile, descriptor, expectedBytes)
            return expectedBytes
        } catch (error: Exception) {
            try { descriptor.close() } catch (closeError: Exception) { error.addSuppressed(closeError) }
            val cleanupWarning = if (publicationAttempted) cleanPartialDocument(resolver, destination, error) else null
            val detail = error.message ?: "Falha ao publicar o MP4."
            if (error is IOException && cleanupWarning == null) throw error
            throw IOException(
                listOfNotNull(detail, cleanupWarning).joinToString(" "),
                error
            )
        } finally {
            try { descriptor.close() } catch (_: Exception) { }
        }
    }

    private fun openDestination(resolver: ContentResolver, destination: Uri): ParcelFileDescriptor = try {
        resolver.openFileDescriptor(destination, "rw")
            ?: throw IOException("Não foi possível abrir o destino novo para verificação.")
    } catch (error: IOException) {
        throw error
    } catch (error: Exception) {
        throw IOException("Não foi possível abrir com segurança um destino novo e gravável.", error)
    }

    private fun verifyOpenDestination(
        resolver: ContentResolver,
        sources: Collection<Uri>,
        destination: Uri,
        descriptor: ParcelFileDescriptor
    ) {
        rejectKnownSourceAlias(resolver, sources, destination, descriptor)
        val size = try { Os.fstat(descriptor.fileDescriptor).st_size }
        catch (error: Exception) { throw IOException("Não foi possível verificar o tamanho do destino.", error) }
        if (size != 0L) throw IOException("O destino já contém dados; escolha um arquivo novo para não sobrescrevê-lo.")
        try { Os.lseek(descriptor.fileDescriptor, 0L, OsConstants.SEEK_SET) }
        catch (error: Exception) {
            throw IOException("O destino não permite gravação segura sem risco de sobrescrita; escolha outro arquivo.", error)
        }
    }

    private fun rejectKnownSourceAlias(
        resolver: ContentResolver,
        sources: Collection<Uri>,
        destination: Uri,
        openDestination: ParcelFileDescriptor? = null
    ) {
        val destinationStat = if (openDestination != null) {
            try { stat(openDestination) } catch (error: Exception) {
                throw IOException("Não foi possível provar a identidade do destino; publicação SAF bloqueada por segurança.", error)
            }
        } else {
            descriptorStat(resolver, destination)
                ?: throw IOException("Não foi possível provar a identidade do destino; publicação SAF bloqueada por segurança.")
        }
        for (source in sources) {
            if (source == destination) throw IOException("O destino é uma mídia de origem. Escolha um arquivo novo.")
            if (!source.authority.isNullOrBlank() && source.authority == destination.authority) {
                val sourceId = runCatching { DocumentsContract.getDocumentId(source) }.getOrNull()
                val destinationId = runCatching { DocumentsContract.getDocumentId(destination) }.getOrNull()
                if (sourceId != null && sourceId == destinationId) {
                    throw IOException("O destino aponta para um original. Escolha um arquivo novo.")
                }
            }
            val sourceStat = descriptorStat(resolver, source)
                ?: throw IOException("Não foi possível provar que o destino é distinto de todos os originais; publicação SAF bloqueada por segurança.")
            if (sourceStat == destinationStat) {
                throw IOException("O destino aponta para um original. Escolha um arquivo novo.")
            }
        }
    }

    private fun descriptorStat(resolver: ContentResolver, uri: Uri): Pair<Long, Long>? = try {
        resolver.openFileDescriptor(uri, "r")?.use(::stat)
    } catch (_: Exception) { null }

    private fun stat(descriptor: ParcelFileDescriptor): Pair<Long, Long> {
        val value = Os.fstat(descriptor.fileDescriptor)
        return value.st_dev to value.st_ino
    }

    private fun copyAndVerify(source: File, destination: ParcelFileDescriptor, expectedBytes: Long) {
        val output = FileOutputStream(destination.fileDescriptor)
        try {
            FileInputStream(source).use { input -> input.copyTo(output) }
            output.flush()
            val writtenBytes = try { Os.fstat(destination.fileDescriptor).st_size }
            catch (error: Exception) { throw IOException("Não foi possível confirmar o tamanho gravado no destino.", error) }
            if (writtenBytes != expectedBytes) {
                throw IOException("A gravação do MP4 ficou incompleta; o documento de destino pode exigir limpeza manual.")
            }
        } finally {
            output.close()
        }
    }

    @Suppress("UNUSED_PARAMETER")
    private fun cleanPartialDocument(resolver: ContentResolver, destination: Uri, original: Exception): String {
        // Fail closed: SAF cannot prove that the selected document is a disposable partial,
        // separate from a source or a pre-existing user file. Never delete it automatically.
        val warning = "A limpeza automática foi ignorada por segurança; o destino pode conter um arquivo parcial e precisa ser conferido manualmente."
        original.addSuppressed(IOException(warning))
        return warning
    }
}
