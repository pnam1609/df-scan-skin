package vn.dfscanskin.app.data.ai

import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream
import java.security.MessageDigest
import kotlinx.serialization.json.*
import vn.dfscanskin.app.data.auth.*
import vn.dfscanskin.app.data.storage.*

class SingleImageAnalysisClientTest {
    @Test fun readsFragmentedDeltasOnlyAfterCompletedEvent() {
        val stream = ("data: {\"type\":\"response.output_text.delta\",\"delta\":\"{\\\"schemaVersion\\\":2,\\\"rows\\\":\"}\n\n" +
            "data: {\"type\":\"response.output_text.delta\",\"delta\":\"[]}\"}\n\n" +
            "data: {\"type\":\"response.completed\",\"response\":{\"status\":\"completed\"}}\n\n").toByteArray()
        val result = ResponsesSseReader.read(FragmentedInputStream(stream, 3))
        assertEquals("{\"schemaVersion\":2,\"rows\":[]}", result)
        assertEquals(emptyList<ExtractedListing>(), ExtractionJsonParser.parse(result).rows)
    }

    @Test fun rejectsFailedAfterPartialOutput() {
        val stream = "data: {\"type\":\"response.output_text.delta\",\"delta\":\"partial\"}\n\n" +
            "data: {\"type\":\"response.failed\",\"response\":{\"status\":\"failed\"}}\n\n"
        assertThrows(AnalysisHttpFailure::class.java) { ResponsesSseReader.read(stream.byteInputStream()) }
    }

    @Test fun reportsUsageLimitWhenFailureArrivesAfterDelta() {
        val stream = "data: {\"type\":\"response.output_text.delta\",\"delta\":\"partial\"}\n\n" +
            "data: {\"type\":\"response.failed\",\"response\":{\"status\":\"failed\",\"error\":{\"code\":\"subscription_sharing_usage_limit_exceeded\"}}}\n\n"
        val failure = assertThrows(AnalysisHttpFailure::class.java) { ResponsesSseReader.read(stream.byteInputStream()) }
        assertEquals(429, failure.status)
        assertEquals("subscription_sharing_usage_limit_exceeded", failure.safeCode)
    }

    @Test fun rejectsIncompleteAndTruncatedStreams() {
        assertThrows(AnalysisIncomplete::class.java) {
            ResponsesSseReader.read("data: {\"type\":\"response.incomplete\"}\n\n".byteInputStream())
        }
        assertThrows(AnalysisIncomplete::class.java) {
            ResponsesSseReader.read("data: {\"type\":\"response.output_text.delta\",\"delta\":\"{}\"}\n\n".byteInputStream())
        }
        assertThrows(AnalysisIncomplete::class.java) {
            ResponsesSseReader.read("data: {\"type\":\"response.completed\",\"response\":{\"status\":\"incomplete\"}}\n\n".byteInputStream())
        }
    }

    @Test fun acceptsCompletedEnvelopeLargerThanOldLineLimit() {
        val padding = "x".repeat(20_000)
        val completed = "data: {\"type\":\"response.completed\",\"padding\":\"$padding\",\"response\":{\"status\":\"completed\"}}\n\n"
        val stream = "data: {\"type\":\"response.output_text.delta\",\"delta\":\"{\\\"schemaVersion\\\":2,\\\"rows\\\":[]}\"}\n\n" + completed
        assertEquals("{\"schemaVersion\":2,\"rows\":[]}", ResponsesSseReader.read(stream.byteInputStream()))
    }

