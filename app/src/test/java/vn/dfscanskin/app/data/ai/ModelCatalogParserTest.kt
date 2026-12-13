package vn.dfscanskin.app.data.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import vn.dfscanskin.app.data.auth.HttpResult
import vn.dfscanskin.app.data.auth.HttpTransport
import vn.dfscanskin.app.data.auth.PlanUseNotAuthorized
import vn.dfscanskin.app.data.auth.ProfileTokenProvider
import vn.dfscanskin.app.data.auth.CHATGPT_DIRECT_SCOPE
import vn.dfscanskin.app.data.auth.OAuthProtocolException
import vn.dfscanskin.app.data.storage.CredentialSet
import vn.dfscanskin.app.data.storage.InMemoryProfileRefreshLock
import vn.dfscanskin.app.data.storage.SecretStore

class ModelCatalogParserTest {
    @Test fun keepsVisibleModelsInServerOrderAndIgnoresHiddenModels() {
        val models = ModelCatalogParser.parse("""{"models":[{"slug":"first","display_name":"First model","visibility":"list"},{"slug":"hidden","display_name":"Hidden","visibility":"private"},{"slug":"second","display_name":"Second model","visibility":"list"}]}""")
        assertEquals(listOf(AvailableModel("first", "First model"), AvailableModel("second", "Second model")), models)
    }

    @Test fun identityOnlyProfileCannotMakeAModelRequest() {
        val profileId = "identity-only"
        val profile = CredentialSet(profileId, "issued-client", "https://auth.openai.com", "subject", setOf("openid", "profile"),
            expiresAtEpochSeconds = null, idToken = "verified-id-token", accessToken = null, refreshToken = null, stableHostId = "urn:uuid:host")
        var networkCalls = 0
        val network = HttpTransport { _, _, _, _ -> networkCalls++; HttpResult(200, "{}", null) }
        val store = object : SecretStore {
            override fun replace(profileId: String, credentials: CredentialSet) = Unit
            override fun read(profileId: String) = profile.takeIf { it.profileId == profileId }
            override fun delete(profileId: String) = Unit
        }
        val provider = ProfileTokenProvider(store, InMemoryProfileRefreshLock(), network)
        val repository = ModelRepository(provider, network)

        assertEquals(FixedModelError.NOT_ENTITLED, repository.resolveFixedModel(profileId).error)
        assertThrows(PlanUseNotAuthorized::class.java) { repository.listModels(profileId) }
        assertEquals(0, networkCalls)
    }

    @Test fun fixedPolicySelectsOnlyExactGPT56CatalogNameAndKeepsServerSlug() {
        val resolution = FixedModelPolicy.resolve(listOf(
            AvailableModel("server-model-id", "GPT-5.6"),
            AvailableModel("pro-id", "GPT-5.6 Pro"),
            AvailableModel("dated-id", "GPT-5.6-2026-09-01"),
        ))
        assertEquals(AvailableModel("server-model-id", "GPT-5.6"), resolution.model)
        assertEquals(null, resolution.error)
    }

    @Test fun fixedPolicyRejectsMissingOrAmbiguousCatalogIdentity() {
        assertEquals(FixedModelError.MISSING, FixedModelPolicy.resolve(listOf(AvailableModel("pro", "GPT-5.6 Pro"))).error)
        assertEquals(FixedModelError.AMBIGUOUS, FixedModelPolicy.resolve(listOf(
            AvailableModel("one", "GPT-5.6"), AvailableModel("two", "GPT 5.6"),
        )).error)
    }

    @Test fun fixedPolicyAcceptsTheDocumentedSolDesignationAndKeepsTheAccountSlug() {
        val expected = AvailableModel("account-issued-56-sol", "GPT-5.6-Sol")
        val resolution = FixedModelPolicy.resolve(listOf(
            AvailableModel("gpt-6.1-sol", "GPT-6.1-Sol"),
            AvailableModel("gpt-5.6-terra", "GPT-5.6-Terra"),
            expected,
            AvailableModel("gpt-5.6-luna", "GPT-5.6-Luna"),
        ))
        assertEquals(expected, resolution.model)
        assertEquals(null, resolution.error)
    }

    @Test fun fixedPolicyDoesNotSubstituteAnotherTierOrChooseBetweenEquivalentEntries() {
        assertEquals(FixedModelError.MISSING, FixedModelPolicy.resolve(listOf(
            AvailableModel("terra", "GPT-5.6-Terra"),
            AvailableModel("luna", "GPT-5.6-Luna"),
            AvailableModel("pro", "GPT-5.6 Pro"),
            AvailableModel("dated", "GPT-5.6-Sol-2026-09-01"),
        )).error)
        assertEquals(FixedModelError.AMBIGUOUS, FixedModelPolicy.resolve(listOf(
            AvailableModel("alias", "GPT-5.6"), AvailableModel("sol", "GPT-5.6-Sol"),
        )).error)
    }

    @Test fun catalogRequiresStringSlugDisplayNameAndVisibility() {
        assertThrows(OAuthProtocolException::class.java) { ModelCatalogParser.parse("""{"models":[{"slug":7,"display_name":"GPT-5.6","visibility":"list"}]}""") }
        assertThrows(OAuthProtocolException::class.java) { ModelCatalogParser.parse("""{"models":[{"slug":"model","display_name":true,"visibility":"list"}]}""") }
        assertThrows(OAuthProtocolException::class.java) { ModelCatalogParser.parse("""{"models":[{"slug":"model","display_name":"GPT-5.6","visibility":1}]}""") }
    }

    @Test fun diagnosticSinkFailureDoesNotChangeCatalogResolutionOrRepeatRequest() {
        val profileId = "profile"
        val profile = CredentialSet(profileId, "issued-client", "https://auth.openai.com", "subject", setOf(CHATGPT_DIRECT_SCOPE),
            expiresAtEpochSeconds = System.currentTimeMillis() / 1000 + 3600, idToken = "id-token", accessToken = "access-token", refreshToken = null, stableHostId = "urn:uuid:host")
        val secretStore = object : SecretStore {
            override fun replace(profileId: String, credentials: CredentialSet) = Unit
            override fun read(profileId: String) = profile.takeIf { it.profileId == profileId }
            override fun delete(profileId: String) = Unit
        }
        var networkCalls = 0
        val transport = HttpTransport { _, _, _, _ ->
            networkCalls++
            HttpResult(200, """{"models":[{"slug":"server-model","display_name":"GPT-5.6","visibility":"list"}]}""", null)
        }
        val provider = ProfileTokenProvider(secretStore, InMemoryProfileRefreshLock(), transport)
        val repository = ModelRepository(provider, transport) { error("disk unavailable") }

        val catalog = repository.listModels(profileId)
        val resolution = FixedModelPolicy.resolve(catalog)

        assertEquals(listOf(AvailableModel("server-model", "GPT-5.6")), catalog)
        assertEquals(AvailableModel("server-model", "GPT-5.6"), resolution.model)
        assertEquals(null, resolution.error)
        assertEquals(1, networkCalls)
    }
}
