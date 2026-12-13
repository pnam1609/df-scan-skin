package vn.dfscanskin.app.platform.settings

import android.content.ContentResolver
import android.net.Uri
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import vn.dfscanskin.app.data.storage.AtomicListingRuleStore
import java.io.ByteArrayOutputStream

/** Reads a user selected JSON document without loading an unbounded provider stream. */
class AndroidListingRulesImporter(
    private val contentResolver: ContentResolver,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    suspend fun read(uri: Uri): ByteArray = withContext(ioDispatcher) {
        val stream = contentResolver.openInputStream(uri)
            ?: throw IllegalArgumentException("Selected document is unavailable")
        stream.use { input ->
            val output = ByteArrayOutputStream()
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                if (output.size() + count > AtomicListingRuleStore.MAX_BYTES) {
                    throw IllegalArgumentException("Selected document is too large")
                }
                output.write(buffer, 0, count)
            }
            output.toByteArray()
        }
    }
}