    @Test fun extractsStrictRowsAndKeepsUnknownValuesNull() {
        val extraction = ExtractionJsonParser.parse("""{"schemaVersion":2,"rows":[{"bounds":{"x":0.1,"y":0.2,"width":0.3,"height":0.4},"weaponName":{"rawText":"Vandal","interpretationHint":null},"skinVariant":{"rawText":"Superior | C","interpretationHint":null},"tierLabel":{"rawText":"C","interpretationHint":null},"priceText":{"rawText":"1200","interpretationHint":null}}]}""")
        assertEquals("Vandal", extraction.rows.single().weaponName?.rawText)
        assertEquals("Superior | C", extraction.rows.single().skinVariant?.rawText)
        assertEquals("1200", extraction.rows.single().priceText?.rawText)
        assertEquals(0.1, extraction.rows.single().bounds?.x ?: 0.0, 0.00001)
    }

    @Test fun rejectsMalformedUnknownFieldsAndInvalidBounds() {
        assertThrows(Exception::class.java) { ExtractionJsonParser.parse("not json") }
        assertThrows(IllegalArgumentException::class.java) { ExtractionJsonParser.parse("""{"schemaVersion":2,"rows":[],"extra":1}""") }
        assertThrows(IllegalArgumentException::class.java) {
            ExtractionJsonParser.parse("""{"schemaVersion":2,"rows":[{"bounds":{"x":0.8,"y":0,"width":0.4,"height":0},"weaponName":null,"skinVariant":null,"tierLabel":null,"priceText":null}]}""")
        }
        assertThrows(IllegalArgumentException::class.java) {
            ExtractionJsonParser.parse("""{"schemaVersion":2,"rows":[{"bounds":{"x":"0.1","y":0,"width":0.2,"height":0.2},"weaponName":null,"skinVariant":null,"tierLabel":null,"priceText":null}]}""")
        }
        val row = "\"bounds\":null,\"weaponName\":{\"rawText\":%s,\"interpretationHint\":null},\"skinVariant\":null,\"tierLabel\":null,\"priceText\":null"
        assertThrows(IllegalArgumentException::class.java) { ExtractionJsonParser.parse("""{"schemaVersion":2,"rows":[{${row.replace("%s", "3000")}}]}""") }
        assertThrows(IllegalArgumentException::class.java) { ExtractionJsonParser.parse("""{"schemaVersion":2,"rows":[{${row.replace("%s", "true")}}]}""") }
        assertThrows(IllegalArgumentException::class.java) { ExtractionJsonParser.parse("""{"schemaVersion":2,"rows":[{${row.replace("%s", "null")}}]}""") }
    }

    @Test fun rejectsOldSchemaAndTimerFields() {
        assertThrows(IllegalArgumentException::class.java) { ExtractionJsonParser.parse("""{"rows":[]}""") }
        assertThrows(IllegalArgumentException::class.java) { ExtractionJsonParser.parse("""{"schemaVersion":2,"rows":[{"bounds":null,"weaponName":null,"skinVariant":null,"tierLabel":null,"priceText":null,"timerText":null}]}""") }
    }

