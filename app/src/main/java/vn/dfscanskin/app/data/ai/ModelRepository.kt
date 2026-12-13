package vn.dfscanskin.app.data.ai

import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.JsonPrimitive
import vn.dfscanskin.app.data.auth.HttpTransport
import vn.dfscanskin.app.data.auth.OAuthProtocolException
import vn.dfscanskin.app.data.auth.OPENAI_MODEL_ENDPOINT
import vn.dfscanskin.app.data.auth.ProfileTokenProvider

data class AvailableModel(val slug: String, val displayName: String)

data class FixedModelResolution(val model: AvailableModel?, val error: FixedModelError?) {
    val isAvailable: Boolean get() = model != null && error == null
}

enum class FixedModelError { NOT_ENTITLED, MISSING, AMBIGUOUS }

object FixedModelPolicy {
    const val DISPLAY_NAME = "GPT 5.6"

    fun resolve(catalog: List<AvailableModel>): FixedModelResolution {
        val matches = catalog.filter { normalizeDesignation(it.displayName) in setOf("GPT5.6", "GPT5.6SOL") }
        return when (matches.size) {
            1 -> FixedModelResolution(matches.single(), null)
            0 -> FixedModelResolution(null, FixedModelError.MISSING)
            else -> FixedModelResolution(null, FixedModelError.AMBIGUOUS)
        }
    }

    private fun normalizeDesignation(value: String): String = value
        .filterNot { it.isWhitespace() || it == '-' }
        .uppercase()
}

object ModelCatalogParser {
    fun parse(body: String): List<AvailableModel> {
        return try {
            val models = vn.dfscanskin.app.data.auth.parseJsonObject(body, "Model catalog response is invalid")["models"]?.jsonArray
                ?: throw OAuthProtocolException("Model catalog response is invalid")
            models.mapNotNull { value ->
                val model = value.jsonObject
                val visibility = stringField(model["visibility"])
                if (visibility != "list") return@mapNotNull null
                val slug = stringField(model["slug"]).takeIf(String::isNotBlank)
                    ?: throw OAuthProtocolException("Model catalog response is invalid")
                val name = stringField(model["display_name"]).takeIf(String::isNotBlank)
                    ?: throw OAuthProtocolException("Model catalog response is invalid")
                AvailableModel(slug, name)
            }
        } catch (error: OAuthProtocolException) {
            throw error
        } catch (_: Exception) {
            throw OAuthProtocolException("Model catalog response is invalid")
        }
    }

    private fun stringField(value: kotlinx.serialization.json.JsonElement?): String {
        val primitive = value as? JsonPrimitive
        if (primitive?.isString != true) throw OAuthProtocolException("Model catalog response is invalid")
        return primitive.content
    }
}

/** Fetches the selected profile's live catalog; no catalog is shared between accounts or hard-coded. */
class ModelRepository(
    private val tokenProvider: ProfileTokenProvider,
    private val transport: HttpTransport,
    private val catalogDiagnosticSink: (List<AvailableModel>) -> Unit = {},
) {
    fun listModels(profileId: String): List<AvailableModel> {
        val token = tokenProvider.accessToken(profileId)
        val result = transport.execute(OPENAI_MODEL_ENDPOINT, "GET", mapOf("Authorization" to "Bearer $token"), null)
        if (result.status != 200) throw OAuthProtocolException("Model catalog request failed (HTTP ${result.status})")
        val catalog = ModelCatalogParser.parse(result.body)
        runCatching { catalogDiagnosticSink(catalog) }
        return catalog
    }

    fun resolveFixedModel(profileId: String): FixedModelResolution = try {
        FixedModelPolicy.resolve(listModels(profileId))
    } catch (_: vn.dfscanskin.app.data.auth.PlanUseNotAuthorized) {
        FixedModelResolution(null, FixedModelError.NOT_ENTITLED)
    }
}
