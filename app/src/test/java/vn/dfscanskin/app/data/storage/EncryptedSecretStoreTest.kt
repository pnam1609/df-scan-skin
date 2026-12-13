package vn.dfscanskin.app.data.storage

import java.io.File
import java.nio.file.Files
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EncryptedSecretStoreTest {
    @Test
    fun completeCredentialSetSurvivesStoreRecreationWithoutPlaintextOnDisk() = withTempDirectory { root ->
        val key = testKey()
        val credentials = credentials()
        EncryptedSecretStore(root, JvmAesGcm(key)).replace(credentials.profileId, credentials)

        val record = root.listFiles()!!.single().readBytes()
        val persisted = EncryptedSecretStore(root, JvmAesGcm(key)).read(credentials.profileId)

        assertEquals(credentials, persisted)
        assertFalse(String(record).contains(requireNotNull(credentials.accessToken)))
        assertFalse(String(record).contains(requireNotNull(credentials.refreshToken)))
    }

    @Test
    fun identityOnlyProfileRoundTripsMissingTokensAndExpiryAsNull() = withTempDirectory { root ->
        val key = testKey()
        val identityOnly = credentials().copy(
            grantedScopes = setOf("openid", "profile"),
            expiresAtEpochSeconds = null,
            accessToken = null,
            refreshToken = null,
        )
        EncryptedSecretStore(root, JvmAesGcm(key)).replace(identityOnly.profileId, identityOnly)

        val stored = EncryptedSecretStore(root, JvmAesGcm(key)).read(identityOnly.profileId)

        assertEquals(identityOnly, stored)
        assertNull(stored?.expiresAtEpochSeconds)
        assertNull(stored?.accessToken)
        assertNull(stored?.refreshToken)
    }

    @Test
    fun authenticatedProfileBindingRejectsRecordCopiedToDifferentIdentity() = withTempDirectory { root ->
        val key = testKey()
        val first = credentials()
        EncryptedSecretStore(root, JvmAesGcm(key)).replace(first.profileId, first)
        val store = EncryptedSecretStore(root, JvmAesGcm(key))

        val original = root.listFiles()!!.single()
        original.copyTo(File(root, fileNameFor("another-profile")))
        org.junit.Assert.assertThrows(IllegalStateException::class.java) { store.read("another-profile") }
    }

    @Test
    fun replacementFailureKeepsPreviousWholeCredentialSet() = withTempDirectory { root ->
        val key = testKey()
        val first = credentials()
        EncryptedSecretStore(root, JvmAesGcm(key)).replace(first.profileId, first)
        val failing = EncryptedSecretStore(root, JvmAesGcm(key), FailFirstWrite())

        runCatching { failing.replace(first.profileId, first.copy(accessToken = "new-access", refreshToken = "new-refresh")) }

        assertEquals(first, EncryptedSecretStore(root, JvmAesGcm(key)).read(first.profileId))
    }

    @Test
    fun credentialDiagnosticStringRedactsEveryToken() {
        val value = credentials()
        val text = value.toString()

        assertFalse(text.contains(value.idToken))
        value.accessToken?.let { assertFalse(text.contains(it)) }
        value.refreshToken?.let { assertFalse(text.contains(it)) }
        assertTrue(text.contains("accessToken=<redacted>"))
    }

    @Test
    fun corruptOrUnavailableSecretIsNotReportedAsAnAbsentProfile() = withTempDirectory { root ->
        val credentials = credentials()
        EncryptedSecretStore(root, JvmAesGcm(testKey())).replace(credentials.profileId, credentials)

        org.junit.Assert.assertThrows(IllegalStateException::class.java) {
            EncryptedSecretStore(root, JvmAesGcm(testKey())).read(credentials.profileId)
        }
    }

    @Test
    fun perProfileLockSerializesRefreshWorkAndAllowsOtherProfiles() {
        val firstLock = InMemoryProfileRefreshLock()
        val secondLock = InMemoryProfileRefreshLock()
        val inside = CountDownLatch(1)
        val release = CountDownLatch(1)
        val activeForProfile = java.util.concurrent.atomic.AtomicInteger()
        val maximumForProfile = java.util.concurrent.atomic.AtomicInteger()
        val executor = Executors.newFixedThreadPool(3)
        try {
            val first = executor.submit {
                firstLock.withProfileLock("p1") {
                    val active = activeForProfile.incrementAndGet()
                    maximumForProfile.updateAndGet { previous -> maxOf(previous, active) }
                    inside.countDown()
                    try { release.await() } finally { activeForProfile.decrementAndGet() }
                }
            }
            assertTrue(inside.await(2, TimeUnit.SECONDS))
            val same = executor.submit(Callable {
                secondLock.withProfileLock("p1") {
                    val active = activeForProfile.incrementAndGet()
                    maximumForProfile.updateAndGet { previous -> maxOf(previous, active) }
                    try { "serialized" } finally { activeForProfile.decrementAndGet() }
                }
            })
            val other = executor.submit(Callable { secondLock.withProfileLock("p2") { "independent" } })

            assertEquals("independent", other.get(2, TimeUnit.SECONDS))
            assertFalse(same.isDone)
            release.countDown()
            first.get(2, TimeUnit.SECONDS)
            assertEquals("serialized", same.get(2, TimeUnit.SECONDS))
            assertEquals(1, maximumForProfile.get())
        } finally {
            release.countDown()
            executor.shutdownNow()
        }
    }

    private fun credentials() = CredentialSet(
        profileId = "issuer|subject|client", issuedClientId = "issued-client", issuer = "https://issuer.example",
        subject = "subject-opaque", grantedScopes = setOf("openid", "offline_access"), expiresAtEpochSeconds = 123456L,
        idToken = "id-token-secret", accessToken = "access-token-secret", refreshToken = "refresh-token-secret", stableHostId = "host-id",
    )

    private fun testKey(): SecretKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()

    private fun fileNameFor(profileId: String) = java.security.MessageDigest.getInstance("SHA-256")
        .digest(profileId.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) } + ".secret"

    private fun withTempDirectory(block: (File) -> Unit) {
        val root = Files.createTempDirectory("dfscan-secrets-test-").toFile()
        try { block(root) } finally { root.deleteRecursively() }
    }

    private class JvmAesGcm(private val key: SecretKey) : AuthenticatedCipher {
        override fun encrypt(plainText: ByteArray, associatedData: ByteArray): ByteArray {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, key)
            cipher.updateAAD(associatedData)
            return cipher.iv + cipher.doFinal(plainText)
        }

        override fun decrypt(cipherText: ByteArray, associatedData: ByteArray): ByteArray {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, cipherText.copyOfRange(0, 12)))
            cipher.updateAAD(associatedData)
            return cipher.doFinal(cipherText, 12, cipherText.size - 12)
        }
    }

    private class FailFirstWrite : AtomicFileStore by AtomicFileStoreImpl() {
        override fun write(file: File, bytes: ByteArray) = error("simulated atomic replacement failure")
    }
}
