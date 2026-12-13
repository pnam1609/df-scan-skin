package vn.dfscanskin.app.data.storage

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import java.time.Instant
import java.util.Base64
import java.util.Properties
import java.util.concurrent.ConcurrentHashMap

/** Stores originals under app-owned names and publishes COMPLETE only after image commit. */
class FileCaptureRepository(
    private val manifestDirectory: File,
    private val imageDirectory: File,
    private val files: AtomicFileStore = AtomicFileStoreImpl(),
) : CaptureRepository, ByteBoundedCaptureRetention {
    private val monitor = MONITORS.computeIfAbsent("${manifestDirectory.absolutePath}|${imageDirectory.absolutePath}") { Any() }

    init {
        manifestDirectory.mkdirs()
        imageDirectory.mkdirs()
    }

    override fun save(image: ByteArray, manifest: CaptureManifest): CaptureManifest = synchronized(monitor) {
        require(isOwnedId(manifest.captureId)) { "Capture ID must be a UUID" }
        require(image.isNotEmpty()) { "Image is empty" }
        require(isValidUtc(manifest.capturedAtUtc)) { "Capture time must be an ISO UTC instant" }
        require(files.read(manifestFile(manifest.captureId)) == null) { "Capture already exists" }
        val imageName = "${manifest.captureId}.image"
        val pending = manifest.copy(
            imageFileName = imageName,
            imageSha256 = sha256(image),
            imageSizeBytes = image.size.toLong(),
            processingState = ProcessingState.PENDING,
        )
        files.write(manifestFile(pending.captureId), encode(pending))
        files.write(imageFile(imageName), image)
        val complete = pending.copy(processingState = ProcessingState.COMPLETE)
        files.write(manifestFile(complete.captureId), encode(complete))
        complete
    }

    override fun get(captureId: String): CaptureManifest? = synchronized(monitor) {
        val manifest = getLocked(captureId) ?: return@synchronized null
        manifest.takeIf { it.schemaVersion <= CaptureManifest.CURRENT_SCHEMA_VERSION && it.processingState == ProcessingState.COMPLETE && readVerifiedImage(it) != null }
    }

    override fun readImage(captureId: String): ByteArray? = synchronized(monitor) {
        val manifest = getLocked(captureId) ?: return@synchronized null
        readVerifiedImage(manifest)
    }

    override fun delete(captureId: String) = synchronized(monitor) {
        val manifest = getLocked(captureId)?.takeIf { it.schemaVersion <= CaptureManifest.CURRENT_SCHEMA_VERSION } ?: return@synchronized
        val deleting = manifest.copy(processingState = ProcessingState.DELETING)
        files.write(manifestFile(captureId), encode(deleting))
        if (isOwnedImageName(deleting, deleting.imageFileName)) files.delete(imageFile(deleting.imageFileName))
        files.delete(manifestFile(captureId))
    }

    override fun recover(): RecoveryReport = synchronized(monitor) {
        val removed = mutableListOf<String>()
        val referencedImages = mutableSetOf<String>()
        files.files(manifestDirectory).filter { it.name.endsWith(MANIFEST_SUFFIX) }.forEach { file ->
            val id = file.name.removeSuffix(MANIFEST_SUFFIX)
            if (readSchemaVersion(file) > CaptureManifest.CURRENT_SCHEMA_VERSION && isOwnedId(id)) {
                val futureImageName = "$id$IMAGE_SUFFIX"
                if (files.read(imageFile(futureImageName)) != null) referencedImages += futureImageName
                return@forEach
            }
            if (!isOwnedId(id)) return@forEach
            val manifest = readManifest(file)
            if (manifest == null) {
                val possibleImage = "$id$IMAGE_SUFFIX"
                if (files.read(imageFile(possibleImage)) != null) referencedImages += possibleImage
                return@forEach
            }
            if (manifest.processingState != ProcessingState.COMPLETE || !isOwnedImageName(manifest, manifest.imageFileName) || !isValidUtc(manifest.capturedAtUtc)) {
                if (isOwnedImageName(manifest, manifest.imageFileName)) files.delete(imageFile(manifest.imageFileName))
                files.delete(file)
                removed += id
            } else {
                val image = files.read(imageFile(manifest.imageFileName))
                if (image == null || image.size.toLong() != manifest.imageSizeBytes || sha256(image) != manifest.imageSha256) {
                    files.delete(imageFile(manifest.imageFileName))
                    files.delete(file)
                    removed += id
                } else referencedImages += manifest.imageFileName
            }
        }
        val orphaned = files.files(imageDirectory)
            .filter { isOwnedImageName(it.name) && it.name !in referencedImages }
            .onEach(files::delete)
            .map(File::getName)
        val temporaryFiles = (files.files(manifestDirectory) + files.files(imageDirectory))
            .filter { isOwnedTemporaryName(it.name) }
            .onEach(files::delete)
            .map(File::getName)
        RecoveryReport(removed, orphaned, temporaryFiles)
    }

    override fun enforceRetention(maxOwnedImages: Int, activeEvidenceIds: Set<String>): List<String> = synchronized(monitor) {
        require(maxOwnedImages >= 0)
        val complete = files.files(manifestDirectory).mapNotNull(::readManifest)
            .filter { it.schemaVersion <= CaptureManifest.CURRENT_SCHEMA_VERSION && it.processingState == ProcessingState.COMPLETE && isOwnedImageName(it, it.imageFileName) && isValidUtc(it.capturedAtUtc) }
            .sortedByDescending { Instant.parse(it.capturedAtUtc) }
        complete.drop(maxOwnedImages).filterNot { it.captureId in activeEvidenceIds }.map { manifest ->
            delete(manifest.captureId)
            manifest.captureId
        }
    }

    override fun enforceOwnedImageByteLimit(maxOwnedImageBytes: Long, activeEvidenceIds: Set<String>): ByteRetentionResult = synchronized(monitor) {
        require(maxOwnedImageBytes >= 0) { "Byte limit cannot be negative" }
        val ownedImages = files.files(imageDirectory)
            .filter { isOwnedImageName(it.name) }
            .associateBy(File::getName)
        val bytesBefore = ownedImages.values.fold(0L) { total, file -> saturatingAdd(total, file.length()) }
        val protected = mutableMapOf<String, MutableSet<ByteRetentionBlocker>>()
        val registeredIds = mutableSetOf<String>()
        val imageReferences = mutableSetOf<String>()
        var unresolvedManifestReferences = false

        fun protect(captureId: String, reason: ByteRetentionBlocker) {
            protected.getOrPut(captureId) { mutableSetOf() }.add(reason)
        }

        files.files(manifestDirectory).filter { it.name.endsWith(MANIFEST_SUFFIX) }.forEach { file ->
            val captureId = file.name.removeSuffix(MANIFEST_SUFFIX)
            if (!isOwnedId(captureId)) {
                unresolvedManifestReferences = true
                possibleOwnedImageReference(file)?.let { imageReferences += it }
                return@forEach
            }
            registeredIds += captureId
            val version = readSchemaVersion(file)
            if (version > CaptureManifest.CURRENT_SCHEMA_VERSION) {
                unresolvedManifestReferences = true
                protect(captureId, ByteRetentionBlocker.FUTURE_SCHEMA)
                imageReferences += "$captureId$IMAGE_SUFFIX"
                possibleOwnedImageReference(file)?.let {
                    imageReferences += it
                    protect(it.removeSuffix(IMAGE_SUFFIX), ByteRetentionBlocker.REFERENCED_BY_UNRESOLVED_MANIFEST)
                }
                return@forEach
            }

            val manifest = readManifest(file)
            if (manifest == null) {
                unresolvedManifestReferences = true
                protect(captureId, ByteRetentionBlocker.UNREADABLE_OR_MISMATCHED_MANIFEST)
                imageReferences += "$captureId$IMAGE_SUFFIX"
                possibleOwnedImageReference(file)?.let {
                    imageReferences += it
                    protect(it.removeSuffix(IMAGE_SUFFIX), ByteRetentionBlocker.REFERENCED_BY_UNRESOLVED_MANIFEST)
                }
                return@forEach
            }

            if (!isOwnedImageName(manifest, manifest.imageFileName)) {
                unresolvedManifestReferences = true
                protect(captureId, ByteRetentionBlocker.UNREADABLE_OR_MISMATCHED_MANIFEST)
                imageReferences += "$captureId$IMAGE_SUFFIX"
                if (isOwnedImageName(manifest.imageFileName)) {
                    imageReferences += manifest.imageFileName
                    protect(manifest.imageFileName.removeSuffix(IMAGE_SUFFIX), ByteRetentionBlocker.REFERENCED_BY_UNRESOLVED_MANIFEST)
                }
                return@forEach
            }
            imageReferences += manifest.imageFileName
            when {
                manifest.processingState != ProcessingState.COMPLETE -> protect(captureId, ByteRetentionBlocker.INCOMPLETE_CAPTURE)
                !isValidUtc(manifest.capturedAtUtc) -> protect(captureId, ByteRetentionBlocker.UNREADABLE_OR_MISMATCHED_MANIFEST)
                captureId in activeEvidenceIds -> protect(captureId, ByteRetentionBlocker.ACTIVE_EVIDENCE)
                else -> {
                    val image = files.read(imageFile(manifest.imageFileName))
                    if (image == null || image.size.toLong() != manifest.imageSizeBytes || sha256(image) != manifest.imageSha256) {
                        protect(captureId, ByteRetentionBlocker.IMAGE_INTEGRITY_FAILURE)
                    }
                }
            }
        }

        val candidates = mutableListOf<ByteRetentionCandidate>()
        ownedImages.forEach { (imageName, image) ->
            val captureId = imageName.removeSuffix(IMAGE_SUFFIX)
            if (captureId in registeredIds) {
                val manifest = readManifest(manifestFile(captureId))
                if (manifest?.processingState == ProcessingState.COMPLETE &&
                    manifest.schemaVersion <= CaptureManifest.CURRENT_SCHEMA_VERSION &&
                    manifest.imageFileName == imageName && isValidUtc(manifest.capturedAtUtc) &&
                    protected[captureId].isNullOrEmpty()
                ) {
                    candidates += ByteRetentionCandidate(captureId, imageName, image.length(), Instant.parse(manifest.capturedAtUtc))
                }
            } else if (captureId in activeEvidenceIds) {
                protect(captureId, ByteRetentionBlocker.ACTIVE_EVIDENCE)
            } else if (unresolvedManifestReferences || imageName in imageReferences) {
                protect(captureId, ByteRetentionBlocker.REFERENCED_BY_UNRESOLVED_MANIFEST)
            } else {
                candidates += ByteRetentionCandidate(null, imageName, image.length(), null)
            }
        }

        val removedCaptureIds = mutableListOf<String>()
        val removedOrphanImageNames = mutableListOf<String>()
        var bytesAfter = bytesBefore
        candidates.sortedWith(compareBy<ByteRetentionCandidate> { it.capturedAt ?: Instant.MIN }.thenBy { it.imageName }).forEach { candidate ->
            if (bytesAfter <= maxOwnedImageBytes) return@forEach
            runCatching {
                if (candidate.captureId == null) {
                    files.delete(imageFile(candidate.imageName))
                } else {
                    delete(candidate.captureId)
                }
            }
            val imageStillExists = imageFile(candidate.imageName).exists()
            if (!imageStillExists) {
                if (candidate.captureId == null) {
                    removedOrphanImageNames += candidate.imageName
                } else if (!manifestFile(candidate.captureId).exists()) {
                    removedCaptureIds += candidate.captureId
                }
            } else {
                protect(candidate.captureId ?: candidate.imageName.removeSuffix(IMAGE_SUFFIX), ByteRetentionBlocker.CLEANUP_FAILED)
            }
            bytesAfter = files.files(imageDirectory)
                .filter { isOwnedImageName(it.name) }
                .fold(0L) { total, file -> saturatingAdd(total, file.length()) }
        }

        val immutableProtected = protected.mapValues { it.value.toSet() }
        ByteRetentionResult(
            maxOwnedImageBytes, bytesBefore, bytesAfter, removedCaptureIds, removedOrphanImageNames,
            immutableProtected,
            if (bytesAfter <= maxOwnedImageBytes) ByteRetentionStatus.WITHIN_LIMIT else ByteRetentionStatus.LIMIT_UNMET_PROTECTED_DATA,
        )
    }

    override fun exportManifest(captureId: String): RedactedCaptureManifest? = synchronized(monitor) {
        val item = getLocked(captureId)?.takeIf { it.schemaVersion <= CaptureManifest.CURRENT_SCHEMA_VERSION && it.processingState == ProcessingState.COMPLETE && readVerifiedImage(it) != null } ?: return@synchronized null
        RedactedCaptureManifest(
            item.schemaVersion, item.captureId, item.runId, item.watchItemId,
            item.capturedAtUtc, item.capturedElapsedMs, item.bootSessionId, item.width, item.height,
            item.orientationDegrees, item.pageId, item.viewportId, item.sequence, item.pairedCaptureId,
        )
    }

    private fun getLocked(captureId: String): CaptureManifest? {
        if (!isOwnedId(captureId)) return null
        return readManifest(manifestFile(captureId))
    }

    private fun readVerifiedImage(manifest: CaptureManifest): ByteArray? {
        if (manifest.processingState != ProcessingState.COMPLETE || !isOwnedImageName(manifest, manifest.imageFileName)) return null
        val bytes = files.read(imageFile(manifest.imageFileName)) ?: return null
        return bytes.takeIf { it.size.toLong() == manifest.imageSizeBytes && sha256(it) == manifest.imageSha256 }
    }

    private fun readSchemaVersion(file: File): Int = runCatching {
        val properties = Properties().apply { load(ByteArrayInputStream(requireNotNull(files.read(file)))) }
        properties.getProperty("schemaVersion")?.toInt() ?: 1
    }.getOrDefault(1)

    private fun possibleOwnedImageReference(file: File): String? = runCatching {
        val properties = Properties().apply { load(ByteArrayInputStream(requireNotNull(files.read(file)))) }
        val rawReference = properties.getProperty("imageFileName") ?: return@runCatching null
        val reference = runCatching { decodeValue(rawReference) }.getOrDefault(rawReference)
        reference.takeIf(::isOwnedImageName)
    }.getOrNull()

    private fun readManifest(file: File): CaptureManifest? {
        val id = file.name.removeSuffix(MANIFEST_SUFFIX)
        if (!isOwnedId(id)) return null
        return files.read(file)?.let(::decode)?.takeIf { it.captureId == id }
    }

    private fun manifestFile(id: String) = File(manifestDirectory, "$id$MANIFEST_SUFFIX")
    private fun imageFile(name: String) = File(imageDirectory, name)

    private fun isOwnedImageName(manifest: CaptureManifest, name: String) =
        isOwnedId(manifest.captureId) && name == "${manifest.captureId}$IMAGE_SUFFIX"

    private fun isOwnedImageName(name: String) = name.endsWith(IMAGE_SUFFIX) && isOwnedId(name.removeSuffix(IMAGE_SUFFIX))
    private fun isOwnedTemporaryName(name: String) = OWNED_TEMPORARY_REGEX.matches(name)
    private fun isValidUtc(value: String) = value.endsWith("Z") && runCatching { Instant.parse(value) }.isSuccess

    private fun encode(item: CaptureManifest): ByteArray {
        val properties = Properties().apply {
            setProperty("schemaVersion", item.schemaVersion.toString())
            setProperty("captureId", encodeValue(item.captureId))
            setProperty("runId", encodeNullable(item.runId))
            setProperty("watchItemId", encodeNullable(item.watchItemId))
            setProperty("source", encodeValue(item.source))
            setProperty("imageFileName", encodeValue(item.imageFileName))
            setProperty("imageSha256", encodeValue(item.imageSha256))
            setProperty("imageSizeBytes", encodeValue(item.imageSizeBytes.toString()))
            setProperty("capturedAtUtc", encodeValue(item.capturedAtUtc))
            setProperty("capturedElapsedMs", item.capturedElapsedMs?.toString().orEmpty())
            setProperty("bootSessionId", encodeNullable(item.bootSessionId))
            setProperty("width", item.width?.toString().orEmpty())
            setProperty("height", item.height?.toString().orEmpty())
            setProperty("orientationDegrees", item.orientationDegrees?.toString().orEmpty())
            setProperty("pageId", encodeNullable(item.pageId))
            setProperty("viewportId", encodeNullable(item.viewportId))
            setProperty("sequence", item.sequence?.toString().orEmpty())
            setProperty("pairedCaptureId", encodeNullable(item.pairedCaptureId))
            setProperty("sourceUriForDisplay", encodeNullable(item.sourceUriForDisplay))
            setProperty("processingState", encodeValue(item.processingState.name))
            item.metadata.forEach { (key, value) -> setProperty("metadata.${encodeValue(key)}", encodeValue(value)) }
        }
        return ByteArrayOutputStream().use { output -> properties.store(output, null); output.toByteArray() }
    }

    private fun decode(bytes: ByteArray): CaptureManifest? = runCatching {
        val properties = Properties().apply { load(ByteArrayInputStream(bytes)) }
        fun string(key: String) = decodeValue(requireNotNull(properties.getProperty(key)))
        fun nullable(key: String) = decodeNullable(requireNotNull(properties.getProperty(key)))
        val state = ProcessingState.valueOf(string("processingState"))
        val known = setOf("schemaVersion", "captureId", "runId", "watchItemId", "source", "imageFileName", "imageSha256", "imageSizeBytes", "capturedAtUtc", "capturedElapsedMs", "bootSessionId", "width", "height", "orientationDegrees", "pageId", "viewportId", "sequence", "pairedCaptureId", "sourceUriForDisplay", "processingState")
        val metadata = properties.stringPropertyNames().filter { it.startsWith("metadata.") }.associate { decodeValue(it.removePrefix("metadata.")) to decodeValue(properties.getProperty(it)) }
        val unknown = properties.stringPropertyNames().filterNot { it in known || it.startsWith("metadata.") }.associate { it to properties.getProperty(it) }
        CaptureManifest(
            schemaVersion = properties.getProperty("schemaVersion")?.toInt() ?: 1,
            captureId = string("captureId"), runId = nullable("runId"), watchItemId = nullable("watchItemId"),
            source = string("source"), imageFileName = string("imageFileName"), imageSha256 = string("imageSha256"),
            imageSizeBytes = string("imageSizeBytes").toLong(), capturedAtUtc = string("capturedAtUtc"),
            capturedElapsedMs = properties.getProperty("capturedElapsedMs")?.takeIf(String::isNotEmpty)?.toLong(),
            bootSessionId = nullable("bootSessionId"), width = properties.getProperty("width")?.takeIf(String::isNotEmpty)?.toInt(),
            height = properties.getProperty("height")?.takeIf(String::isNotEmpty)?.toInt(),
            orientationDegrees = properties.getProperty("orientationDegrees")?.takeIf(String::isNotEmpty)?.toInt(),
            pageId = properties.getProperty("pageId")?.let(::decodeNullable),
            viewportId = nullable("viewportId"), sequence = properties.getProperty("sequence")?.takeIf(String::isNotEmpty)?.toInt(),
            pairedCaptureId = nullable("pairedCaptureId"), sourceUriForDisplay = nullable("sourceUriForDisplay"),
            metadata = metadata + unknown, processingState = state,
        )
    }.getOrNull()

    private fun encodeValue(value: String) = Base64.getUrlEncoder().withoutPadding().encodeToString(value.toByteArray(Charsets.UTF_8))
    private fun decodeValue(value: String) = String(Base64.getUrlDecoder().decode(value), Charsets.UTF_8)
    private fun encodeNullable(value: String?) = value?.let { "v:${encodeValue(it)}" } ?: "null"
    private fun decodeNullable(value: String) = if (value == "null") null else decodeValue(value.removePrefix("v:"))
    private fun isOwnedId(id: String) = UUID_REGEX.matches(id)
    private fun sha256(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
    private fun saturatingAdd(left: Long, right: Long) = if (Long.MAX_VALUE - left < right) Long.MAX_VALUE else left + right

    private data class ByteRetentionCandidate(
        val captureId: String?,
        val imageName: String,
        val byteCount: Long,
        val capturedAt: Instant?,
    )

    private companion object {
        const val MANIFEST_SUFFIX = ".manifest"
        const val IMAGE_SUFFIX = ".image"
        val UUID_REGEX = Regex("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[1-8][0-9a-fA-F]{3}-[89abAB][0-9a-fA-F]{3}-[0-9a-fA-F]{12}")
        val OWNED_TEMPORARY_REGEX = Regex("\\.[0-9a-fA-F-]{36}\\.(manifest|image)\\.[0-9a-fA-F-]{36}\\.tmp")
        val MONITORS = ConcurrentHashMap<String, Any>()
    }
}
