package vn.dfscanskin.app.platform.capture

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.Point
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Surface
import android.os.IBinder
import android.os.SystemClock
import android.provider.Settings
import vn.dfscanskin.app.MainActivity
import vn.dfscanskin.app.data.storage.CaptureManifest
import vn.dfscanskin.app.data.storage.CaptureRepository
import vn.dfscanskin.app.data.storage.FileCaptureRepository
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.time.Instant
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

internal enum class ProjectionStatus(val label: String) {
    NEEDS_CAPTURE_CONSENT("Cần xác nhận quyền chụp"),
    CONSENT_CANCELLED("Đã hủy quyền chụp"),
    CAPTURING("Đang chụp"),
    COMPLETE("Đã lưu đủ hai ảnh"),
    STOPPED("Đã dừng"),
    REVOKED("Android đã thu hồi quyền"),
    FAILED("Không thể hoàn tất"),
}

internal data class ProjectionUiState(
    val status: ProjectionStatus = ProjectionStatus.NEEDS_CAPTURE_CONSENT,
    val message: String = "Chưa có quyền chụp. Mỗi phiên cần xác nhận lại với Android.",
    val savedCaptureIds: List<String> = emptyList(),
)

internal object CaptureProjectionState {
    private val mutable = MutableStateFlow(ProjectionUiState())
    val states = mutable.asStateFlow()
    fun publish(value: ProjectionUiState) { mutable.value = value }
}

