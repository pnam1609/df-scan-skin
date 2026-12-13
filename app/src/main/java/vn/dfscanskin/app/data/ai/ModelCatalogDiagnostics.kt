package vn.dfscanskin.app.data.ai

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.int
import vn.dfscanskin.app.data.storage.AtomicFileStore
import java.io.File
import java.time.Clock
import java.time.Instant

data class CatalogDiagnosticModel(val slug: String, val displayName: String)

data class ModelCatalogDiagnosticSnapshot(
    val schemaVersion: Int = SCHEMA_VERSION,
    val capturedAtUtc: String,
    val models: List<CatalogDiagnosticModel>,
) {
    companion object { const val SCHEMA_VERSION = 1 }
}

/** Retains one bounded snapshot of visible catalog labels and server slugs, without request or account data. */
class ModelCatalogDiagnosticStore(
    private val file: File,
    private val files: AtomicFileStore,
    private val clock: Clock = Clock.systemUTC(),
) {
    @Synchronized
    fun record(catalog: List<AvailableModel>) {
        require(catalog.size <= MAX_MODELS)
        val snapshot = ModelCatalogDiagnosticSnapshot(
            capturedAtUtc = Instant.now(clock).toString(),
            models = catalog.map { CatalogDiagnosticModel(safeText(it.slug), safeText(it.displayName)) },
        )
        val bytes = encode(snapshot)
        require(bytes.size <= MAX_BYTES)
        files.write(file, bytes)
    }

    @Synchronized
    fun read(): ModelCatalogDiagnosticSnapshot? {
        if (file.isFile && file.length() > MAX_BYTES) return null
        val bytes = files.read(file) ?: return null
        if (bytes.size > MAX_BYTES) return null
        return runCatching { decode(bytes) }.getOrNull()
    }

    private fun encode(snapshot: ModelCatalogDiagnosticSnapshot): ByteArray = buildJsonObject {
        put("schemaVersion", JsonPrimitive(snapshot.schemaVersion))
        put("capturedAtUtc", JsonPrimitive(snapshot.capturedAtUtc))
        put("models", JsonArray(snapshot.models.map { model -> buildJsonObject {
            put("slug", JsonPrimitive(model.slug))
            put("displayName", JsonPrimitive(model.displayName))
        } }))
    }.toString().toByteArray(Charsets.UTF_8)

    private fun decode(bytes: ByteArray): ModelCatalogDiagnosticSnapshot {
        val root = Json.parseToJsonElement(bytes.toString(Charsets.UTF_8)).jsonObject
        require(root.keys == setOf("schemaVersion", "capturedAtUtc", "models"))
        require(root.getValue("schemaVersion").jsonPrimitive.int == ModelCatalogDiagnosticSnapshot.SCHEMA_VERSION)
        val capturedAt = root.getValue("capturedAtUtc").jsonPrimitive.content
        require(capturedAt.length <= MAX_TIMESTAMP_LENGTH && Instant.parse(capturedAt).toString() == capturedAt)
        val modelsJson = root.getValue("models").jsonArray
        require(modelsJson.size <= MAX_MODELS)
        val models = modelsJson.map { value ->
            val obj = value.jsonObject
            require(obj.keys == setOf("slug", "displayName"))
            val slugValue = obj.getValue("slug").jsonPrimitive
            val displayNameValue = obj.getValue("displayName").jsonPrimitive
            require(slugValue.isString && displayNameValue.isString)
            val slug = slugValue.content
            val displayName = displayNameValue.content
            require(slug.length <= MAX_TEXT_LENGTH && displayName.length <= MAX_TEXT_LENGTH)
            CatalogDiagnosticModel(slug, displayName)
        }
        return ModelCatalogDiagnosticSnapshot(capturedAtUtc = capturedAt, models = models)
    }

    private fun safeText(value: String): String {
        require(value.length <= MAX_TEXT_LENGTH)
        return value.map { if (it.isISOControl()) '\uFFFD' else it }.joinToString("")
    }

    companion object {
        const val MAX_MODELS = 100
        const val MAX_TEXT_LENGTH = 256
        const val MAX_BYTES = 64 * 1024
        private const val MAX_TIMESTAMP_LENGTH = 40
    }
}
