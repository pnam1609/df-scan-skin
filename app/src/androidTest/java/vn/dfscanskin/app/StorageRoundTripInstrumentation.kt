package vn.dfscanskin.app

import android.app.Activity
import android.app.Instrumentation
import android.os.Build
import android.os.Bundle
import android.security.keystore.KeyInfo
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import vn.dfscanskin.app.data.ai.ModelCatalogDiagnosticStore
import vn.dfscanskin.app.data.storage.AndroidKeystoreCipher
import vn.dfscanskin.app.data.storage.AtomicFileStoreImpl
import vn.dfscanskin.app.data.storage.CredentialSet
import vn.dfscanskin.app.data.storage.EncryptedSecretStore
import java.io.File
import java.security.KeyStore
import java.util.UUID
import javax.crypto.SecretKeyFactory

/** Native storage regression probe. All records and keys belong to this isolated synthetic fixture. */
class StorageRoundTripInstrumentation : Instrumentation() {
    private var catalogDiagnostic = false
    private var imageProbe = false

    override fun onCreate(arguments: Bundle?) {
        super.onCreate(arguments)
        catalogDiagnostic = arguments?.getString("mode") == "catalog"
        imageProbe = arguments?.getString("mode") == "image_probe"
        start()
    }

    override fun onStart() {
        if (imageProbe) {
            val results = SyntheticImageAnalysisProbe(targetContext).run()
            finish(if (results.getString("image_probe") == "PASS") Activity.RESULT_OK else Activity.RESULT_CANCELED, results)
            return
        }
        if (catalogDiagnostic) {
            reportCatalogDiagnostic()
            return
        }
        val fixtureId = UUID.randomUUID().toString()
        val alias = "vn.dfscanskin.storage.test.$fixtureId"
        val directory = File(targetContext.cacheDir, "storage-test-$fixtureId")
        val results = Bundle().apply { putInt("sdk", Build.VERSION.SDK_INT) }
        var stage = "cipher_encrypt"
        var passed = false
        try {
            val plain = "synthetic-round-trip".toByteArray()
            val aad = "synthetic-associated-data".toByteArray()
            val encrypted = AndroidKeystoreCipher(alias).encrypt(plain, aad)
            val key = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.getKey(alias, null)
            val keyInfo = SecretKeyFactory.getInstance("AES", "AndroidKeyStore").getKeySpec(key as javax.crypto.SecretKey, KeyInfo::class.java) as KeyInfo
            results.putInt("synthetic_key_purposes", keyInfo.purposes)
            stage = "secure_storage_preflight"
            AndroidKeystoreCipher(alias).verifyAvailable()
            stage = "cipher_decrypt_reconstructed"
            check(AndroidKeystoreCipher(alias).decrypt(encrypted, aad).contentEquals(plain))
            val profileId = "synthetic-profile"
            val credential = CredentialSet(
                profileId, "synthetic-client", "https://example.invalid", "synthetic-subject",
                setOf("openid", "profile"), 10_000L, "synthetic-id-token", "synthetic-access-token",
                "synthetic-refresh-token", "synthetic-host",
            )
            val files = AtomicFileStoreImpl()
            val store = EncryptedSecretStore(directory, AndroidKeystoreCipher(alias), files)
            stage = "credential_replace"
            store.replace(profileId, credential)
            stage = "credential_readback"
            check(store.read(profileId) == credential)
            stage = "credential_readback_reconstructed"
            check(EncryptedSecretStore(directory, AndroidKeystoreCipher(alias), files).read(profileId) == credential)
            stage = "index_roundtrip"
            val index = File(directory, "synthetic-active-profile-id")
            files.write(index, profileId.toByteArray(Charsets.US_ASCII))
            check(files.read(index)?.contentEquals(profileId.toByteArray(Charsets.US_ASCII)) == true)
            results.putString("storage_test", "PASS")
            passed = true
        } catch (error: Throwable) {
            results.putString("storage_test", "FAIL")
            results.putString("failed_stage", stage)
            results.putString("failure_classes", generateSequence(error) { it.cause }.take(6).joinToString(",") { it.javaClass.simpleName })
            // This runner only handles synthetic fixtures; these messages cannot contain OAuth material.
            results.putString("synthetic_failure_details", generateSequence(error) { it.cause }.take(6).joinToString(" | ") { it.message.orEmpty() })
            results.putString("app_frames", generateSequence(error) { it.cause }.take(6).flatMap { it.stackTrace.asSequence() }
                .filter { it.className.startsWith("vn.dfscanskin.") }.take(12)
                .joinToString(",") { "${it.className}.${it.methodName}:${it.lineNumber}" })
        } finally {
            runCatching {
                directory.listFiles()?.forEach { check(it.delete()) }
                if (directory.exists()) check(directory.delete())
                KeyStore.getInstance("AndroidKeyStore").apply { load(null); deleteEntry(alias) }
            }.onFailure {
                passed = false
                results.putString("storage_test", "FAIL")
                results.putString("cleanup_failure_class", it.javaClass.simpleName)
            }
        }
        finish(if (passed) Activity.RESULT_OK else Activity.RESULT_CANCELED, results)
    }

    /** Reads only the bounded, pre-redacted catalog snapshot; never opens credential records. */
    private fun reportCatalogDiagnostic() {
        val results = Bundle()
        try {
            val snapshot = ModelCatalogDiagnosticStore(
                File(targetContext.noBackupFilesDir, "model-catalog-diagnostic.json"), AtomicFileStoreImpl(),
            ).read()
            check(snapshot != null)
            results.putString("catalog_diagnostic", buildJsonObject {
                put("schemaVersion", snapshot.schemaVersion)
                put("capturedAtUtc", snapshot.capturedAtUtc)
                put("models", JsonArray(snapshot.models.map { model -> buildJsonObject {
                    put("slug", model.slug)
                    put("displayName", model.displayName)
                } }))
            }.toString())
            finish(Activity.RESULT_OK, results)
        } catch (error: Exception) {
            results.putString("catalog_diagnostic_failure", error.javaClass.simpleName)
            finish(Activity.RESULT_CANCELED, results)
        }
    }
}