/** Owns one short, user-started projection session and never persists the consent result. */
internal class CaptureProjectionService : Service() {
    private val worker = Executors.newSingleThreadExecutor()
    private val timeoutHandler = Handler(Looper.getMainLooper())
    private var projection: MediaProjection? = null
    private var reader: ImageReader? = null
    private var display: VirtualDisplay? = null
    private var finished = false
    private var displayWidth = 0
    private var displayHeight = 0
    private val lifecycle = ProjectionSessionLifecycle()
    private val pairCoordinator = CapturePairCoordinator(FRAME_COUNT)
    private val sessionId = UUID.randomUUID().toString()
    private val savedIds = mutableListOf<String>()
    private val frameIds = List(FRAME_COUNT) { UUID.randomUUID().toString() }
    private val activeImages = ConcurrentHashMap.newKeySet<Image>()
    private var displayManager: DisplayManager? = null
    private var displayListenerRegistered = false
    private var originalRotation = -1
    private var originalDisplayWidth = 0
    private var originalDisplayHeight = 0
    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) = Unit
        override fun onDisplayRemoved(displayId: Int) = Unit
        override fun onDisplayChanged(displayId: Int) {
            if (displayId == android.view.Display.DEFAULT_DISPLAY && !finished && display != null && displayGeometryChanged()) {
                if (publish(ProjectionStatus.NEEDS_CAPTURE_CONSENT, "Màn hình đã đổi kích thước hoặc hướng. Phiên dừng; hãy xác nhận quyền mới.")) {
                    finishSession(stopProjection = true)
                }
            }
        }
    }
    private val callback = object : MediaProjection.Callback() {
        override fun onStop() {
            if (finished) return
            if (publish(ProjectionStatus.REVOKED, "Android đã dừng quyền chụp. Hãy bắt đầu phiên mới để xác nhận lại.")) {
                finishSession(stopProjection = false)
            }
        }

        override fun onCapturedContentResize(width: Int, height: Int) {
            if (!finished && (width != displayWidth || height != displayHeight)) {
                if (publish(ProjectionStatus.NEEDS_CAPTURE_CONSENT, "Màn hình đã đổi kích thước hoặc hướng. Phiên dừng; hãy xác nhận quyền mới.")) {
                    finishSession(stopProjection = true)
                }
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        activeService = this
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                if (publish(ProjectionStatus.STOPPED, "Đã dừng phiên chụp.")) finishSession(stopProjection = true)
            }
            ACTION_START -> beginProjection(intent, startId)
            else -> stopSelf(startId)
        }
        return START_NOT_STICKY
    }

    private fun beginProjection(intent: Intent, startId: Int) {
        if (!running) {
            finishSession(stopProjection = true)
            return
        }
        if (projection != null || finished) {
            fail(startId, "Phiên chụp không hợp lệ. Hãy yêu cầu quyền mới.")
            return
        }
        val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, 0)
        val resultData = intent.intentExtra(EXTRA_RESULT_DATA)
        if (resultCode != android.app.Activity.RESULT_OK || resultData == null) {
            publish(ProjectionStatus.CONSENT_CANCELLED, "Bạn chưa cấp quyền chụp. Không có phiên nào được mở.")
            running = false
            stopSelf(startId)
            return
        }
        try {
            startForegroundCompat()
            val manager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            projection = manager.getMediaProjection(resultCode, resultData)
            lifecycle.projectionCreated()
            val activeProjection = requireNotNull(projection)
            activeProjection.registerCallback(callback, android.os.Handler(mainLooper))
            lifecycle.callbackRegistered()
            val metrics = resources.displayMetrics
            val width = metrics.widthPixels
            val height = metrics.heightPixels
            displayWidth = width
            displayHeight = height
            CaptureFrameLayout.from(width, height, Math.multiplyExact(width, 4), 4)
            registerDisplayChangeGuard()
            reader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 3)
            reader?.setOnImageAvailableListener({ source -> acquireFrame(source) }, android.os.Handler(mainLooper))
            display = activeProjection.createVirtualDisplay(
                "DFScanSkin short capture",
                width,
                height,
                metrics.densityDpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                reader?.surface,
                null,
                null,
            ) ?: error("Virtual display was not created")
            lifecycle.displayCreated()
            publish(ProjectionStatus.CAPTURING, "Đang lấy tối đa hai khung hình. Giữ DFScanSkin hiển thị; không mở màn hình riêng tư.")
            timeoutHandler.postDelayed(timeoutAction, TimeUnit.SECONDS.toMillis(MAX_CAPTURE_SECONDS))
        } catch (_: Exception) {
            fail(startId, "Không thể bắt đầu chụp. Hãy thử phiên mới sau khi kiểm tra quyền Android.")
        }
    }

    private fun acquireFrame(source: ImageReader) {
        val image = runCatching { source.acquireLatestImage() }.getOrNull() ?: return
        if (finished || !activeImages.add(image)) {
            image.close()
            return
        }
        val sequence = pairCoordinator.acquireNext() ?: run {
            activeImages.remove(image)
            image.close()
            return
        }
        val capturedAtUtc = Instant.now().toString()
        val capturedElapsedMs = SystemClock.elapsedRealtime()
        try {
            worker.execute {
                image.use { frame ->
                    try {
                        val bytes = encodeFrame(frame)
                        val metrics = resources.displayMetrics
                        val captureId = frameIds[sequence]
                        val manifest = CaptureManifest(
                            captureId = captureId,
                            runId = sessionId,
                            watchItemId = null,
                            source = "media_projection",
                            imageFileName = "",
                            imageSha256 = "",
                            imageSizeBytes = 0,
                            capturedAtUtc = capturedAtUtc,
                            capturedElapsedMs = capturedElapsedMs,
                            bootSessionId = "boot-${Settings.Global.getInt(contentResolver, Settings.Global.BOOT_COUNT, -1)}",
                            width = frame.width,
                            height = frame.height,
                            orientationDegrees = (getSystemService(android.hardware.display.DisplayManager::class.java)
                                .getDisplay(android.view.Display.DEFAULT_DISPLAY)?.rotation ?: Surface.ROTATION_0) * 90,
                            pageId = "app_owned_capture_proof",
                            viewportId = sessionId,
                            sequence = sequence,
                            pairedCaptureId = frameIds[1 - sequence],
                            sourceUriForDisplay = null,
                            metadata = mapOf("displayWidthPx" to metrics.widthPixels.toString(), "displayHeightPx" to metrics.heightPixels.toString()),
                        )
                        repository().save(bytes, manifest)
                        when (pairCoordinator.commit(sequence)) {
                            FrameCommitResult.DISCARD -> repository().delete(captureId)
                            FrameCommitResult.SAVED, FrameCommitResult.PAIR_COMPLETE -> {
                                val saved = synchronized(this@CaptureProjectionService) {
                                    savedIds.add(captureId)
                                    savedIds.toList()
                                }
                                if (pairCoordinator.terminalStatus() == PairTerminal.COMPLETE) {
                                    if (publish(ProjectionStatus.COMPLETE, "Đã lưu hai khung hình riêng trong vùng riêng của ứng dụng.", saved)) {
                                        finishSession(stopProjection = true)
                                    }
                                }
                            }
                        }
                    } catch (_: Exception) {
                        if (publish(ProjectionStatus.FAILED, "Không lưu được khung hình. Phiên đã dừng và cần xác nhận lại.")) {
                            finishSession(stopProjection = true)
                        }
                    } finally {
                        activeImages.remove(frame)
                    }
                }
            }
        } catch (_: Exception) {
            activeImages.remove(image)
            image.close()
            if (publish(ProjectionStatus.FAILED, "Không thể xếp khung hình vào hàng đợi an toàn. Cần xác nhận lại.")) {
                finishSession(stopProjection = true)
            }
        }
    }

    private fun encodeFrame(image: Image): ByteArray {
        val plane = image.planes.firstOrNull() ?: error("Image plane is unavailable")
        val layout = CaptureFrameLayout.from(image.width, image.height, plane.rowStride, plane.pixelStride)
        val pixels = copyTightlyPackedPixels(plane.buffer, layout)
        val bitmap = Bitmap.createBitmap(layout.width, layout.height, Bitmap.Config.ARGB_8888)
        try {
            bitmap.copyPixelsFromBuffer(ByteBuffer.wrap(pixels))
            return ByteArrayOutputStream().use { output ->
                check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, output))
                output.toByteArray()
            }
        } finally {
            bitmap.recycle()
        }
    }

    private val timeoutAction = Runnable {
        if (!finished && publish(ProjectionStatus.FAILED, "Hai khung hình không hoàn tất trong thời gian giới hạn. Cần xác nhận lại.")) {
            finishSession(stopProjection = true)
        }
    }

    private fun startForegroundCompat() {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL_ID, "Chụp màn hình", NotificationManager.IMPORTANCE_LOW))
        val notification = notification("Đang chuẩn bị phiên chụp")
        if (Build.VERSION.SDK_INT >= 29) startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        else startForeground(NOTIFICATION_ID, notification)
    }

    private fun notification(text: String): Notification {
        val stop = PendingIntent.getService(
            this, 1, Intent(this, CaptureProjectionService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val open = PendingIntent.getActivity(this, 2, Intent(this, MainActivity::class.java), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_camera)
            .setContentTitle("DFScanSkin đang chụp")
            .setContentText(text)
            .setContentIntent(open)
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null, "Dừng", stop).build())
            .build()
    }

    private fun fail(startId: Int, message: String) {
        if (publish(ProjectionStatus.FAILED, message)) finishSession(stopProjection = true)
        stopSelf(startId)
    }

    @Synchronized
    private fun finishSession(stopProjection: Boolean) {
        if (Looper.myLooper() != mainLooper) {
            Handler(mainLooper).post { finishSession(stopProjection) }
            return
        }
        if (finished) return
        pairCoordinator.terminate(PairTerminal.STOPPED)
        finished = true
        running = false
        lifecycle.stop()
        timeoutHandler.removeCallbacks(timeoutAction)
        reader?.setOnImageAvailableListener(null, null)
        val readerToClose = reader
        display?.release()
        display = null
        reader = null
        if (displayListenerRegistered) {
            displayManager?.unregisterDisplayListener(displayListener)
            displayListenerRegistered = false
        }
        projection?.unregisterCallback(callback)
        if (stopProjection) projection?.stop()
        projection = null
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
        worker.execute {
            if (pairCoordinator.terminalStatus() != PairTerminal.COMPLETE) discardPartialFrames()
            activeImages.toList().forEach { image ->
                if (activeImages.remove(image)) runCatching { image.close() }
            }
            readerToClose?.close()
            worker.shutdown()
        }
    }

    override fun onDestroy() {
        finishSession(stopProjection = true)
        if (activeService === this) activeService = null
        super.onDestroy()
    }

    private fun publish(status: ProjectionStatus, message: String, ids: List<String> = emptyList()): Boolean {
        val terminal = status.toPairTerminal()
        if (terminal != null) {
            if (status == ProjectionStatus.COMPLETE) {
                if (pairCoordinator.terminalStatus() != PairTerminal.COMPLETE) return false
            } else if (!pairCoordinator.terminate(terminal)) {
                return false
            }
        } else if (pairCoordinator.terminalStatus() != null) {
            return false
        }
        CaptureProjectionState.publish(ProjectionUiState(status, message, ids))
        if (status == ProjectionStatus.CAPTURING) {
            (getSystemService(NotificationManager::class.java)).notify(NOTIFICATION_ID, notification("Đang lấy tối đa hai khung hình"))
        }
        return true
    }

    private fun displayGeometryChanged(): Boolean {
        val physicalDisplay = displayManager?.getDisplay(android.view.Display.DEFAULT_DISPLAY) ?: return true
        val currentSize = Point()
        physicalDisplay.getRealSize(currentSize)
        return physicalDisplay.rotation != originalRotation ||
            currentSize.x != originalDisplayWidth || currentSize.y != originalDisplayHeight
    }

    private fun registerDisplayChangeGuard() {
        val manager = getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
        val physicalDisplay = manager.getDisplay(android.view.Display.DEFAULT_DISPLAY) ?: error("Default display is unavailable")
        val size = Point()
        physicalDisplay.getRealSize(size)
        originalRotation = physicalDisplay.rotation
        originalDisplayWidth = size.x
        originalDisplayHeight = size.y
        displayManager = manager
        manager.registerDisplayListener(displayListener, Handler(mainLooper))
        displayListenerRegistered = true
    }

    private fun ProjectionStatus.toPairTerminal(): PairTerminal? = when (this) {
        ProjectionStatus.COMPLETE -> PairTerminal.COMPLETE
        ProjectionStatus.FAILED -> PairTerminal.FAILED
        ProjectionStatus.STOPPED -> PairTerminal.STOPPED
        ProjectionStatus.REVOKED -> PairTerminal.REVOKED
        ProjectionStatus.NEEDS_CAPTURE_CONSENT -> PairTerminal.NEEDS_CONSENT
        ProjectionStatus.CONSENT_CANCELLED -> PairTerminal.CONSENT_CANCELLED
        ProjectionStatus.CAPTURING -> null
    }

    private fun repository(): CaptureRepository = FileCaptureRepository(
        java.io.File(noBackupFilesDir, "capture-manifests"),
        java.io.File(noBackupFilesDir, "capture-images"),
    )

    private fun discardPartialFrames() {
        synchronized(this) {
            savedIds.toList().forEach { runCatching { repository().delete(it) } }
            savedIds.clear()
        }
    }

    private fun Intent.intentExtra(name: String): Intent? = if (Build.VERSION.SDK_INT >= 33) getParcelableExtra(name, Intent::class.java) else getParcelableExtra(name)

    internal companion object {
        private const val ACTION_START = "vn.dfscanskin.app.capture.START"
        private const val ACTION_STOP = "vn.dfscanskin.app.capture.STOP"
        const val EXTRA_RESULT_CODE = "result_code"
        const val EXTRA_RESULT_DATA = "result_data"
        const val CHANNEL_ID = "capture-session"
        const val NOTIFICATION_ID = 33
        const val MAX_CAPTURE_SECONDS = 10L
        private const val FRAME_COUNT = 2
        @Volatile private var running = false
        @Volatile private var activeService: CaptureProjectionService? = null
        fun start(context: Context, resultCode: Int, data: Intent) {
            running = true
            CaptureProjectionState.publish(ProjectionUiState(ProjectionStatus.CAPTURING, "Bắt đầu phiên chụp ngắn…"))
            val intent = Intent(context, CaptureProjectionService::class.java)
                .setAction(ACTION_START)
                .putExtra(EXTRA_RESULT_CODE, resultCode)
                .putExtra(EXTRA_RESULT_DATA, data)
            try {
                if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(intent) else context.startService(intent)
            } catch (_: Exception) {
                running = false
                CaptureProjectionState.publish(ProjectionUiState(
                    ProjectionStatus.FAILED,
                    "Android không cho phép bắt đầu phiên chụp. Hãy mở lại ứng dụng và thử xác nhận quyền mới.",
                ))
            }
        }

        fun stop(context: Context) {
            context.startService(Intent(context, CaptureProjectionService::class.java).setAction(ACTION_STOP))
        }

        fun isActive() = running

        fun stopForOwnerExit(context: Context) {
            if (!running) return
            running = false
            val service = activeService
            if (service != null) {
                if (service.publish(ProjectionStatus.STOPPED, "Đã dừng vì DFScanSkin không còn ở phía trước. Cần xác nhận quyền mới.")) {
                    service.finishSession(stopProjection = true)
                }
            } else {
                CaptureProjectionState.publish(ProjectionUiState(ProjectionStatus.STOPPED, "Đã dừng vì DFScanSkin không còn ở phía trước. Cần xác nhận quyền mới."))
                context.stopService(Intent(context, CaptureProjectionService::class.java))
            }
        }

        fun consentCancelled() { CaptureProjectionState.publish(ProjectionUiState(ProjectionStatus.CONSENT_CANCELLED, "Bạn đã hủy quyền chụp. Không có ảnh nào được lưu.")) }
    }
}
