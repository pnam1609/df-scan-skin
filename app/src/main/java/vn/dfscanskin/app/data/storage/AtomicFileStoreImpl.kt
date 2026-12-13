package vn.dfscanskin.app.data.storage

import java.io.File
import java.io.FileOutputStream
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.util.UUID

/** Writes beside the destination, flushes bytes, then atomically renames on the same filesystem. */
class AtomicFileStoreImpl : AtomicFileStore {
    override fun write(file: File, bytes: ByteArray) {
        file.parentFile?.mkdirs()
        require(file.parentFile?.isDirectory == true) { "Storage directory unavailable" }
        val temporary = File(file.parentFile, ".${file.name}.${UUID.randomUUID()}.tmp")
        try {
            FileOutputStream(temporary).use { output ->
                output.write(bytes)
                output.fd.sync()
            }
            try {
                Files.move(temporary.toPath(), file.toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
            } catch (error: AtomicMoveNotSupportedException) {
                throw IllegalStateException("Atomic replacement is unavailable", error)
            }
        } finally {
            Files.deleteIfExists(temporary.toPath())
        }
    }

    override fun read(file: File): ByteArray? = if (file.isFile) file.readBytes() else null

    override fun delete(file: File) {
        Files.deleteIfExists(file.toPath())
    }

    override fun files(directory: File): List<File> = directory.listFiles()?.toList().orEmpty()
}
