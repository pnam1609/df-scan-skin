package vn.dfscanskin.app.platform.auth

import android.content.Context
import android.content.Intent
import android.net.Uri
import vn.dfscanskin.app.data.auth.PendingRegistrationStore
import vn.dfscanskin.app.data.auth.SystemBrowser
import vn.dfscanskin.app.data.auth.StableHostIdStore
import java.io.File
import java.net.URI
import java.util.UUID

class AndroidSystemBrowser(private val context: Context) : SystemBrowser {
    override fun open(uri: URI) {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(uri.toASCIIString()))
        if (context !is android.app.Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
    }
}

/** Host ID is an opaque, stable installation identifier and contains no account data or secret. */
class AndroidStableHostIdStore(context: Context) : StableHostIdStore {
    private val file = File(context.applicationContext.noBackupFilesDir, "siwc-host-id")

    @Synchronized
    override fun getOrCreate(): String {
        if (file.exists()) {
            return file.readText(Charsets.US_ASCII).takeIf { HOST_ID.matches(it) }
                ?: throw IllegalStateException("Host identity could not be read")
        }
        val created = "urn:uuid:${UUID.randomUUID()}"
        val atomicFile = android.util.AtomicFile(file)
        val output = try { atomicFile.startWrite() } catch (_: Exception) {
            throw IllegalStateException("Host identity could not be saved")
        }
        try {
            output.write(created.toByteArray(Charsets.US_ASCII))
            atomicFile.finishWrite(output)
        } catch (_: Exception) {
            atomicFile.failWrite(output)
            throw IllegalStateException("Host identity could not be saved")
        }
        return created
    }

    private companion object { val HOST_ID = Regex("urn:uuid:[0-9a-fA-F-]{36}") }
}

/** Stores only an issued public client ID so an interrupted first code exchange can resume safely. */
class AndroidPendingRegistrationStore(context: Context) : PendingRegistrationStore {
    private val file = File(context.applicationContext.noBackupFilesDir, "siwc-pending-client-id")
    private val atomicFile = android.util.AtomicFile(file)

    @Synchronized
    override fun get(): String? {
        if (!file.exists()) return null
        return file.readText(Charsets.US_ASCII).takeIf { it.isNotBlank() && it != DYNAMIC_CLIENT_ID && it.length <= MAX_CLIENT_ID_LENGTH }
            ?: throw IllegalStateException("Pending registration could not be read")
    }

    @Synchronized
    override fun save(issuedClientId: String) {
        require(issuedClientId.isNotBlank() && issuedClientId != DYNAMIC_CLIENT_ID && issuedClientId.length <= MAX_CLIENT_ID_LENGTH)
        val output = try { atomicFile.startWrite() } catch (_: Exception) {
            throw IllegalStateException("Pending registration could not be saved")
        }
        try {
            output.write(issuedClientId.toByteArray(Charsets.US_ASCII))
            atomicFile.finishWrite(output)
        } catch (_: Exception) {
            atomicFile.failWrite(output)
            throw IllegalStateException("Pending registration could not be saved")
        }
    }

    @Synchronized
    override fun clear() { atomicFile.delete() }

    private companion object {
        const val DYNAMIC_CLIENT_ID = "dynamic_agent_client"
        const val MAX_CLIENT_ID_LENGTH = 1_024
    }
}