    @Test fun sendsOneCaptureUsingTheFixedCatalogModelWithoutFallback() {
        val image = byteArrayOf(137.toByte(), 80, 78, 71, 13, 10, 26, 10)
        val hash = MessageDigest.getInstance("SHA-256").digest(image).joinToString("") { "%02x".format(it) }
        val manifest = CaptureManifest(captureId = "capture-1", runId = null, watchItemId = null, source = "manual_import", imageFileName = "capture.png", imageSha256 = hash, imageSizeBytes = image.size.toLong(), capturedAtUtc = "2026-01-01T00:00:00Z", capturedElapsedMs = null, bootSessionId = null, width = null, height = null, orientationDegrees = null, pageId = null, viewportId = null, sequence = null, pairedCaptureId = null, sourceUriForDisplay = null)
        val captureRepository = object : CaptureRepository {
            override fun save(image: ByteArray, manifest: CaptureManifest) = manifest
            override fun get(captureId: String) = manifest.takeIf { captureId == manifest.captureId }
            override fun readImage(captureId: String) = image.takeIf { captureId == manifest.captureId }
            override fun delete(captureId: String) = Unit
            override fun recover() = RecoveryReport(emptyList(), emptyList())
            override fun enforceRetention(maxOwnedImages: Int, activeEvidenceIds: Set<String>) = emptyList<String>()
            override fun exportManifest(captureId: String) = null
        }
        val profileId = "profile-1"
        val secretStore = object : SecretStore {
            private val credentials = CredentialSet(profileId, "issued-client", OPENAI_ISSUER, "subject", setOf(CHATGPT_DIRECT_SCOPE), 10_000L, "id", "access-token", "refresh-token", "host")
            override fun replace(profileId: String, credentials: CredentialSet) = Unit
            override fun read(profileId: String) = credentials.takeIf { it.profileId == profileId }
            override fun delete(profileId: String) = Unit
        }
        val lock = object : ProfileRefreshLock {
            override fun <T> withProfileLock(profileId: String, action: () -> T): T = action()
        }
        val tokenProvider = ProfileTokenProvider(secretStore, lock, clock = { 100L })
        var catalogRequests = 0
        var catalogBody = """{"models":[{"visibility":"list","slug":"real-gpt-56-slug","display_name":"GPT-5.6"}]}"""
        val catalogTransport = HttpTransport { _, _, _, _ -> catalogRequests++; HttpResult(200, catalogBody, null) }
        val requests = mutableListOf<JsonObject>()
        var streamClosed = false
        val responseBody = "data: {\"type\":\"response.output_text.delta\",\"delta\":\"{\\\"schemaVersion\\\":2,\\\"rows\\\":[]}\"}\n\n" +
            "data: {\"type\":\"response.completed\",\"response\":{\"status\":\"completed\"}}\n\n"
        val client = SingleImageAnalysisClient(captureRepository, tokenProvider, ModelRepository(tokenProvider, catalogTransport), ResponsesStreamTransport { token, request ->
            assertEquals("access-token", token)
            requests.add(Json.parseToJsonElement(String(request, Charsets.UTF_8)).jsonObject)
            StreamResponse(200, "req_123", responseBody.byteInputStream()) { streamClosed = true }
        })

        val result = client.analyze(profileId, "capture-1")
        assertEquals("capture-1", result.captureId)
        assertEquals(hash, result.imageSha256)
        assertEquals("real-gpt-56-slug", result.modelSlug)
        assertEquals("req_123", result.requestId)
        assertTrue(streamClosed)
        assertThrows(InvalidCapture::class.java) { client.analyze(profileId, "deleted-capture") }
        assertEquals(1, catalogRequests)
        assertEquals(1, requests.size)
        catalogBody = """{"models":[{"visibility":"list","slug":"pro-slug","display_name":"GPT-5.6 Pro"}]}"""
        assertThrows(FixedModelUnavailable::class.java) { client.analyze(profileId, "capture-1") }
        assertEquals(2, catalogRequests)
        assertEquals(1, requests.size)
        val body = requests.single()
        assertEquals(false, body.getValue("store").jsonPrimitive.boolean)
        assertEquals(true, body.getValue("stream").jsonPrimitive.boolean)
        assertEquals("real-gpt-56-slug", body.getValue("model").jsonPrimitive.content)
        assertFalse(body.containsKey("text"))
        val input = body.getValue("input").jsonArray.single().jsonObject.getValue("content").jsonArray
        assertEquals(2, input.size)
        assertEquals("input_image", input[1].jsonObject.getValue("type").jsonPrimitive.content)
        assertTrue(input[1].jsonObject.getValue("image_url").jsonPrimitive.content.startsWith("data:image/png;base64,"))
        assertFalse(input[0].jsonObject.getValue("text").jsonPrimitive.content.contains("manual_import"))
    }

    private class FragmentedInputStream(private val bytes: ByteArray, private val fragmentSize: Int) : ByteArrayInputStream(bytes) {
        override fun read(target: ByteArray, offset: Int, length: Int): Int = super.read(target, offset, minOf(length, fragmentSize))
    }
}
