package vn.dfscanskin.app.data.storage

import java.io.File

/** Stores the original JSON only after its caller has validated the complete rule set. */
class AtomicListingRuleStore(
    private val file: File,
    private val files: AtomicFileStore,
) {
    @Synchronized
    fun read(): ByteArray? {
        require(!file.isFile || file.length() <= MAX_BYTES)
        return files.read(file)?.also { require(it.size <= MAX_BYTES) }
    }

    @Synchronized
    fun replace(validatedJson: ByteArray) {
        require(validatedJson.size <= MAX_BYTES)
        files.write(file, validatedJson)
    }

    @Synchronized
    fun delete() = files.delete(file)

    companion object {
        const val MAX_BYTES = 128 * 1024
    }
}