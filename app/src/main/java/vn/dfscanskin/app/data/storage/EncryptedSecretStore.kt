package vn.dfscanskin.app.data.storage

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.nio.charset.StandardCharsets
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.locks.ReentrantLock

interface AuthenticatedCipher {
    fun encrypt(plainText: ByteArray, associatedData: ByteArray): ByteArray
    fun decrypt(cipherText: ByteArray, associatedData: ByteArray): ByteArray
}

/** Stores each complete profile credential set as a single authenticated encrypted record. */
class EncryptedSecretStore(
    private val directory: File,
    private val cipher: AuthenticatedCipher,
    private val files: AtomicFileStore = AtomicFileStoreImpl(),
) : SecretStore {
    init {
        directory.mkdirs()
    }

    override fun replace(profileId: String, credentials: CredentialSet) = withProfileLock(profileId) {
        require(profileId.isNotBlank() && credentials.profileId == profileId) { "Credential profile mismatch" }
        files.write(fileFor(profileId), cipher.encrypt(encode(credentials), profileId.toByteArray(StandardCharsets.UTF_8)))
    }

    override fun read(profileId: String): CredentialSet? = withProfileLock(profileId) {
        val encrypted = files.read(fileFor(profileId)) ?: return@withProfileLock null
        try {
            decode(cipher.decrypt(encrypted, profileId.toByteArray(StandardCharsets.UTF_8)))
                .takeIf { it.profileId == profileId }
                ?: throw IllegalStateException("Credential record is unavailable or invalid")
        } catch (error: Exception) {
            throw IllegalStateException("Credential record is unavailable or invalid", error)
        }
    }

    override fun delete(profileId: String) = withProfileLock(profileId) { files.delete(fileFor(profileId)) }

    private fun fileFor(profileId: String): File {
        val name = java.security.MessageDigest.getInstance("SHA-256")
            .digest(profileId.toByteArray(StandardCharsets.UTF_8)).joinToString("") { "%02x".format(it) }
        return File(directory, "$name.secret")
    }

    private fun encode(value: CredentialSet): ByteArray = ByteArrayOutputStream().use { bytes ->
        DataOutputStream(bytes).use { output ->
            output.writeInt(FORMAT_VERSION)
            output.writeUTF(value.profileId)
            output.writeUTF(value.issuedClientId)
            output.writeUTF(value.issuer)
            output.writeUTF(value.subject)
            output.writeInt(value.grantedScopes.size)
            value.grantedScopes.sorted().forEach(output::writeUTF)
            output.writeBoolean(value.expiresAtEpochSeconds != null)
            value.expiresAtEpochSeconds?.let(output::writeLong)
            output.writeUTF(value.idToken)
            output.writeBoolean(value.accessToken != null)
            value.accessToken?.let(output::writeUTF)
            output.writeBoolean(value.refreshToken != null)
            value.refreshToken?.let(output::writeUTF)
            output.writeUTF(value.stableHostId)
        }
        bytes.toByteArray()
    }

    private fun decode(bytes: ByteArray): CredentialSet = DataInputStream(ByteArrayInputStream(bytes)).use { input ->
        require(input.readInt() == FORMAT_VERSION) { "Unsupported credential format" }
        val profileId = input.readUTF()
        val issuedClientId = input.readUTF()
        val issuer = input.readUTF()
        val subject = input.readUTF()
        val count = input.readInt().also { require(it in 0..MAX_SCOPES) }
        val scopes = buildSet { repeat(count) { add(input.readUTF()) } }
        val expiresAtEpochSeconds = input.readBoolean().let { if (it) input.readLong() else null }
        val idToken = input.readUTF()
        val accessToken = input.readBoolean().let { if (it) input.readUTF() else null }
        val refreshToken = input.readBoolean().let { if (it) input.readUTF() else null }
        val result = CredentialSet(
            profileId, issuedClientId, issuer, subject, scopes, expiresAtEpochSeconds, idToken, accessToken,
            refreshToken, input.readUTF(),
        )
        require(input.available() == 0) { "Unexpected credential data" }
        result
    }

    private fun <T> withProfileLock(profileId: String, action: () -> T): T =
        ProfileRefreshLocks.withProfileLock(profileId, action)

    private companion object {
        const val FORMAT_VERSION = 2
        const val MAX_SCOPES = 256
    }
}

/** Process-local serialization primitive; network refresh remains the caller's responsibility. */
class InMemoryProfileRefreshLock : ProfileRefreshLock {
    override fun <T> withProfileLock(profileId: String, action: () -> T): T =
        ProfileRefreshLocks.withProfileLock(profileId, action)
}

private object ProfileRefreshLocks {
    private val locks = ConcurrentHashMap<String, ReentrantLock>()
    fun <T> withProfileLock(profileId: String, action: () -> T): T =
        locks.computeIfAbsent(profileId) { ReentrantLock() }.run { lock(); try { action() } finally { unlock() } }
}
