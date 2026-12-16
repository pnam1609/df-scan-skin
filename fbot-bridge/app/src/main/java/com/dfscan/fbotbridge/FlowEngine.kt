package com.dfscan.fbotbridge

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.view.accessibility.AccessibilityNodeInfo

/**
 * Autonomous forge flow, running entirely on-device.
 * Device bd0f2bac, 2400x1080 landscape. All coordinates proven by live testing.
 *
 * Rules (from the user):
 *  - tap ONLY free slots (dashed border + "+" + "Idle")
 *  - slots with a yellow "!" = finished craft -> collect first, then craft
 *  - slots showing an item with a timer = in progress -> DO NOT touch
 */
class FlowEngine(private val svc: BridgeService) {

    companion object {
        /**
         * Process-wide lock. Every entry point creates its OWN FlowEngine, so the
         * per-instance [running] flag cannot stop a scheduled wake from starting
         * while a manual/bridge run is already driving the UI (this happened on
         * 2026-11-05: two scans tapped the same screens and fought each other).
         */
        @Volatile
        var busy = false
    }

    private var lastTitleVec: DoubleArray? = null
    private var lastStripSig: DoubleArray? = null
    private var defaultSortSig: IntArray? = null
    private var skinsTapped = 0
    private var alertsSent = 0
    private var forgeMode = false

    @Volatile
    var running = false
        private set

    @Volatile
    var stopRequested = false

    private var wakeLock: android.os.PowerManager.WakeLock? = null
    private val logLines = mutableListOf<String>()

    /** The account whose furnaces the current forge pass is handling — finish
     *  times are stored PER ACCOUNT x PER FACILITY. */
    @Volatile
    var currentAccount: String? = null

    private data class CraftFailure(
        val facility: String,
        val stage: String,
        val reason: String,
        val screenshotFile: java.io.File? = null
    )

    private var lastCraftFailure: CraftFailure? = null

    private fun recordCraftFailure(
        facility: String,
        stage: String,
        reason: String,
        screenshotFile: java.io.File? = null
    ) {
        if (stopRequested) return
        lastCraftFailure = CraftFailure(facility, stage, reason, screenshotFile)
    }

    private fun craftEvidenceFile(relPath: String?): java.io.File? {
        if (relPath.isNullOrBlank()) return null
        val base = svc.applicationContext.getExternalFilesDir(null) ?: svc.applicationContext.filesDir
        return java.io.File(base, relPath).takeIf { it.isFile }
    }

    /** Keep the screen ON at full brightness while the engine runs (auto-dim breaks vision). */
    private fun holdScreen() {
        val pm = svc.getSystemService(android.content.Context.POWER_SERVICE) as android.os.PowerManager
        wakeLock?.release()
        wakeLock = pm.newWakeLock(
            android.os.PowerManager.SCREEN_BRIGHT_WAKE_LOCK or
            android.os.PowerManager.ACQUIRE_CAUSES_WAKEUP or
            android.os.PowerManager.ON_AFTER_RELEASE,
            "FBOT:forge"
        ).apply { acquire(30 * 60 * 1000L) }
        log("screen held bright (30 min)")
    }

    private fun releaseScreen() {
        try { wakeLock?.release() } catch (e: Exception) {}
        wakeLock = null
    }

    data class Facility(
        val name: String, val cx: Int, val cy: Int,
        val bx0: Int, val by0: Int, val bx1: Int, val by1: Int,
        // tight box around the HH:MM:SS digits on the card (calibrated 2026-11-02)
        val tx0: Int, val ty0: Int, val tx1: Int, val ty1: Int
    )

    private data class SkinCell(
        val price: Int, val grade: String, val image: Bitmap,
        val left: Int, val top: Int, val right: Int, val bottom: Int
    )

    /** What a facility card shows right now. */
    enum class CardState { FREE, READY, BUSY, UNKNOWN }

    // card boxes + timer boxes measured from real 2400x1080 frames (2026-11-01/02):
    //  - box = the card body INCLUDING the top-right corner where "!" sits
    //  - timer box = only the digits (the wrench icon stays outside)
    private val facilities = listOf(
        Facility("cyber",     490, 398, 300, 270,  695, 500, 330, 443,  620, 487),
        Facility("workbench", 872, 398, 704, 270, 1100, 500, 700, 443, 1010, 487),
        Facility("pharmacy",  486, 800, 300, 670,  695, 900, 330, 848,  620, 892),
        Facility("armor",     872, 800, 704, 670, 1100, 900, 700, 848, 1010, 892),
    )

    /** Region of the craft screen's green action button (PRODUCE / QUICK REFILL). */
    private val ACTION_BTN = intArrayOf(1800, 930, 2340, 1045)

    /** Region of the FILL ALL popup's green total-price button. */
    private val FILL_ALL_TOTAL = intArrayOf(980, 835, 1425, 935)

    // ---------------- skin market (measured 2026-11-04) ----------------
    private val MARKET_TAB = intArrayOf(1300, 76)
    private val CRATE_TILE = intArrayOf(130, 306)   // sidebar 2nd button (SKIN) icon center x 104..164, y 285..335
    private val CRATE_FILTER = intArrayOf(422, 225)
    private val TIER_FIRST = intArrayOf(630, 480)     // orange tier-V checkbox
    private val TIER_OK = intArrayOf(1200, 880)
    private val SKIN_LIST_X = 440
    private val SKIN_ROW_Y0 = 340
    private val SKIN_ROW_PITCH = 172
    private val BUY_BTN = intArrayOf(2106, 986)
    private val LIST_FILTER_BTN = intArrayOf(420, 132)
    // RARITY drawer is TWO COLUMNS (measured 2026-11-04):
    //   row y≈452: [All Rarities] x≈1690   |   [Elite] x≈2020
    //   row y≈535: [Superior]  x≈1690
    // The user wants ELITE → the right-hand cell of the first row.
    private val RARITY_ELITE = intArrayOf(2020, 452)
    private val LIST_CONFIRM = intArrayOf(2143, 1021)
    private val VIS_DROPDOWN = intArrayOf(919, 135)
    private val VIS_DISPLAYED_ONLY = intArrayOf(720, 294)
    private val SORT_DROPDOWN = intArrayOf(1250, 135)
    private val SORT_PRICE_ASC = intArrayOf(1150, 445)
    private val GRID_COLS = intArrayOf(263, 951, 967, 1654)   // x0,x1 of col1, x0,x1 of col2
    private val GRID_ROWS = intArrayOf(196, 453, 459, 716, 722, 980)
    private val SKIN_MAX_PRICE = 4000


    /** A furnace counts as "due" this long before its recorded finish (the wake
     *  margin + clock drift); anything further in the future is left alone. */
    private val DUE_EARLY_MS = 3 * 60_000L

    /**
     * Sell matching thresholds (measured 2026-11-04 on real frames):
     *  - the armor just crafted scores 0.69 in the stash grid (a different item,
     *    "PremVest", only 0.55) → accept from 0.62;
     *  - the LIST form's big preview matches the same icon at 0.83 → require 0.70.
     */
    private val SELL_MIN_SCORE = 0.62
    private val LIST_PREVIEW = intArrayOf(1650, 205, 1815, 420)


    private fun log(m: String) {
        synchronized(logLines) {
            logLines.add("${System.currentTimeMillis() / 1000 % 100000}: $m")
            if (logLines.size > 200) logLines.removeAt(0)
        }
        CraftEventLog.record(svc.applicationContext, "flow_log", currentAccount, null, "message" to m)
        android.util.Log.i("FBOT", m)
    }

    fun logs(): String = synchronized(logLines) { logLines.joinToString("\n") }

    @Volatile
    private var lastSpace: DisplayScaler.Space? = null
    @Volatile
    private var targetAccount: String? = null
    private var loggedScale = false

    private fun activeSpace(): DisplayScaler.Space {
        lastSpace?.let { return it }
        val (w, h) = DisplayScaler.currentPhysicalSize(svc)
        return DisplayScaler.spaceFor(w, h)
    }

    private fun landscapeWidth(): Int {
        val sp = activeSpace()
        return if (sp.isLandscape) sp.normW else DisplayScaler.REF_W
    }

    private fun rx(x2400: Int): Int = DisplayScaler.rightX(x2400, landscapeWidth())
    private fun cx(x2400: Int): Int = DisplayScaler.centerX(x2400, landscapeWidth())

    private fun screenshot(): Bitmap? {
        for (attempt in 0 until 3) {
            val r = screenshotOnce()
            if (r != null) return r
            Thread.sleep(700)
        }
        return null
    }

    private fun screenshotOnce(): Bitmap? {
        val latch = java.util.concurrent.CountDownLatch(1)
        var bmp: Bitmap? = null
        val exec = java.util.concurrent.Executor { it.run() }
        try {
            svc.takeScreenshot(
                android.view.Display.DEFAULT_DISPLAY, exec,
                object : AccessibilityService.TakeScreenshotCallback {
                    override fun onSuccess(r: AccessibilityService.ScreenshotResult) {
                        var hw: Bitmap? = null
                        try {
                            hw = android.graphics.Bitmap.wrapHardwareBuffer(r.hardwareBuffer, r.colorSpace)
                            val raw = hw?.copy(android.graphics.Bitmap.Config.ARGB_8888, false)
                            if (raw != null) {
                                val (normalized, sp) = DisplayScaler.normalize(raw)
                                lastSpace = sp
                                if (!sp.isNative && !loggedScale) {
                                    loggedScale = true
                                    log("display scale: ${sp.rawW}x${sp.rawH} -> ${sp.normW}x${sp.normH}")
                                }
                                bmp = normalized
                            }
                        } catch (e: Exception) {
                            android.util.Log.e("FBOT", "shot copy", e)
                        } finally {
                            hw?.recycle()
                            r.hardwareBuffer.close()
                            latch.countDown()
                        }
                    }

                    override fun onFailure(code: Int) {
                        latch.countDown()
                    }
                }
            )
            latch.await(6, java.util.concurrent.TimeUnit.SECONDS)
        } catch (e: Exception) {
            android.util.Log.e("FBOT", "shot", e)
        }
        return bmp
    }

    private fun recycle(screen: Bitmap?) {
        if (screen != null && !screen.isRecycled) screen.recycle()
    }

    private fun find(name: String, threshold: Double = 0.85): Vision.Match? {
        val screen = screenshot() ?: return null
        return try { matchOn(screen, name, threshold) } finally { recycle(screen) }
    }

    /** Match an anchor against an ALREADY captured frame (no extra screenshot). */
    private fun matchOn(
        scr: Bitmap, name: String, threshold: Double = 0.85, pad: Int = -1
    ): Vision.Match? {
        if (forgeMode && pad == -1) return forgeMatch(scr, name, threshold)
        val tpl = Vision.loadAnchor(svc, name) ?: return null
        return Vision.findIn(scr, tpl, 0, 0, scr.width, scr.height, threshold, pad)
    }

    private fun lobbyVisible(screen: Bitmap): Boolean =
        ForgeVision.find(svc, screen, "lobby_prepare", 0.85) != null &&
            ForgeVision.find(svc, screen, "bs_tab", 0.85) != null

    /** Advance only the recognized season summary with its visible Continue prompt. */
    private fun continueSeasonSummary(screen: Bitmap): Boolean {
        val button = LoginVision.seasonContinueButton(svc, screen) ?: return false
        log("login: FINAL RANK — Press to Continue")
        return tapAndWait(button.cx, button.cy)
    }

    /** Screen identity from one frame — every branch that taps asks this first. */
    private fun identify(scr: Bitmap): String {
        if (forgeMode) {
            if (forgeMatch(scr, "bs_enter") != null) return "blacksite"
            if (forgeMatch(scr, "craft_filters", 0.80) != null)
                return if (forgeMatch(scr, "fillall_title", 0.82) != null) "fillall" else "craft"
        }
        if (providerLoginVisible(scr)) return "login"
        if (lobbyVisible(scr)) return "lobby"
        if (matchOn(scr, "bs_enter", 0.85) != null) return "blacksite"
        if (matchOn(scr, "auction_select", 0.80) != null) return "auction"
        if (matchOn(scr, "purchase_title", 0.82) != null) return "purchase"
        if (matchOn(scr, "market_title", 0.82) != null) return "market"
        if (matchOn(scr, "craft_filters", 0.80) != null) return "craft"
        if (matchOn(scr, "btn_goto_prod", 0.85) != null) return "upgrade"
        if (matchOn(scr, "topup_title", 0.85) != null) return "topup"
        if (matchOn(scr, "settings_title", 0.85) != null) return "settings"
        if (matchOn(scr, "obtained_text", 0.82) != null) return "obtained"
        if (matchOn(scr, "fillall_title", 0.82) != null) return "fillall"
        return "unknown"
    }

    private fun waitAnchor(name: String, timeoutMs: Long, threshold: Double = 0.85): Vision.Match? {
        val t0 = System.currentTimeMillis()
        while (System.currentTimeMillis() - t0 < timeoutMs && !stopRequested) {
            val m = find(name, threshold)
            if (m != null) return m
            Thread.sleep(if (forgeMode) 350 else 1200)
        }
        return null
    }

    private fun debugShot(name: String): java.io.File? {
        var bmp: Bitmap? = null
        return try {
            bmp = screenshot() ?: return null
            val f = java.io.File(svc.getExternalFilesDir(null), "dbg/$name.png")
            f.parentFile?.mkdirs()
            f.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 80, it) }
            f
        } catch (e: Exception) {
            log("debugShot fail: ${e.message}")
            null
        } finally {
            recycle(bmp)
        }
    }

    private fun tap(x: Int, y: Int): Boolean {
        val (px, py) = DisplayScaler.toPhysical(x, y, activeSpace())
        return svc.tapFloat(px, py)
    }

    private fun swipe(x1: Int, y1: Int, x2: Int, y2: Int, ms: Int): Boolean {
        val sp = activeSpace()
        val (px1, py1) = DisplayScaler.toPhysical(x1, y1, sp)
        val (px2, py2) = DisplayScaler.toPhysical(x2, y2, sp)
        val path = android.graphics.Path().apply {
            moveTo(px1, py1)
            lineTo(px2, py2)
        }
        val stroke = GestureDescription.StrokeDescription(path, 0, ms.toLong())
        return svc.dispatchGesture(
            GestureDescription.Builder().addStroke(stroke).build(), null, null
        )
    }

    private fun onScreen(name: String, threshold: Double = 0.85): Boolean = find(name, threshold) != null

    /** Escape unknown/blocked screens: cancel exit popups, never back out of a form. */
    private fun escapeToKnown(): String {
        for (i in 0 until 4) {
            val scr = screenshot() ?: continue
            val ident = identify(scr)
            when (ident) {
                "login", "lobby", "blacksite", "craft", "upgrade", "obtained", "fillall" ->
                    return ident
                // "Exit the game?" popup: its green OK looks like compliance OK —
                // always CANCEL, a confirmed exit closes the whole run
                else -> {
                    if (tapAnchor("btn_cancel", 0.80)) {
                        log("huy popup thoat game")
                        sleep(1500)
                        continue
                    }
                    log("man hinh la ($ident) — BACK")
                    back()
                    sleep(2500)
                }
            }
        }
        return "lost"
    }

    private fun tapAnchor(name: String, threshold: Double = 0.85): Boolean {
        val m = find(name, threshold) ?: return false
        tap(m.cx, m.cy)
        return true
    }

    private fun sleep(ms: Long) = Thread.sleep(ms)

    private fun back() {
        svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
    }

    private fun forgeMatch(screen: Bitmap, name: String, threshold: Double = 0.85): Vision.Match? {
        val started = android.os.SystemClock.elapsedRealtime()
        val match = ForgeVision.find(svc, screen, name, threshold)
        val elapsed = android.os.SystemClock.elapsedRealtime() - started
        if (elapsed > 300) log("forge MATCH $name elapsedMs=$elapsed found=${match != null}")
        return match
    }

    /** Observe the requested UI state, without repeating the action that caused it. */
    private fun awaitForgeFrame(label: String, timeoutMs: Long, stableFrames: Int = 1, predicate: (Bitmap) -> Boolean): Bitmap? {
        val started = android.os.SystemClock.elapsedRealtime()
        var stable = 0
        var last: Bitmap? = null
        while (!stopRequested && android.os.SystemClock.elapsedRealtime() - started < timeoutMs) {
            val screen = screenshotOnce()
            val matches = screen != null && predicate(screen)
            stable = if (matches) stable + 1 else 0
            if (screen != null && stable >= stableFrames) {
                if (last !== screen) recycle(last)
                log("forge WAIT $label elapsedMs=${android.os.SystemClock.elapsedRealtime() - started}")
                return screen
            }
            if (last !== screen) recycle(last)
            last = screen
            sleep(350)
        }
        log("forge ${if (stopRequested) "WAIT_STOPPED" else "WAIT_TIMEOUT"} $label elapsedMs=${android.os.SystemClock.elapsedRealtime() - started}")
        if (!stopRequested) last?.let { saveShot("wait_timeout_${label.replace(Regex("[^A-Za-z0-9_-]"), "_").take(70)}", it) }
        recycle(last)
        return null
    }

    /** Wait for the stash cells to settle; prices, previews and the rest of the screen are ignored. */
    private fun settledStash(): Bitmap? {
        var previous: IntArray? = null
        return awaitForgeFrame("stash settled", 6000) { screen ->
            if (forgeMatch(screen, "stash_sort", 0.80) == null) false else {
                val signature = StashVision.signature(screen)
                val same = previous?.let { StashVision.sameWindow(it, signature) } == true
                previous = signature
                same
            }
        }
    }

    private fun dragAndWait(x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Int): Boolean {
        val sp = activeSpace()
        val (px1, py1) = DisplayScaler.toPhysical(x1, y1, sp)
        val (px2, py2) = DisplayScaler.toPhysical(x2, y2, sp)
        val path = android.graphics.Path().apply {
            moveTo(px1, py1)
            lineTo(px2, py2)
        }
        return awaitGesture(GestureDescription.Builder().addStroke(
            GestureDescription.StrokeDescription(path, 0, durationMs.toLong())
        ).build(), durationMs + 3000L)
    }

    // ---------------- entry point ----------------

    fun runForge(): String {
        if (stopRequested) return "stopped"
        if (busy || running) return "already running"
        busy = true
        running = true
        forgeMode = true
        holdScreen()
        try {
            return runForgeInner()
        } catch (e: Exception) {
            log("ERROR: ${e.message}")
            return "error: ${e.message}"
        } finally {
            closeGameAfterWork()
            releaseScreen()
            targetAccount = null
            running = false
            busy = false
            forgeMode = false
        }
    }

    private fun runForgeInner(targets: List<Facility> = facilities): String {
        lastCraftFailure = null
        log("=== runForge start (${targets.joinToString { it.name }}) ===")

        // wait for the game to be really loaded (lobby or black site)
        var where: String? = null
        val t0 = System.currentTimeMillis()
        while (System.currentTimeMillis() - t0 < 240_000 && !stopRequested) {
            val scr = screenshot() ?: continue
            try {
                if (forgeMatch(scr, "lobby_prepare") != null && forgeMatch(scr, "bs_tab") != null) { where = "lobby"; break }
                if (forgeMatch(scr, "bs_enter") != null) { where = "blacksite"; break }
                Thread.sleep(350)
            } finally { recycle(scr) }
        }
        if (where == null) {
            debugShot("never_ready")
            return "game khong load xong trong 4 phut"
        }
        log("game ready at: $where")

        if (where == "lobby") {
            val tab = find("bs_tab", 0.85) ?: return "khong thay tab BLACK SITE"
            tap(tab.cx, tab.cy)
            if (waitAnchor("bs_enter", 15000, 0.85) == null) return "khong vao duoc black site"
        }
        // stability: confirm black site on 2 consecutive screenshots
        val stableFrame = awaitForgeFrame("black site stable", 15000, 2) { forgeMatch(it, "bs_enter") != null }
        val stable = stableFrame != null
        recycle(stableFrame)
        if (!stable) return "khong xac nhan duoc black site"
        log("black site stable")

        var handled = 0
        for (card in targets) {
            if (stopRequested) return "stopped"
            val cardStarted = android.os.SystemClock.elapsedRealtime()
            // rootInActiveWindow can be null for a moment (system dialog, redraw);
            // that is "unknown", not "the user is touching the phone".
            val pkg = svc.rootInActiveWindow?.packageName?.toString()
            if (pkg != null && pkg != "com.garena.game.df") {
                return "DUNG: dien thoai dang duoc su dung ($pkg)"
            }

            // screen identity FIRST: a tap on the wrong screen is how a craft gets
            // cancelled or a facility gets misread
            var scr = screenshot() ?: continue
            try {
            if (matchOn(scr, "bs_enter", 0.85) == null) {
                log("${card.name}: khong o black site — reorient truoc")
                reorient()
                val updated = screenshot() ?: continue
                recycle(scr)
                scr = updated
                if (matchOn(scr, "bs_enter", 0.85) == null) {
                    debugShot("card_scan_lost_${card.name}")
                    log("${card.name}: van khong o black site — bo qua facility nay")
                    continue
                }
            }

            when (val st = cardState(scr, card)) {
                CardState.FREE -> {
                    log("${card.name}: FREE — dat đuc")
                    if (craftFlow(card, collectFirst = false)) handled++
                    else return if (stopRequested) "stopped" else "DUNG: ${card.name} chua hoan tat craft"
                }
                CardState.READY -> {
                    log("${card.name}: READY (!) — nhan roi đuc")
                    if (craftFlow(card, collectFirst = true)) handled++
                    else return if (stopRequested) "stopped" else "DUNG: ${card.name} chua hoan tat collect/craft"
                }
                CardState.BUSY -> {
                    // in progress: read the REAL on-screen timer and reconcile storage
                    val secs = readCardTimer(card, scr)
                    if (secs != null) {
                        AccountsStore.setFinish(
                            svc.applicationContext, currentAccount ?: "unknown", card.name,
                            System.currentTimeMillis() + secs * 1000
                        )
                        log("${card.name}: in-progress, con ${secs / 3600}h${(secs % 3600) / 60}m — updated")
                    } else {
                        // A BUSY card with no timer is contradictory: the frame may
                        // have caught the card mid-animation (this is exactly how an
                        // idle armor bench was skipped and left uncrafted at 09:19
                        // on 2026-11-05). Re-identify on fresh frames before giving up.
                        var retryState = CardState.BUSY
                        var timerRecovered = false
                        for (i in 0 until 3) {
                            if (stopRequested) break
                            sleep(1500)
                            val s2 = screenshot() ?: continue
                            try {
                            retryState = cardState(s2, card)
                            if (retryState == CardState.FREE) {
                                log("${card.name}: FREE (kiem tra lai) — dat đuc")
                                if (craftFlow(card, collectFirst = false)) handled++
                                else return if (stopRequested) "stopped" else "DUNG: ${card.name} chua hoan tat craft"
                                break
                            }
                            if (retryState == CardState.READY) {
                                log("${card.name}: READY (kiem tra lai) — nhan roi đuc")
                                if (craftFlow(card, collectFirst = true)) handled++
                                else return if (stopRequested) "stopped" else "DUNG: ${card.name} chua hoan tat collect/craft"
                                break
                            }
                            val s3 = readCardTimer(card, s2)
                            if (s3 != null) {
                                AccountsStore.setFinish(
                                    svc.applicationContext, currentAccount ?: "unknown", card.name,
                                    System.currentTimeMillis() + s3 * 1000
                                )
                                log("${card.name}: in-progress, con ${s3 / 3600}h${(s3 % 3600) / 60}m — updated")
                                timerRecovered = true
                                break
                            }
                            } finally { recycle(s2) }
                        }
                        if (retryState == CardState.BUSY && !timerRecovered) {
                            log("${card.name}: in-progress — khong doc duoc timer")
                            debugShot("ocr_fail_${card.name}")
                            markRecheck(card, "timer khong doc duoc")
                        }
                    }
                }
                CardState.UNKNOWN -> log("${card.name}: trang thai khong ro — khong cham")
            }
            reorient()
            log("forge TIMING facility=${card.name} elapsedMs=${android.os.SystemClock.elapsedRealtime() - cardStarted}")
            } finally { recycle(scr) }
        }
        log("=== runForge done, handled=$handled ===")
        return "ok, da xu ly $handled facility"
    }

    /**
     * READ-ONLY diagnostic: identify the screen and report every facility card's
     * state and (for busy cards) the timer read from that same frame.
     * Touches nothing — used to calibrate/verify without spending materials.
     */
    fun scanState(): String {
        holdScreen()
        try {
            val scr = screenshot() ?: return "khong chup duoc man hinh"
            val id = identify(scr)
            if (id != "blacksite") return "screen=$id (khong phai black site)"
            val sb = StringBuilder("screen=blacksite\n")
            val badgeTpl = Vision.loadAnchor(svc, "badge_ready")
            val idleTpl = Vision.loadAnchor(svc, "slot_idle")
            for (card in facilities) {
                val badgeM = badgeTpl?.let {
                    Vision.findIn(scr, it, card.bx1 - 130, card.by0, card.bx1, card.by0 + 70, 0.0, 0)
                }
                val idleM = idleTpl?.let {
                    Vision.findIn(scr, it, card.bx0, card.by0, card.bx1, card.by1, 0.0, 0)
                }
                val st = cardState(scr, card)
                val secs = if (st == CardState.BUSY) readCardTimer(card, scr) else null
                val t = if (secs != null) "%02dh%02dm%02ds".format(secs / 3600, (secs % 3600) / 60, secs % 60) else "-"
                sb.append("${card.name}: $st timer=$t badge=%.3f idle=%.3f\n"
                    .format(badgeM?.score ?: -1.0, idleM?.score ?: -1.0))
            }
            return sb.toString().trim()
        } finally {
            releaseScreen()
        }
    }

    /**
     * READ-ONLY diagnostic: open the game, log the first enabled account in when
     * needed, walk to the black site and report every card. Never crafts.
     */
    fun probeBlacksite(): String {
        holdScreen()
        try {
            svc.ensureOverlayWindow()
            try {
                svc.startActivity(
                    Intent().setClassName("com.garena.game.df", "com.epicgames.ue4.GameActivity")
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            } catch (e: Exception) {
                log("am start fail: ${e.message}")
            }
            var where = "unknown"
            val t0 = System.currentTimeMillis()
            while (System.currentTimeMillis() - t0 < 180_000 && !stopRequested) {
                val scr = screenshot() ?: continue
                where = identify(scr)
                if (where == "login" || where == "lobby" || where == "blacksite") break
                if (closeModalX(scr)) { sleep(2500); continue }
                sleep(2000)
            }
            log("probe: screen=$where")
            if (where == "login") {
                val acc = AccountsStore.load(svc.applicationContext)
                    .firstOrNull { it.enabled && it.garenaId.isNotBlank() && it.password.isNotBlank() }
                    ?: return "khong co account nao"
                if (!loginAccount(acc)) return "login fail"
                currentAccount = acc.label
                where = "lobby"
            }
            if (where == "lobby") {
                val tab = find("bs_tab", 0.85) ?: return "khong thay tab BLACK SITE"
                tap(tab.cx, tab.cy)
                if (waitAnchor("bs_enter", 20000, 0.85) == null) return "khong vao duoc black site"
                where = "blacksite"
            }
            if (where != "blacksite") return "screen=$where"
            return scanState()
        } finally {
            releaseScreen()
        }
    }


    /** Read the live lobby UID against identities learned after credential authentication. */
    private fun identifyLobbySession(): String? {
        currentAccount = null
        val screen = screenshot() ?: return null
        val active = try {
            if (!lobbyVisible(screen)) return null
            GameSessionIdentity.recognize(svc.applicationContext,
                AccountsStore.load(svc.applicationContext).filter {
                    it.enabled && it.garenaId.isNotBlank() && it.password.isNotBlank()
                }, screen)
        } finally { recycle(screen) }
        currentAccount = active
        if (!active.isNullOrBlank()) {
            AccountsStore.setRetainedSessionAccount(svc.applicationContext, active)
        }
        return active
    }

    /** Reuse only the requested account's live UID; unknown sessions require authentication. */
    private fun reuseAuthenticatedSession(account: AccountsStore.Account): Boolean {
        val active = identifyLobbySession()
        val reuse = active == account.label
        log("session target=${account.label} observed=${active ?: "unknown"} action=${if (reuse) "reuse" else "authenticate"}")
        CraftEventLog.record(svc.applicationContext,
            if (reuse) "account_session_reused" else "account_session_switch_required", account.label, null,
            "observedAccount" to (active ?: "unknown"))
        return reuse
    }

    /** Bring the game to the lobby, switching only if its verified account differs. */
    private fun bringUpAndLogin(accountLabel: String? = null): Boolean {
        val requestedAccount = if (accountLabel == null) null else {
            AccountsStore.load(svc.applicationContext).firstOrNull {
                it.label == accountLabel && it.enabled && it.garenaId.isNotBlank() && it.password.isNotBlank()
            } ?: return false
        }
        val blockedRetained = AccountsStore.blockedByRetainedDisabledAccount(svc.applicationContext)
        if (blockedRetained != null && blockedRetained != accountLabel) {
            log("CHAN mo game: dang giu session cua $blockedRetained (da tat/tam tat) — khong mo game de tranh da khoi may khac")
            CraftEventLog.record(svc.applicationContext, "wake_blocked_retained_disabled", blockedRetained, null)
            return false
        }
        svc.ensureOverlayWindow()
        try {
            svc.startActivity(
                Intent().setClassName("com.garena.game.df", "com.epicgames.ue4.GameActivity")
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        } catch (e: Exception) {
            log("am start fail: ${e.message}")
        }
        var where = "unknown"
        val t0 = System.currentTimeMillis()
        while (System.currentTimeMillis() - t0 < 180_000 && !stopRequested) {
            if (loginVerificationRequired(accountLabel)) return false
            val scr = screenshot() ?: continue
            try {
                if (skipOptionalRegistration() || continueSeasonSummary(scr)) { sleep(1000); continue }
                where = identify(scr)
                if (where == "unknown" && loginFormVisible()) where = "login"
                if (where == "login" || where == "lobby" || where == "blacksite") break
                // leftover screens from a stopped run: settings / top-up / craft / modal
                if (where != "unknown") {
                    log("probe: dang o $where — thoat ra")
                    escapeToKnown()
                    sleep(1500)
                    continue
                }
                if (closeModalX(scr)) { sleep(2500); continue }
                sleep(2000)
            } finally {
                recycle(scr)
            }
        }
        log("probe: screen=$where")
        if (where == "lobby" || where == "blacksite") {
            if (!backToLobby()) return false
            where = "lobby"
            if (requestedAccount == null) {
                identifyLobbySession()
            } else if (!reuseAuthenticatedSession(requestedAccount)) {
                if (!openSettingsLogout()) return false
                where = "login"
            }
        }
        if (where == "login") {
            currentAccount = null
            val acc = requestedAccount ?: AccountsStore.load(svc.applicationContext)
                .firstOrNull { it.enabled && it.garenaId.isNotBlank() && it.password.isNotBlank() }
                ?: return false
            if (!loginAccount(acc)) return false
            currentAccount = acc.label
            AccountsStore.setRetainedSessionAccount(svc.applicationContext, acc.label)
            where = "lobby"
        }
        return where == "lobby" || where == "blacksite"
    }

    /**
     * READ-ONLY survey of the auction SELL screen: opens AUCTION -> SELL, scrolls
     * the stash to the very bottom, then reports how well the ledger icon of the
     * last collected item matches a cell there. Never taps an item, never lists.
     */
    fun probeSell(facility: String, accountLabel: String? = null): String {
        val card = facilities.firstOrNull { it.name == facility } ?: return "unknown facility"
        val iconFile = java.io.File(svc.getExternalFilesDir(null), "ledger/${card.name}.png")
        if (!iconFile.exists()) return "chua co ledger icon cho ${card.name}"
        val icon = android.graphics.BitmapFactory.decodeFile(iconFile.absolutePath)
            ?: return "ledger icon khong doc duoc"
        holdScreen()
        try {
            if (!bringUpAndLogin(accountLabel)) return "khong mo duoc game/lobby"
            if (!backToLobby()) return "khong ve duoc lobby"
            tap(786, 996) // AUCTION tab (proven)
            sleep(4000)
            tap(170, 278) // SELL rail (measured 101..238 x 224..332)
            sleep(4000)
            var scr = screenshot() ?: return "khong chup duoc man hinh"
            if (identify(scr) != "auction") {
                debugShot("probe_sell_unknown")
                back(); sleep(1500)
                return "khong vao duoc man SELL (screen=${identify(scr)})"
            }
            // Scan EVERY page while scrolling (the last page can be partially empty:
            // armor sits at the very end, one screen above the bottom edge).
            var scrolls = 0
            var sig = gridSignature(scr)
            var best: Vision.Match? = null
            var bestFrame: Bitmap? = null
            while (true) {
                val m = Vision.findMultiScale(scr, icon, 0.0, 1180, 120, 2280, 1000)
                if (m != null && (best == null || m.score > best!!.score)) {
                    best = m
                    bestFrame = scr
                }
                if (scrolls >= 22 || stopRequested) break
                swipe(1700, 850, 1700, 300, 600)
                sleep(1500)
                val next = screenshot() ?: break
                val ns = gridSignature(next)
                scr = next
                scrolls++
                if (ns == sig) break
                sig = ns
            }
            try {
                bestFrame?.let { bf ->
                    val f = java.io.File(svc.getExternalFilesDir(null), "dbg/probe_sell_best.png")
                    f.parentFile?.mkdirs()
                    bf.compress(Bitmap.CompressFormat.PNG, 80, f.outputStream())
                }
            } catch (e: Exception) {}
            val bright = best?.let { cellBrightness(bestFrame ?: scr, it.cx, it.cy) } ?: -1
            back(); sleep(1500)
            backToLobby()
            svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME)
            val m = best
            return if (m == null) {
                "scroll=$scrolls ve cuoi kho, KHONG tim thay o nao (${card.name})"
            } else {
                "scroll=$scrolls ve cuoi kho, best ${card.name} score=%.3f tai (%d,%d) do sang o=%d"
                    .format(m.score, m.cx, m.cy, bright)
            }
        } finally {
            releaseScreen()
        }
    }

    /** Coarse signature of the stash grid, used to detect "scrolled to the end". */
    private fun gridSignature(scr: Bitmap): String {
        val sb = StringBuilder()
        val x0 = 1200; val x1 = 2250; val y0 = 140; val y1 = 980
        var y = y0
        while (y < y1) {
            var x = x0
            while (x < x1) {
                val c = scr.getPixel(x, y)
                val l = (android.graphics.Color.red(c) * 3 +
                    android.graphics.Color.green(c) * 6 + android.graphics.Color.blue(c)) / 10
                sb.append(if (l > 45) '1' else '0')
                x += 24
            }
            y += 24
        }
        return sb.toString()
    }

    /** Mean luma of a small patch centred on a candidate cell (locked cells are dim). */
    private fun cellBrightness(scr: Bitmap, cx: Int, cy: Int): Int {
        var sum = 0L; var n = 0
        for (y in (cy - 20)..(cy + 20) step 4) {
            for (x in (cx - 20)..(cx + 20) step 4) {
                if (x < 0 || y < 0 || x >= scr.width || y >= scr.height) continue
                val c = scr.getPixel(x, y)
                sum += (android.graphics.Color.red(c) * 3 +
                    android.graphics.Color.green(c) * 6 + android.graphics.Color.blue(c)) / 10
                n++
            }
        }
        return if (n == 0) -1 else (sum / n).toInt()
    }

    /**
     * Log the current game session out and cleanly exit the game process (leaves no session behind).
     * Used by the `logout` bridge command after a manual/calibration session.
     */
    fun logoutNow(): String {
        holdScreen()
        try {
            if (!backToLobby()) {
                back(); sleep(1500)
            }
            val ok = openSettingsLogout()
            val exited = exitGameProcess()
            return when {
                ok && exited -> "da logout + thoat sach game"
                ok -> "da logout + ve HOME"
                else -> "logout that bai (da thoat/ve HOME)"
            }
        } finally {
            releaseScreen()
        }
    }

    /**
     * READ-ONLY diagnostic: open one facility's craft screen, select the top
     * blueprint and report what the engine would see (green button? red
     * materials?), then back out. Never presses PRODUCE.
     */
    fun inspectCraft(name: String): String {
        val card = facilities.firstOrNull { it.name == name } ?: return "unknown facility"
        holdScreen()
        try {
            val scr0 = screenshot() ?: return "khong chup duoc man hinh"
            val id = identify(scr0)
            if (id != "blacksite") return "screen=$id (khong phai black site)"
            if (!openCraftScreen(card)) {
                debugShot("inspect_open_${card.name}")
                back(); sleep(1200)
                return "khong mo duoc craft screen"
            }
            tap(414, 302)
            sleep(1800)
            val s = screenshot()
            val btn = s?.let { actionButton(it) }
            val red = s?.let { hasRedMaterials(it) }
            debugShot("inspect_craft_${card.name}")
            back(); sleep(1500)
            reorient()
            return "craft=${card.name} action=" +
                (btn?.let { "green(${it.cx},${it.cy})" } ?: "none(IN USE/STOP)") +
                " redMaterials=$red"
        } finally {
            releaseScreen()
        }
    }


    /** Ledger icon of the last collected item — PER ACCOUNT (acc2/acc3 craft different armor). */
    private fun ledgerFile(card: Facility): java.io.File {
        val dir = java.io.File(svc.getExternalFilesDir(null), "ledger")
        val acc = currentAccount ?: "unknown"
        val named = java.io.File(dir, "${acc}_${card.name}.png")
        if (named.exists()) return named
        return java.io.File(dir, "${card.name}.png") // legacy build wrote per-facility only
    }

    /**
     * Compact the stash so the next collected item lands at the END of the grid.
     * The user's rule (2026-11-04): the sell grid can have empty slots at the top,
     * and a freshly collected item would fill one of those instead of appending —
     * pressing SORT first makes "newest = last cell" reliable.
     */
    private fun sortStash(): Boolean {
        if (!backToLobby()) return false
        if (!tapAndWait(786, 996)) return false
        if (awaitForgeFrame("sort auction", 8000) { forgeMatch(it, "auction_title", 0.82) != null } == null) return false
        if (!tapAndWait(170, 278)) return false
        val sell = awaitForgeFrame("sort SELL", 8000) {
            forgeMatch(it, "auction_select", 0.80) != null && forgeMatch(it, "stash_sort", 0.80) != null
        }
        val sort = sell?.let { forgeMatch(it, "stash_sort", 0.80) }
        if (sort == null) {
            log("khong thay nut SORT — bo qua buoc sort")
            backToLobby()
            return false
        }
        if (!tapAndWait(sort.cx, sort.cy)) return false
        var drawer = awaitForgeFrame("sort crate selection", 8000, 2) {
            forgeMatch(it, "sort_drawer_main", 0.85) != null && forgeMatch(it, "sort_drawer_confirm", 0.85) != null
        } ?: return false
        fun mainStashSelected(screen: Bitmap): Boolean {
            var bright = 0
            val x0 = DisplayScaler.rightX(1225, screen.width)
            val x1 = DisplayScaler.rightX(1239, screen.width)
            for (y in 201..215) for (x in x0..x1) {
                if (x >= screen.width || y >= screen.height) continue
                val color = screen.getPixel(x, y)
                if ((Color.red(color) * 3 + Color.green(color) * 6 + Color.blue(color)) / 10 > 150) bright++
            }
            return bright >= 30
        }
        if (!mainStashSelected(drawer)) {
            if (!tapAndWait(rx(1232), 207)) return false
            drawer = awaitForgeFrame("sort Main Stash selected", 5000, 2) {
                forgeMatch(it, "sort_drawer_main", 0.85) != null && mainStashSelected(it)
            } ?: return false
        }
        saveShot("sort_crate_selection", drawer)
        val confirm = forgeMatch(drawer, "sort_drawer_confirm", 0.85) ?: return false
        if (!tapAndWait(confirm.cx, confirm.cy)) return false
        if (awaitForgeFrame("sort crate selection closed", 10000, 2) {
                forgeMatch(it, "sort_drawer_main", 0.85) == null &&
                    forgeMatch(it, "auction_select", 0.80) != null && forgeMatch(it, "stash_sort", 0.80) != null
            } == null || settledStash() == null) return false
        log("da xac nhan SORT kho Main Stash")
        if (!backToLobby()) return false
        return enterBlacksite()
    }

    /** Does the LIST form show the item whose icon we captured? (preview render match) */
    private fun formShowsItem(scr: Bitmap, icon: Bitmap): Boolean {
        // The form's preview render is SMALLER than the 190px ledger crop, so the
        // template has to be scaled down (a direct findIn would be rejected: the
        // template must fit inside the region). Measured 0.83 for the right item.
        val (px0, px1) = DisplayScaler.searchRangeX(LIST_PREVIEW[0], LIST_PREVIEW[2], scr.width)
        val m = Vision.findMultiScale(
            scr, icon, 0.55, px0, LIST_PREVIEW[1], px1, LIST_PREVIEW[3],
            floatArrayOf(0.55f, 0.7f, 0.85f, 1.0f)
        )
        val best = m?.score ?: 0.0
        log("form preview score=%.3f".format(best))
        return best >= 0.65
    }

    /**
     * Sell exactly ONE unit of the armor that was just collected.
     *
     * Identity = the icon captured at the OBTAINED popup (never "any armor").
     * Search upward from the bottom of the sorted stash, where the newly
     * collected item was appended, and confirm its preview before listing.
     * The LIST form opens with quantity 1 and the lowest market price already
     * filled, so nothing is edited here — only verified before pressing LIST.
     */
    fun sellArmorOnce(dryRun: Boolean): String {
        val card = facilities.first { it.name == "armor" }
        val iconFile = ledgerFile(card)
        if (!iconFile.exists()) return "chua co ledger icon cho armor"
        val icon = android.graphics.BitmapFactory.decodeFile(iconFile.absolutePath)
            ?: return "ledger icon khong doc duoc"
        var ownedStash: Bitmap? = null
        val heldFrames = mutableListOf<Bitmap>()
        try {
        if (!backToLobby()) return "khong ve duoc lobby"
        if (!tapAndWait(786, 996)) return "khong bam duoc AUCTION"
        if (awaitForgeFrame("sell auction", 8000) { forgeMatch(it, "auction_title", 0.82) != null } == null) {
            debugShot("sell_no_auction")
            backToLobby()
            return "khong vao duoc AUCTION"
        }
        if (!tapAndWait(170, 278)) return "khong bam duoc SELL"
        if (awaitForgeFrame("sell SELL", 8000) {
                forgeMatch(it, "auction_select", 0.80) != null && forgeMatch(it, "stash_sort", 0.80) != null
            } == null) {
            debugShot("sell_no_auction")
            backToLobby()
            return "khong vao duoc man SELL"
        }
        var scr = settledStash() ?: return "kho SELL chua on dinh"
        ownedStash = scr

        // The armor just collected was sorted to the END of the grid, so: jump to
        // the bottom (no matching while scrolling — the coarse match is expensive),
        // then walk UP a few pages and take the FIRST hit = the newest piece.
        var page = 0
        var sig = StashVision.signature(scr)
        var reachedBottom = false
        while (page < 22 && !stopRequested) {
            if (!dragAndWait(rx(1700), 850, rx(1700), 300, 600)) return "khong cuon duoc kho"
            val next = settledStash() ?: return "kho SELL chua dung sau cuon"
            val ns = StashVision.signature(next)
            recycle(scr)
            scr = next
            ownedStash = scr
            page++
            if (StashVision.sameWindow(sig, ns)) { reachedBottom = true; break }
            sig = ns
        }
        if (stopRequested) return "stopped"
        if (!reachedBottom) {
            log("sell: chua xac nhan duoc day kho sau $page lan cuon")
            backToLobby()
            return "chua xac nhan duoc day kho — khong ban"
        }
        var hit: Vision.Match? = null
        var foundPage = -1
        for (i in 0 until 4) {
            if (stopRequested) return "stopped"
            val matchingAt = android.os.SystemClock.elapsedRealtime()
            val m = Vision.findMultiScale(
                scr, icon, SELL_MIN_SCORE,
                DisplayScaler.rightX(1180, scr.width), 120,
                DisplayScaler.rightX(2280, scr.width), 1000, Vision.ARMOR_SCALES
            )
            log("sell: search page=$i elapsed=${android.os.SystemClock.elapsedRealtime() - matchingAt}ms match=${m?.score}")
            if (m != null) { hit = m; foundPage = i; break }
            if (i < 3) {
                if (!dragAndWait(rx(1700), 300, rx(1700), 850, 600)) return "khong cuon len duoc kho"
                val next = settledStash() ?: return "kho SELL chua dung sau cuon len"
                recycle(scr)
                scr = next
                ownedStash = scr
            }
        }
        if (hit == null) {
            debugShot("sell_not_found")
            log("sell: khong thay giap (cuon $page trang, nguong=$SELL_MIN_SCORE)")
            backToLobby()
            return "khong tim thay giap vua duc (nguong=$SELL_MIN_SCORE)"
        }
        log("sell: khop armor score=%.3f tai (%d,%d), cach day %d trang".format(hit.score, hit.cx, hit.cy, foundPage))
        recycle(scr)
        ownedStash = null
        if (!tapAndWait(hit.cx, hit.cy)) return "khong bam duoc o giap"

        // form must open, and it must show the item we captured
        val form = awaitForgeFrame("sell LIST form", 8000, stableFrames = 2) { forgeMatch(it, "btn_list", 0.85) != null }
        if (form == null) {
            debugShot("sell_no_form")
            backToLobby()
            return "khong mo duoc form LIST"
        }
        heldFrames.add(form)
        val listBtn = forgeMatch(form, "btn_list", 0.85) ?: return "khong thay nut LIST tren form"
        if (!formShowsItem(form, icon)) {
            debugShot("sell_wrong_item")
            log("sell: form khong dung mon — HUY")
            backToLobby()
            return "form khong dung mon — khong ban"
        }
        saveShot("sell_form_${currentAccount ?: "unknown"}", form)
        if (dryRun) {
            debugShot("sell_dryrun")
            log("DRY-RUN: dung truoc nut LIST (auto_sell=off)")
            backToLobby()
            return "dry-run OK (form dung mon, chua list)"
        }
        if (!tapAndWait(listBtn.cx, listBtn.cy)) return "khong bam duoc LIST"
        fun isListed(screen: Bitmap): Boolean = forgeMatch(screen, "auction_select", 0.80) != null &&
            forgeMatch(screen, "stash_sort", 0.80) != null && forgeMatch(screen, "btn_list", 0.85) == null
        val outcome = awaitForgeFrame("sell LIST result", 10000, stableFrames = 2) {
            isListed(it) || (forgeMatch(it, "btn_list", 0.85) != null && forgeMatch(it, "compliance_ok", 0.80) != null)
        }
        if (outcome != null) heldFrames.add(outcome)
        val confirmed = if (outcome != null && !isListed(outcome)) {
            val confirm = forgeMatch(outcome, "compliance_ok", 0.80)
            if (confirm != null && tapAndWait(confirm.cx, confirm.cy)) {
                log("sell: da bam OK xac nhan")
                awaitForgeFrame("sell after confirm", 10000, stableFrames = 2) { isListed(it) }
            } else null
        } else outcome
        if (confirmed != null) heldFrames.add(confirmed)
        val listed = confirmed != null && isListed(confirmed)
        if (listed) saveShot("sell_result_${currentAccount ?: "unknown"}", confirmed!!)
        if (!listed) debugShot("sell_confirm_unknown")
        log(if (listed) "sell: da LIST 1 armor" else "sell: form van mo sau LIST")
        backToLobby()
        return if (listed) "da list 1 armor" else "list khong xac nhan duoc"
        } finally {
            recycle(ownedStash)
            heldFrames.forEach { recycle(it) }
            recycle(icon)
        }
    }

    fun sellForTest(name: String, accountLabel: String? = null): String {
        if (name != "armor") return "chi ho tro ban giap (armor)"
        if (stopRequested) return "stopped"
        if (busy || running) return "already running"
        busy = true
        running = true
        holdScreen()
        var sessionReady = false
        val autoDisabledLabels = mutableListOf<String>()
        try {
            if (!bringUpAndLogin(accountLabel)) return "khong mo duoc game/lobby"
            sessionReady = true
            val prefs = svc.getSharedPreferences("fbot_accounts", android.content.Context.MODE_PRIVATE)
            val res = sellArmorOnce(dryRun = !prefs.getBoolean("auto_sell", false))
            if (backToLobby()) log("sell: session retained in lobby")
            return res
        } finally {
            if (sessionReady) closeGameAfterWork()
            releaseScreen()
            targetAccount = null
            running = false
            busy = false
        }
    }

    /** Active window ownership; a missing accessibility root is an unknown observation. */
    private fun foregroundPackage(): String? {
        val root = svc.rootInActiveWindow ?: return null
        return try { root.packageName?.toString() } finally { root.recycle() }
    }

    /**
     * Finalize the current account session according to the Skin Scan policy and cleanly terminate the game:
     * - Retain session ONLY for `skin_account` while `skin_enabled == true` (and account is enabled & not paused).
     * - Log out to the Login screen for every other account (and for `skin_account` when `skin_enabled == false`).
     * - Exit the game cleanly via Delta Force's native "Exit the game? -> OK" dialog (with HOME + kill fallback)
     *   so the process does not linger alive in RAM and reconnect in the background.
     */
    private fun closeGameAfterWork(): Boolean {
        val ctx = svc.applicationContext
        fun failed(reason: String): Boolean {
            log("game stop failed: $reason")
            CraftEventLog.record(ctx, "game_stop_failed", currentAccount, null, "reason" to reason)
            return false
        }
        try {
            if (loginVerificationRequired(currentAccount)) return false
            if (stopRequested) {
                currentAccount?.let { AccountsStore.setRetainedSessionAccount(ctx, it) }
                return false
            }
            if (foregroundPackage() != "com.garena.game.df") {
                log("game stop skipped: game is not foreground")
                return false
            }

            // Stage A: Session Policy (logout unless retained skin-scan account with Skin Scan ON)
            val preScr = screenshot()
            val alreadyAtLogin = try {
                preScr != null && (providerLoginVisible(preScr) || loginFormVisible() ||
                    matchOn(preScr, "match_elsewhere_title", 0.85) != null)
            } finally { recycle(preScr) }

            if (alreadyAtLogin) {
                AccountsStore.setRetainedSessionAccount(ctx, "")
                currentAccount = null
                log("game stop: dang o man login — khong con session")
            } else {
                val atLobby = backToLobby()
                if (!atLobby) {
                    val scr = screenshot()
                    val onLoginOrMatchModal = try {
                        scr != null && (providerLoginVisible(scr) || loginFormVisible() ||
                            matchOn(scr, "match_elsewhere_title", 0.85) != null)
                    } finally { recycle(scr) }
                    if (!onLoginOrMatchModal) return failed("lobby not reached")
                    AccountsStore.setRetainedSessionAccount(ctx, "")
                    currentAccount = null
                    log("game stop: dang o man login/popup — thoat game luon")
                } else {
                    if (currentAccount == null) {
                        identifyLobbySession()
                    }
                    val sessionAcc = currentAccount
                    val retain = AccountsStore.shouldRetainSession(ctx, sessionAcc)
                    if (retain && !sessionAcc.isNullOrBlank()) {
                        AccountsStore.setRetainedSessionAccount(ctx, sessionAcc)
                        log("session: giu phien $sessionAcc (scan skin dang bat)")
                        CraftEventLog.record(ctx, "account_session_retained", sessionAcc, null,
                            "reason" to "skin_scan_enabled")
                    } else {
                        log("session: dang xuat ${sessionAcc ?: "unknown"} ve man login (skin_enabled=${AccountsStore.skinEnabled(ctx)})")
                        if (openSettingsLogout()) {
                            AccountsStore.setRetainedSessionAccount(ctx, "")
                            log("session: da dang xuat ${sessionAcc ?: "unknown"} thanh cong")
                            CraftEventLog.record(ctx, "account_session_logged_out", sessionAcc, null)
                        } else {
                            // Keep retained marker so the guard protects this account if logout failed.
                            if (!sessionAcc.isNullOrBlank()) {
                                AccountsStore.setRetainedSessionAccount(ctx, sessionAcc)
                            }
                            log("session: dang xuat that bai — van giu bao ve retained session cho ${sessionAcc ?: "unknown"}")
                            CraftEventLog.record(ctx, "account_session_logout_failed", sessionAcc, null)
                        }
                    }
                }
            }
            if (stopRequested) return false

            // Stage B: Cleanly terminate com.garena.game.df process
            val ok = exitGameProcess()
            currentAccount = null
            return ok
        } catch (e: Exception) {
            return failed("${e.javaClass.simpleName}: ${e.message}")
        }
    }

    /**
     * Trigger Delta Force's native "Exit the game? -> OK" dialog (closes sockets & terminates process
     * across Android 11-16 on all OEMs), falling back to HOME + killBackgroundProcesses if needed.
     */
    private fun exitGameProcess(): Boolean {
        val ctx = svc.applicationContext
        var exitedViaDialog = false
        for (attempt in 0 until 3) {
            if (stopRequested || loginVerificationRequired(currentAccount)) return false
            if (foregroundPackage() != "com.garena.game.df") {
                exitedViaDialog = true
                break
            }
            // Check if Exit popup is already visible, otherwise press BACK to raise it
            var popupScr = screenshotOnce()
            var okMatch = try {
                if (popupScr != null && matchOn(popupScr, "exit_title", 0.80) != null) {
                    matchOn(popupScr, "compliance_ok", 0.80)
                } else null
            } finally { recycle(popupScr) }

            if (okMatch == null) {
                back()
                val waitDeadline = android.os.SystemClock.elapsedRealtime() + 4000L
                while (!stopRequested && android.os.SystemClock.elapsedRealtime() < waitDeadline) {
                    if (foregroundPackage() != "com.garena.game.df") {
                        exitedViaDialog = true
                        break
                    }
                    val s = screenshotOnce()
                    okMatch = try {
                        if (s != null && matchOn(s, "exit_title", 0.80) != null) {
                            matchOn(s, "compliance_ok", 0.80)
                        } else null
                    } finally { recycle(s) }
                    if (okMatch != null) break
                    sleep(400)
                }
            }
            if (exitedViaDialog) break
            if (okMatch != null) {
                log("game exit: thay popup Exit the game — bam OK (${okMatch.cx},${okMatch.cy})")
                tapAndWait(okMatch.cx, okMatch.cy)
                val leaveDeadline = android.os.SystemClock.elapsedRealtime() + 8000L
                while (!stopRequested && android.os.SystemClock.elapsedRealtime() < leaveDeadline) {
                    if (foregroundPackage() != "com.garena.game.df") {
                        exitedViaDialog = true
                        break
                    }
                    sleep(400)
                }
                if (exitedViaDialog) break
            }
        }

        if (exitedViaDialog) {
            log("game exited cleanly via native Exit dialog")
            CraftEventLog.record(ctx, "game_exited_via_dialog", currentAccount, null,
                "packageName" to "com.garena.game.df", "androidSdk" to android.os.Build.VERSION.SDK_INT)
            sleep(1200)
            tryKillBackgroundGame(ctx)
            return true
        }

        // Fallback: return to HOME and request native background stop
        if (!svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME)) {
            log("game stop failed: HOME rejected")
            return false
        }
        val deadline = android.os.SystemClock.elapsedRealtime() + 5000L
        var stable = 0
        while (!stopRequested && android.os.SystemClock.elapsedRealtime() < deadline) {
            val active = foregroundPackage()
            stable = if (active != null && active != "com.garena.game.df") stable + 1 else 0
            if (stable >= 2) {
                sleep(1200)
                if (stopRequested || loginVerificationRequired(currentAccount)) return false
                tryKillBackgroundGame(ctx)
                log("game background process stop requested by native Android API (fallback)")
                CraftEventLog.record(ctx, "game_process_stop_requested", currentAccount, null,
                    "packageName" to "com.garena.game.df", "androidSdk" to android.os.Build.VERSION.SDK_INT)
                return true
            }
            sleep(350)
        }
        return false
    }

    private fun tryKillBackgroundGame(ctx: android.content.Context) {
        if (android.os.Build.VERSION.SDK_INT >= 34) return
        if (svc.checkSelfPermission(android.Manifest.permission.KILL_BACKGROUND_PROCESSES) !=
            android.content.pm.PackageManager.PERMISSION_GRANTED) return
        try {
            val manager = svc.getSystemService(android.content.Context.ACTIVITY_SERVICE) as android.app.ActivityManager
            manager.killBackgroundProcesses("com.garena.game.df")
        } catch (_: Exception) {}
    }

    /** Close the current game without logging out, crafting, scanning or changing the schedule. */
    fun closeGameNow(): String {
        if (stopRequested) return "stopped"
        if (busy || running) return "already running"
        busy = true
        running = true
        holdScreen()
        try {
            return if (closeGameAfterWork()) "ok, game background stop requested" else "game stop failed or skipped"
        } finally {
            releaseScreen()
            targetAccount = null
            running = false
            busy = false
        }
    }

    /** Back out of nested screens until both lobby controls are visible (max 4 backs). */
    private fun backToLobby(): Boolean {
        for (i in 0 until 4) {
            if (stopRequested) return false
            val screen = screenshot() ?: return false
            val inLobby = try { lobbyVisible(screen) } finally { recycle(screen) }
            if (inLobby) return true
            back()
            val frame = awaitForgeFrame("back to lobby", 3000) { lobbyVisible(it) }
            val returned = frame != null
            recycle(frame)
            if (returned) return true
        }
        return false
    }

    /** Legacy entry point: only armor is sold now. */
    fun sellCollected(card: Facility): String {
        if (card.name != "armor") return "chi ban giap"
        val prefs = svc.getSharedPreferences("fbot_accounts", android.content.Context.MODE_PRIVATE)
        return sellArmorOnce(dryRun = !prefs.getBoolean("auto_sell", false))
    }

    /** Go to the black site from the lobby (tab is anchored, no blind coordinates). */
    private fun enterBlacksite(): Boolean {
        val tab = find("bs_tab", 0.85) ?: return false
        tap(tab.cx, tab.cy)
        return waitAnchor("bs_enter", 20000, 0.85) != null
    }

    // ---------------- skin market scan (28 min, serialized with crafting) ----------------

    /** Wait for a single gesture to finish; timeout never dispatches a second gesture. */
    private fun awaitGesture(gesture: GestureDescription, timeoutMs: Long): Boolean {
        if (stopRequested) return false
        val done = java.util.concurrent.CountDownLatch(1)
        var completed = false
        if (!svc.dispatchGesture(gesture, object : AccessibilityService.GestureResultCallback() {
                override fun onCompleted(gestureDescription: GestureDescription) {
                    completed = true
                    done.countDown()
                }
                override fun onCancelled(gestureDescription: GestureDescription) { done.countDown() }
            }, android.os.Handler(android.os.Looper.getMainLooper()))) return false
        val deadline = android.os.SystemClock.elapsedRealtime() + timeoutMs
        while (!stopRequested && android.os.SystemClock.elapsedRealtime() < deadline) {
            if (done.await(100, java.util.concurrent.TimeUnit.MILLISECONDS)) return completed
        }
        return false
    }

    private fun tapAndWait(x: Int, y: Int, durationMs: Long = 60L): Boolean {
        val (px, py) = DisplayScaler.toPhysical(x, y, activeSpace())
        val path = android.graphics.Path().apply { moveTo(px, py) }
        return awaitGesture(GestureDescription.Builder().addStroke(
            GestureDescription.StrokeDescription(path, 0, durationMs.coerceIn(50L, 20000L))
        ).build(), 3000L)
    }

    /** Tap physical screen pixels directly (e.g. AccessibilityNodeInfo.getBoundsInScreen). */
    private fun tapAndWaitPhysical(x: Int, y: Int, durationMs: Long = 60L): Boolean {
        val path = android.graphics.Path().apply { moveTo(x.toFloat(), y.toFloat()) }
        return awaitGesture(GestureDescription.Builder().addStroke(
            GestureDescription.StrokeDescription(path, 0, durationMs.coerceIn(50L, 20000L))
        ).build(), 3000L)
    }

    /** Select a single collection tier and confirm each checkbox before proceeding. */
    private fun applyCollectionTier(tier: Int): Boolean {
        if (!tapAndWait(CRATE_FILTER[0], CRATE_FILTER[1])) return false
        sleep(900)
        var filter = screenshot() ?: return false
        try {
        val tierXs = intArrayOf(cx(TIER_FIRST[0]), cx(989), cx(1348), cx(1707))
        fun hits(screen: Bitmap, x: Int): Int {
            var hits = 0
            for (y in 475..485) for (xx in x - 5..x + 5) {
                val c = screen.getPixel(xx, y)
                if (minOf(Color.red(c), Color.green(c), Color.blue(c)) > 150) hits++
            }
            return hits
        }
        fun selected(screen: Bitmap, x: Int): Boolean = hits(screen, x) >= 80
        fun counts(screen: Bitmap): String = tierXs.joinToString { hits(screen, it).toString() }
        fun awaitState(label: String, matches: (Bitmap) -> Boolean, timeoutMs: Long = 2500L): Bitmap? {
            val deadline = android.os.SystemClock.elapsedRealtime() + timeoutMs
            var stable = 0
            var last: Bitmap? = null
            while (!stopRequested && android.os.SystemClock.elapsedRealtime() < deadline) {
                val screen = screenshotOnce()
                if (screen != null) {
                    recycle(last)
                    last = screen
                    stable = if (matches(screen)) stable + 1 else 0
                    if (stable >= 2) {
                        log("collection: $label confirmed hits=[${counts(screen)}]")
                        return screen
                    }
                } else stable = 0
                sleep(350)
            }
            log("collection: $label timeout hits=[${last?.let { counts(it) } ?: "no frame"}]")
            return last
        }
        val tierLabel = if (tier == 5) "V" else "IV"
        val evidenceName = "collection_tier_${tierLabel.lowercase()}"
        log("collection: before hits=[${counts(filter)}]")
        for ((index, x) in tierXs.withIndex()) {
            val wanted = 5 - index == tier
            var attempts = 0
            while (selected(filter, x) != wanted && attempts < 3) {
                attempts++
                log("collection: tap tier=${5 - index} selected=$wanted attempt=$attempts")
                if (!tapAndWait(x, TIER_FIRST[1], 180L)) return false
                val updated = awaitState("tier=${5 - index} selected=$wanted attempt=$attempts", { selected(it, x) == wanted })
                    ?: return false
                recycle(filter)
                filter = updated
            }
            if (selected(filter, x) != wanted) {
                log("collection: tier=${5 - index} did not reach selected=$wanted after $attempts taps hits=[${counts(filter)}]")
                saveShot("${evidenceName}_timeout", filter)
                return false
            }
        }
        val confirmed = awaitState("only Tier $tierLabel", { screen ->
            tierXs.withIndex().all { (index, x) -> selected(screen, x) == (5 - index == tier) }
        }) ?: return false
        try {
            if (tierXs.withIndex().any { (index, x) -> selected(confirmed, x) != (5 - index == tier) }) {
                log("collection: only Tier $tierLabel mismatch hits=[${counts(confirmed)}]")
                saveShot("${evidenceName}_timeout", confirmed)
                return false
            }
            saveShot(evidenceName, confirmed)
        } finally {
            recycle(confirmed)
        }
        if (!tapAndWait(cx(TIER_OK[0]), TIER_OK[1])) return false
        sleep(1200)
        log("skin COLLECTION_FILTER Tier=$tierLabel")
        return true
        } finally {
            recycle(filter)
        }
    }

    /** Open MARKET -> Collection and apply tier V before observing list rows. */
    private fun openCrateList(): Boolean {
        if (stopRequested) return false
        if (!backToLobby()) return false
        if (stopRequested) return false
        tap(cx(MARKET_TAB[0]), MARKET_TAB[1]); sleep(4500)
        val scr = screenshot() ?: return false
        val isMarket = try { identify(scr) == "market" } finally { recycle(scr) }
        if (!isMarket) { debugShot("skin_no_market"); back(); sleep(1500); return false }
        // market sidebar: 1 MANDELBRICK, 2 SKIN list, 3 CHARM. The SKIN list is a
        // vertical list of the tier-V skins; tapping a row then PURCHASE opens its
        // marketplace listings.
        val ctx = svc.applicationContext
        if (!tap(CRATE_TILE[0], CRATE_TILE[1])) return false
        sleep(2600)
        if (!applyCollectionTier(5)) return false
        val deadline = android.os.SystemClock.elapsedRealtime() + 6000L
        while (!stopRequested && android.os.SystemClock.elapsedRealtime() < deadline) {
            val s2 = screenshot() ?: continue
            val rows = SkinCode.visibleRows(ctx, s2)
            if (rows.size >= 3) { recycle(s2); return true }
            recycle(s2)
            sleep(250)
        }
        log("skin list: het thoi gian cho dong sau mot lan tap")
        debugShot("skin_no_list")
        return false
    }

    /**
     * Diagnostic: open a listing and capture what each candidate filter control
     * does, so the real coordinates can be read off the screenshots.
     */
    fun filterProbe(): String {
        holdScreen()
        try {
            if (!openCrateList()) return "khong mo duoc crate"
            val sc = screenshot() ?: return "no screen"
            val rows = SkinCode.visibleRows(svc.applicationContext, sc)
            if (rows.isEmpty()) return "khong thay dong"
            tap(SKIN_LIST_X, rows[0].first + 90); sleep(1500)
            tap(rx(BUY_BTN[0]), BUY_BTN[1]); sleep(3500)
            val s1 = screenshot() ?: return "no listing"
            saveShot("probe_0_listing", s1)
            log("probe: listing=" + identify(s1))
            screenshot()?.let { saveShot("p0_before", it) }
            tap(542, 132); sleep(2200)              // FILTER panel
            tap(1996, 451); sleep(900)              // Elite
            tap(1972, 980); sleep(2200)             // CONFIRM
            tap(1030, 128); sleep(1600)             // visibility dropdown
            screenshot()?.let { saveShot("p1_vis", it) }
            tap(722, 296); sleep(1600)              // Displayed Only
            tap(1470, 129); sleep(1600)             // sort dropdown
            screenshot()?.let { saveShot("p2_sort", it) }
            tap(1200, 426); sleep(2200)             // Price up
            screenshot()?.let { saveShot("p3_after", it) }
            return "da ap filter 3 buoc"
        } finally {
            releaseScreen()
        }
    }

    /**
     * Rarity = Elite, then the visibility menu = Displayed Only, then sort = Price
     * ascending. Coordinates measured from screenshots on 2026-11-08:
     *   FILTER panel opens at (542,132); "Elite" (1910,451); CONFIRM (1972,980)
     *   visibility chevron (390,132); "Displayed Only" (722,282)
     *   sort chevron (1470,129); "Price up" (649,449)
     * Sorting by price is essential: a skin can have 70-80 listings and only the
     * cheapest on page 1 matters.
     */
    /** Small grayscale fingerprint of the sort dropdown label, for change detection. */
    private fun sortLabelSig(scr: Bitmap): IntArray? {
        return try {
            val crop = Bitmap.createBitmap(scr, 1090, 104, 440, 44)
            val small = Bitmap.createScaledBitmap(crop, 64, 12, true)
            val px = IntArray(64 * 12)
            small.getPixels(px, 0, 64, 0, 0, 64, 12)
            px
        } catch (e: Exception) { null }
    }

    private fun sigDiff(a: IntArray?, b: IntArray?): Double {
        if (a == null || b == null || a.size != b.size) return 0.0
        var sum = 0.0
        for (i in a.indices) {
            val g1 = (Color.red(a[i]) + Color.green(a[i]) + Color.blue(a[i])) / 3
            val g2 = (Color.red(b[i]) + Color.green(b[i]) + Color.blue(b[i])) / 3
            sum += Math.abs(g1 - g2)
        }
        return sum / a.size
    }

    private fun applyListingFilters(): Boolean {
        // fixed controls, fixed coordinates — no OCR/verification needed:
        //   FILTER drawer -> Elite checkbox -> CONFIRM
        //   visibility dropdown -> Displayed Only
        //   sort dropdown -> Price up
        val steps = arrayOf(
            intArrayOf(542, 132, 2000),         // open the FILTER drawer
            intArrayOf(rx(1996), 451, 800),     // RARITY = Elite
            intArrayOf(rx(1972), 980, 2000),    // CONFIRM
            intArrayOf(1030, 128, 1400),        // visibility dropdown
            intArrayOf(722, 296, 1400),         // Displayed Only
            intArrayOf(1470, 129, 1400),        // sort dropdown
            intArrayOf(1200, 426, 1800)         // Price up
        )
        for (step in steps) {
            if (stopRequested || !tap(step[0], step[1])) return false
            val deadline = android.os.SystemClock.elapsedRealtime() + step[2]
            while (!stopRequested && android.os.SystemClock.elapsedRealtime() < deadline) sleep(100)
            if (stopRequested) return false
        }
        return true
    }

    /** Cheap listings on the visible 6 cells: (price, cropped cell image). */
    /** price, grade letter ("S"/"A"/…), cell image */
    private fun readCheapCells(scr: Bitmap, maxPrice: Int = SkinData.REPORT_PRICE, observations: org.json.JSONArray? = null): List<SkinCell> {
        // only the landscape listing grid is valid here; a transition frame in
        // portrait would make every crop out of bounds (crash on 2026-11-05)
        if (scr.width < 1600 || scr.height < 1000) return emptyList()
        val out = mutableListOf<SkinCell>()
        val ctx = svc.applicationContext
        val cols = listOf(GRID_COLS[0] to GRID_COLS[1], GRID_COLS[2] to GRID_COLS[3])
        val rows = listOf(
            GRID_ROWS[0] to GRID_ROWS[1],
            GRID_ROWS[2] to GRID_ROWS[3],
            GRID_ROWS[4] to GRID_ROWS[5]
        )
        for ((cx0, cx1) in cols) for ((cy0, cy1) in rows) {
            // Read the complete price group while keeping the selected card's white border outside.
            val tPrice0 = System.nanoTime()
            // Include the full price and coin gap; MarketPriceOCR isolates the final digit group.
            val px1 = minOf(scr.width - 1, cx1 - 4)
            val price = MarketPriceOCR.read(
                ctx, scr, cx1 - 150, cy1 - 64, px1, cy1 - 14
            )
            observations?.put(org.json.JSONObject()
                .put("column", if (cx0 == GRID_COLS[0]) 1 else 2)
                .put("row", rows.indexOf(cy0 to cy1) + 1)
                .put("price", price ?: org.json.JSONObject.NULL)
                .put("readLimit", maxPrice))
            if (price == null) continue
            // the game never allows a listing below 2,050 — a smaller number is a
            // truncated read, drop it instead of alerting a wrong price
            if (price < 2000) continue
            val priceMs = (System.nanoTime() - tPrice0) / 1_000_000.0
            // The caller reads up to the larger threshold, then evaluates alert/report independently.
            if (price >= maxPrice) continue
            val cell = try {
                val cw = minOf(scr.width - cx0 - 4, (cx1 - cx0) - 8 + 16)
                Bitmap.createBitmap(scr, cx0 + 4, cy0 + 4, cw, (cy1 - cy0) - 8)
            } catch (e: Exception) {
                continue
            }
            val gb = SkinGrade.gradeBox(cx0, cx1, cy1)
            val tGrade0 = System.nanoTime()
            val grade = try {
                val g = Bitmap.createBitmap(scr, gb[0], gb[1], gb[2] - gb[0], gb[3] - gb[1])
                try { MarketGradeOCR.read(ctx, g) } finally { recycle(g) }
            } catch (e: Exception) { "?" }
            val gradeMs = (System.nanoTime() - tGrade0) / 1_000_000.0
            log("cell $price: doc gia %.1f ms, doc hang %.1f ms (grade=%s)".format(priceMs, gradeMs, grade))
            out.add(SkinCell(price, grade, cell, cx0, cy0, cx1, cy1))
        }
        return out
    }

    private fun selectedSkinCell(screen: Bitmap, cell: SkinCell): Boolean {
        val x0 = cell.left - 2
        val x1 = cell.left + 8
        val y0 = cell.top + 12
        val y1 = cell.bottom - 12
        if (x0 < 0 || x1 > screen.width || y0 < 0 || y1 > screen.height) return false
        var previousLine = false
        // The two columns render their border at slightly different offsets.
        // Two adjacent long white lines identify the frame without accepting gun highlights.
        for (x in x0 until x1) {
            var bright = 0
            for (y in y0 until y1) {
                val color = screen.getPixel(x, y)
                val red = Color.red(color); val green = Color.green(color); val blue = Color.blue(color)
                if (minOf(red, green, blue) > 205 && maxOf(red, green, blue) - minOf(red, green, blue) < 40) bright++
            }
            val line = bright >= (y1 - y0) * 3 / 4
            if (line && previousLine) return true
            previousLine = line
        }
        return false
    }

    /** Select and favorite an eligible listing, then read its unlock time from its detail panel. */
    private fun availableAt(cell: SkinCell, code: String): Long? {
        if (!tapAndWait((cell.left + cell.right) / 2, (cell.top + cell.bottom) / 2, 160L)) return null
        val ctx = svc.applicationContext
        val deadline = android.os.SystemClock.elapsedRealtime() + 7000L
        var previousRemaining: Long? = null
        var stableRemaining = 0
        var stableAvailableNow = 0
        var favoriteHandled = !svc.getSharedPreferences("fbot_accounts", android.content.Context.MODE_PRIVATE)
            .getBoolean("skin_add_favorites", false)
        while (!stopRequested && android.os.SystemClock.elapsedRealtime() < deadline) {
            val screen = screenshotOnce()
            if (screen != null) {
                try {
                    if (selectedSkinCell(screen, cell)) {
                        if (!favoriteHandled) {
                            if (!tapAndWait(2170, 205, 160L)) return null
                            favoriteHandled = true
                            log("skin FAVORITE code=$code price=${cell.price}")
                            sleep(250)
                            continue
                        }
                        val remaining = MarketAvailabilityOCR.readRemainingSeconds(ctx, screen)
                        if (remaining != null) {
                            stableAvailableNow = 0
                            stableRemaining = if (previousRemaining != null &&
                                (remaining == previousRemaining || remaining == previousRemaining - 1)
                            ) stableRemaining + 1 else 1
                            previousRemaining = remaining
                            if (stableRemaining >= 2) {
                                val available = System.currentTimeMillis() + remaining * 1000L
                                log("skin AVAILABLE code=$code remaining=${remaining}s availableAt=$available")
                                saveShot("skin_detail_${code}_${cell.price}", screen)
                                return available
                            }
                        } else if (MarketAvailabilityOCR.isAvailableNow(screen)) {
                            stableAvailableNow++
                            stableRemaining = 0
                            previousRemaining = null
                            if (stableAvailableNow >= 2) {
                                val available = System.currentTimeMillis()
                                log("skin AVAILABLE code=$code already displayed availableAt=$available")
                                saveShot("skin_detail_${code}_${cell.price}", screen)
                                return available
                            }
                        } else {
                            stableAvailableNow = 0
                            stableRemaining = 0
                            previousRemaining = null
                        }
                    } else {
                        stableAvailableNow = 0
                        stableRemaining = 0
                        previousRemaining = null
                    }
                } finally {
                    recycle(screen)
                }
            }
            sleep(300)
        }
        log("skin AVAILABLE_OCR_FAILED code=$code")
        return null
    }



    /**
     * Calibration: open the crate list, then repeat [swipeFromY]->[swipeToY] and tap
     * the FIRST row after each swipe, printing how many DISTINCT skins appear.
     * Tells exactly how far a swipe moves the list (the list snaps, so a fling can
     * jump back and the scan ends up cycling inside a window).
     */
    fun calibrateScroll(steps: Int = 8, fromY: Int = 800, toY: Int = 460, dur: Int = 1200): String {
        holdScreen()
        try {
            if (!bringUpAndLogin()) return "khong mo duoc game/lobby"
            if (!openCrateList()) return "khong mo duoc DELUXE CRATE"
            val sb = StringBuilder()
            val seen = mutableListOf<DoubleArray>()
            var lastKey = ""
            for (i in 0 until steps) {
                tap(SKIN_LIST_X, SKIN_ROW_Y0); sleep(2400)
                val sc = screenshot()
                val v = if (sc != null) SkinIdentity.titleVector(sc) else null
                var idx = -1
                if (v != null) {
                    for ((k, old) in seen.withIndex()) {
                        if (SkinIdentity.similarity(v, old) > 0.985) { idx = k; break }
                    }
                    if (idx < 0) { seen.add(v); idx = seen.size - 1 }
                }
                sb.append("buoc ").append(i).append(": skin #").append(idx).append("\n")
                swipe(380, fromY, 380, toY, dur)
                sleep(900)
            }
            backToLobby()
            return sb.append("=> ").append(seen.size).append(" skin khac nhau sau ").append(steps).append(" buoc").toString()
        } finally {
            releaseScreen()
        }
    }

    /**
     * Tap one row of the crate list, open its listing grid, identify the skin and
     * record every price. Returns "new", "repeat", "empty" or "fail".
     */
    private fun scanSkinRow(y: Int, seenKeys: MutableSet<String>, tag: String): String {
        if (stopRequested) return "fail"
        // Tap the row, then VERIFY the crate screen really shows a different skin:
        // the fling does not always move the list (or bounces back), and opening the
        // same skin twice used to burn 40 s and hide the tail of the list.
        var moved = false
        for (attempt in 0 until 3) {
            tap(SKIN_LIST_X, y); sleep(2600)
            val sc = screenshot()
            val v = if (sc != null) SkinIdentity.titleVector(sc) else null
            if (v != null) {
                val same = SkinIdentity.similarity(v, lastTitleVec) > 0.985
                if (!same) {
                    lastTitleVec = v
                    moved = true
                    break
                }
                log("skin: khong doi khẩu ($tag) — cuon lai")
            }
            swipe(380, 900, 380, 300, 650)
            sleep(900)
        }
        if (!moved) {
            log("skin: danh sach khong cuon duoc ($tag) — bo qua")
            return "fail"
        }
        tap(rx(BUY_BTN[0]), BUY_BTN[1]); sleep(4500)
        val s2 = screenshot() ?: return "fail"
        if (identify(s2) != "purchase") {
            debugShot("skin_no_purchase_$tag")
            log("skin: khong mo duoc listing ($tag)")
            back(); sleep(2000)
            return "fail"
        }
        skinsTapped++
        applyListingFilters()
        val s3 = screenshot()
        if (s3 == null) { back(); sleep(2000); return "fail" }
        val strip = SkinIdentity.cropStrip(s3)
        val skinKey = if (strip != null) SkinIdentity.identify(svc.applicationContext, strip) else "0"
        val limits = SkinLimits.forSkin(svc.applicationContext, skinKey)
        val isNew = skinKey != "0" && seenKeys.add(skinKey)
        if (skinKey != "0" && !isNew) log("skin: lap lai #$skinKey ($tag)")
        val skinName = SkinData.names(svc.applicationContext)[skinKey] ?: "Skin #$skinKey"
        val occurrenceRunId = System.currentTimeMillis()
        for (cell in readCheapCells(s3, limits.readLimit)) {
            val (price, grade, img) = cell
            try {
                val account = currentAccount ?: "?"
                val cellId = "${cell.left}_${cell.top}"
                val key = SkinAlertDelivery.key(account, skinKey, grade, price, occurrenceRunId, cellId)
                if (price < limits.report || limits.isAlertEligible(price, grade)) {
                    SkinData.append(svc.applicationContext, account, skinKey, price, grade, limits.readLimit, key)
                }
                val alertLimit = limits.alertFor(grade) ?: continue
                if (!limits.isAlertEligible(price, grade)) continue
                val availability = if (SkinAlertDelivery.hasAttempt(svc.applicationContext, key)) null
                    else availableAt(cell, skinKey) ?: return "fail"
                val candidate = SkinAlertDelivery.Candidate(skinKey, price, grade, account, alertLimit,
                    occurrenceRunId, "legacy_${skinKey}_$price.png", availability, occurrenceRunId, cellId)
                val delivery = SkinAlertDelivery.send(svc.applicationContext, candidate, toPng(img))
                if (delivery == SkinAlertDelivery.Result.QUEUED) alertsSent++
                log("skin#$skinKey ($skinName) Elite $grade gia $price limit=$alertLimit -> telegram=$delivery")
                if (delivery == SkinAlertDelivery.Result.FAILED) log("skin alert queue failed; see daily delivery status")
            } finally { recycle(img) }
        }
        back(); sleep(2200)
        return when {
            skinKey == "0" -> "empty"
            isNew -> "new"
            else -> "repeat"
        }
    }

    /**
     * Scan the tier-V skin list: for each skin open its listings, filter
     * Superior + Displayed Only + Price ascending, and Telegram the cheap cells.
     * Read-only in game terms — never buys anything.
     */
    /** Run one skin-list drag to completion; never dispatch overlapping gestures. */
    private fun skinDrag(fromY: Int, toY: Int, durationMs: Int): Boolean {
        if (stopRequested) return false
        val done = java.util.concurrent.CountDownLatch(1)
        var completed = false
        val sp = activeSpace()
        val (px1, py1) = DisplayScaler.toPhysical(380, fromY, sp)
        val (px2, py2) = DisplayScaler.toPhysical(380, toY, sp)
        val path = android.graphics.Path().apply {
            moveTo(px1, py1)
            lineTo(px2, py2)
        }
        val accepted = svc.dispatchGesture(
            GestureDescription.Builder().addStroke(
                GestureDescription.StrokeDescription(path, 0, durationMs.toLong())
            ).build(),
            object : AccessibilityService.GestureResultCallback() {
                override fun onCompleted(gestureDescription: GestureDescription) {
                    completed = true
                    done.countDown()
                }
                override fun onCancelled(gestureDescription: GestureDescription) { done.countDown() }
            }, android.os.Handler(android.os.Looper.getMainLooper())
        )
        if (!accepted) return false
        val deadline = android.os.SystemClock.elapsedRealtime() + durationMs + 3000L
        while (!stopRequested && android.os.SystemClock.elapsedRealtime() < deadline) {
            if (done.await(100, java.util.concurrent.TimeUnit.MILLISECONDS)) return completed
        }
        return false
    }

    /** Observe two settled list frames, ignoring the animated preview outside the list. */
    private fun settledSkinList(timeoutMs: Long = 6000, stableForMs: Long = 500, tierIv: Boolean = false): Pair<Bitmap, List<SkinListVision.Row>>? {
        val deadline = android.os.SystemClock.elapsedRealtime() + timeoutMs
        var previous: List<SkinListVision.Row>? = null
        var stableSince = 0L
        while (!stopRequested && android.os.SystemClock.elapsedRealtime() < deadline) {
            val screen = screenshot() ?: return null
            val rows = SkinListVision.rows(screen, tierIv)
            if (rows.size >= 2 && previous?.let { SkinListVision.sameWindow(it, rows) } == true) {
                if (stableSince == 0L) stableSince = android.os.SystemClock.elapsedRealtime()
                if (android.os.SystemClock.elapsedRealtime() - stableSince >= stableForMs) return screen to rows
            } else {
                stableSince = 0L
            }
            previous = rows
            recycle(screen)
            sleep(180)
        }
        return null
    }

    /** Return to the actual list boundary, stopping when a completed drag no longer moves it. */
    private fun skinListAtTop(tierIv: Boolean = false): Pair<Bitmap, List<SkinListVision.Row>>? {
        var frame = settledSkinList(tierIv = tierIv) ?: return null
        for (attempt in 0 until 12) {
            if (!skinDrag(380, 820, 900)) { recycle(frame.first); return null }
            val next = settledSkinList(stableForMs = 1200, tierIv = tierIv) ?: run { recycle(frame.first); return null }
            if (SkinListVision.sameWindow(frame.second, next.second)) { recycle(frame.first); return next }
            recycle(frame.first)
            frame = next
        }
        recycle(frame.first)
        return null
    }

    /** Tier IV puts Price up on the second sort option and uses Condition on every card. */
    private fun applyTierIvListingFilters(): Bitmap? {
        val ctx = svc.applicationContext
        if (!tapAndWait(1030, 128)) return null
        sleep(550)
        if (!tapAndWait(722, 296)) return null
        val displayed = awaitForgeFrame("Tier IV Displayed Only", 8000, 2) {
            TierIvMarketVision.displayedOnly(ctx, it) &&
                (TierIvMarketVision.slots(it).isNotEmpty() || TierIvMarketVision.emptyMarket(ctx, it))
        } ?: return null
        if (TierIvMarketVision.emptyMarket(ctx, displayed) || TierIvMarketVision.filtersApplied(ctx, displayed)) return displayed
        recycle(displayed)
        repeat(2) {
            if (!tapAndWait(1470, 129)) return null
            val menu = awaitForgeFrame("Tier IV sort menu", 2500) { TierIvMarketVision.sortMenuOpen(ctx, it) }
            if (menu == null) {
                val current = screenshot() ?: return null
                if (TierIvMarketVision.displayedOnly(ctx, current) && TierIvMarketVision.emptyMarket(ctx, current)) return current
                recycle(current)
                return@repeat
            }
            recycle(menu)
            if (!tapAndWait(1200, 283)) return null
            val sorted = awaitForgeFrame("Tier IV Price up", 6000, 2) {
                TierIvMarketVision.filtersApplied(ctx, it) &&
                    (TierIvMarketVision.slots(it).isNotEmpty() || TierIvMarketVision.emptyMarket(ctx, it))
            }
            if (sorted != null) return sorted
        }
        return null
    }

    /** Read each visible footer once, continuing to later rows/pages while prices may still qualify. */
    private fun readTierIvGrid(first: Bitmap, runId: Long, skin: TierIvMarketVision.Skin,
        reviewOnly: Boolean, observations: org.json.JSONArray, onAlertQueued: () -> Unit): String? {
        val ctx = svc.applicationContext
        val account = currentAccount ?: return "chua xac nhan account"
        val limits = SkinLimits.tierIv(ctx, skin.id)
        val maxPrice = limits.maxReadPrice
        val deadline = android.os.SystemClock.elapsedRealtime() + 120_000L
        var screen = first
        try {
            for (page in 1..20) {
                val observedSlots = mutableSetOf<Int>()
                var firstRow = 0
                var atBottom = false
                for (window in 1..16) {
                    if (stopRequested) return "bi dung"
                    if (android.os.SystemClock.elapsedRealtime() >= deadline) return "het gio doc luoi Tier IV"
                    val slots = TierIvMarketVision.slots(screen)
                    val firstY = slots.firstOrNull()?.titleY ?: return if (window == 1 &&
                        TierIvMarketVision.emptyMarket(ctx, screen)) null else "mat o listing"
                    if (window == 1 && firstY !in 190..201) return "khong xac nhan duoc dau luoi"
                    val completeSlots = slots.filter { it.footerVisible }.map { slot ->
                        val row = TierIvMarketVision.rowOffset(firstY, slot.titleY) ?: return "khong xac nhan duoc hang listing"
                        2 * (firstRow + row) + slot.column to slot
                    }.sortedBy { it.first }
                    for ((index, slot) in completeSlots) {
                        if (!observedSlots.add(index)) continue
                        if (index > 0 && index - 1 !in observedSlots) return "mat o listing khi cuon"
                        val price = slot.price(ctx, screen)?.takeIf { it > 0 } ?: return "khong doc duoc gia Tier IV"
                        val grade = if (price < maxPrice) slot.grade(ctx, screen) else null
                        val reportLimit = grade?.let { limits.reportFor(it) }
                        val reportEligible = reportLimit?.let { price < it } == true
                        val alertLimit = grade?.let { limits.alertFor(it) }
                        val alertEligible = alertLimit != null && price < alertLimit
                        val occurrenceId = "$runId|IV|${skin.id}|$page|$index"
                        val observation = org.json.JSONObject().put("page", page).put("row", index / 2 + 1)
                            .put("column", slot.column + 1).put("price", price)
                            .put("grade", grade ?: org.json.JSONObject.NULL).put("reportEligible", reportEligible)
                            .put("alertLimit", alertLimit ?: org.json.JSONObject.NULL)
                            .put("alertEligible", alertEligible)
                        observations.put(observation)
                        if (price >= maxPrice) return null
                        if (grade == "?") return "khong doc duoc hang Tier IV"
                        if (!reviewOnly && (reportEligible || alertEligible)) {
                            SkinData.appendTierIv(ctx, account, skin.displayName, price, checkNotNull(grade),
                                occurrenceId, skin.id, maxPrice)
                        }
                        if (!reviewOnly && alertEligible) {
                            val alertImage = slot.image(screen) ?: return "khong chup duoc anh Tier IV"
                            try {
                                val cellId = "$page|$index"
                                val alertKey = SkinAlertDelivery.key(account, skin.id, checkNotNull(grade), price, runId, cellId)
                                val availability = if (SkinAlertDelivery.hasAttempt(ctx, alertKey)) null else {
                                    availableAt(SkinCell(price, grade, alertImage, slot.left, slot.titleY,
                                        slot.right, slot.titleY + 240), skin.id)
                                        ?: return "khong doc duoc Available in cho ${skin.id} gia $price"
                                }
                                observation.put("availableAt", availability ?: org.json.JSONObject.NULL)
                                val candidate = SkinAlertDelivery.Candidate(
                                    skin.id, price, checkNotNull(grade), account, checkNotNull(alertLimit),
                                    System.currentTimeMillis(), "tier_iv_${skin.id}_$price.png", availability,
                                    runId, cellId, skin.displayName, "Condition"
                                )
                                val delivery = SkinAlertDelivery.send(ctx, candidate, toPng(alertImage))
                                observation.put("telegram", delivery.name)
                                if (delivery == SkinAlertDelivery.Result.QUEUED) onAlertQueued()
                                if (delivery == SkinAlertDelivery.Result.FAILED) {
                                    log("skin TIER_IV_ALERT_FAILED skin=${skin.id} grade=$grade price=$price")
                                } else {
                                    log("skin TIER_IV_ALERT skin=${skin.id} grade=$grade price=$price limit=$alertLimit result=$delivery")
                                }
                            } finally { recycle(alertImage) }
                        }
                    }
                    val thumb = TierIvMarketVision.scrollbar(screen)
                    if (TierIvMarketVision.atGridBottom(thumb)) {
                        if (slots.any { !it.footerVisible }) return "con o Tier IV bi che gia"
                        atBottom = true
                        break
                    }
                    if (thumb == null || !dragAndWait(800, 780, 800, 650, 900)) return "khong cuon duoc luoi Tier IV"
                    var previousThumb: IntRange? = null
                    val next = awaitForgeFrame("Tier IV grid moved", 3200) {
                        val nextThumb = TierIvMarketVision.scrollbar(it)
                        val stable = nextThumb != null && nextThumb == previousThumb && nextThumb.first > thumb.first
                        previousThumb = nextThumb
                        stable && TierIvMarketVision.slots(it).isNotEmpty()
                    } ?: return "luoi Tier IV khong di chuyen"
                    recycle(screen)
                    screen = next
                    val after = TierIvMarketVision.scrollbar(screen) ?: return "mat thanh cuon Tier IV"
                    val nextY = TierIvMarketVision.slots(screen).firstOrNull()?.titleY ?: return "mat hang Tier IV"
                    firstRow += TierIvMarketVision.rowsAdvanced(firstY, nextY, thumb, after)
                        ?: return "khong xac nhan duoc do dich luoi Tier IV"
                }
                if (!atBottom) return "vuot gioi han cuon Tier IV"
                val label = TierIvMarketVision.pageLabel(screen)
                if (!tapAndWait(1150, 990)) return "khong mo duoc trang Tier IV tiep theo"
                var previousLabel: List<Boolean>? = null
                val next = awaitForgeFrame("Tier IV next listing page", 6000) {
                    val nextLabel = TierIvMarketVision.pageLabel(it)
                    val ready = nextLabel != label && nextLabel.any { pixel -> pixel } &&
                        TierIvMarketVision.filtersApplied(ctx, it) &&
                        (TierIvMarketVision.slots(it).isNotEmpty() || TierIvMarketVision.emptyMarket(ctx, it))
                    val stable = ready && nextLabel == previousLabel
                    previousLabel = nextLabel.takeIf { ready }
                    stable
                } ?: return if (stopRequested) "bi dung" else "khong xac nhan duoc trang Tier IV tiep theo"
                recycle(screen)
                screen = next
            }
            return "vuot gioi han trang Tier IV"
        } finally { recycle(screen) }
    }

    /** After Tier V, inspect the configured Tier IV gun and skin pairs by their visible titles. */
    private fun scanTierIv(runId: Long, reviewOnly: Boolean, summary: org.json.JSONObject,
        retain: (String, Bitmap) -> Unit, onAlertQueued: () -> Unit): String? {
        val ctx = svc.applicationContext
        if (!applyCollectionTier(4)) return "khong xac nhan duoc filter Tier IV"
        summary.put("collectionTierApplied", true)
        val top = skinListAtTop(tierIv = true) ?: return "khong xac nhan duoc dau danh sach Tier IV"
        var frame = top.first to top.second
        try { retain("tier_iv_collection", frame.first) } catch (e: Exception) { recycle(frame.first); return "khong luu duoc danh sach Tier IV" }
        val completeRows = frame.second.takeWhile { !it.clipped }
        val firstRowY = completeRows.firstOrNull()?.y ?: -1
        if (completeRows.size < 3 || firstRowY !in 270..280 ||
            completeRows.zipWithNext().any { (a, b) -> b.y - a.y !in 175..185 }) {
            log("skin TIER_IV_TOP_INVALID rows=${frame.second.joinToString { "${it.y}:${if (it.clipped) "clipped" else "visible"}" }}")
            recycle(frame.first)
            return "khong thay du hang dau Tier IV"
        }
        val checked = org.json.JSONArray()
        summary.put("skins", checked)
        val gridFailures = mutableListOf<String>()
        var completed = 0
        val found = mutableSetOf<String>()
        try {
            for (window in 1..60) {
                if (stopRequested) return "bi dung"
                val rows = frame.second
                for ((index, original) in rows.withIndex()) {
                    val skin = TierIvMarketVision.collectionSkin(ctx, frame.first, original.y) ?: continue
                    if (skin.id in found || original.clipped) continue
                    val current = settledSkinList(tierIv = true) ?: return "danh sach Tier IV khong on dinh"
                    if (!SkinListVision.sameWindowWithAnchors(rows, current.second)) {
                        recycle(current.first)
                        return "danh sach Tier IV doi vi tri"
                    }
                    if (!current.second[index].focused && !tapAndWait(SKIN_LIST_X, original.tapY)) {
                        recycle(current.first)
                        return "khong chon duoc skin Tier IV ${skin.id}"
                    }
                    recycle(current.first)
                    val focused = awaitForgeFrame("Tier IV focus ${skin.id}", 4500, 2) {
                        val visible = SkinListVision.rows(it, tierIv = true)
                        val selected = visible.singleOrNull { row -> row.focused }
                        selected != null && kotlin.math.abs(selected.y - original.y) <= 6 &&
                            SkinListVision.focusSimilarity(selected, original) >= SkinListVision.OVERLAP_MIN &&
                            SkinListVision.sameWindowWithAnchors(rows, visible)
                    } ?: return "focus Tier IV khong khop hang ${skin.id}"
                    val previewStarted = android.os.SystemClock.elapsedRealtime()
                    // Long weapon names hide the collection until the title marquee moves.
                    val confirmed = awaitForgeFrame("Tier IV preview ${skin.id}", 8000, 2) { preview ->
                        val visible = SkinListVision.rows(preview, tierIv = true)
                        val selected = visible.singleOrNull { it.focused }
                        android.os.SystemClock.elapsedRealtime() - previewStarted >= 1200L &&
                            selected != null && kotlin.math.abs(selected.y - original.y) <= 6 &&
                            SkinListVision.focusSimilarity(selected, original) >= SkinListVision.OVERLAP_MIN &&
                            SkinListVision.sameWindowWithAnchors(rows, visible) &&
                            TierIvMarketVision.selectionMatches(ctx, preview, skin)
                    }
                    if (confirmed == null) {
                        log("skin TIER_IV_CANDIDATE_SKIP id=${skin.id} y=${original.y} reason=preview_title_mismatch")
                        recycle(focused)
                        continue
                    }
                    found.add(skin.id)
                    recycle(confirmed)
                    recycle(focused)
                    if (!tapAndWait(rx(BUY_BTN[0]), BUY_BTN[1])) return "khong mo duoc listing Tier IV ${skin.id}"
                    val listing = awaitForgeFrame("Tier IV listing ${skin.id}", 10000, 2) {
                        TierIvMarketVision.listingOpen(ctx, it)
                    } ?: return "listing Tier IV chua hien ${skin.id}"
                    recycle(listing)
                    val filtered = applyTierIvListingFilters()
                        ?: return "khong xac nhan duoc Displayed Only / Price up cho ${skin.id}"
                    val observations = org.json.JSONArray()
                    val entry = org.json.JSONObject().put("id", skin.id).put("name", skin.displayName)
                        .put("cells", observations).put("emptyMarket", TierIvMarketVision.emptyMarket(ctx, filtered))
                    checked.put(entry)
                    retain("tier_iv_filtered_${skin.id}", filtered)
                    val failure = readTierIvGrid(filtered, runId, skin, reviewOnly, observations, onAlertQueued)
                    entry.put("status", if (failure == null) "COMPLETE" else "INCOMPLETE")
                    if (failure == null) {
                        summary.put("completed", ++completed)
                        log("skin TIER_IV_DONE id=${skin.id} name=${skin.displayName} cells=${observations.length()}")
                    } else {
                        entry.put("reason", failure)
                        gridFailures.add("${skin.displayName}: $failure")
                        log("skin TIER_IV_INCOMPLETE id=${skin.id} name=${skin.displayName} reason=$failure")
                    }
                    back()
                    val returned = settledSkinList(tierIv = true) ?: return "khong ve duoc list Tier IV"
                    if (!SkinListVision.sameWindowWithAnchors(rows, returned.second)) {
                        recycle(returned.first)
                        return "danh sach Tier IV doi sau khi quay lai ${skin.id}"
                    }
                    recycle(frame.first)
                    frame = returned
                }
                if (found.size == TierIvMarketVision.targetSkins.size) break
                if (window == 60) return "vuot gioi han tim skin Tier IV: con thieu ${TierIvMarketVision.targetSkins.filter { it.id !in found }.joinToString { it.id }}"
                if (!skinDrag(800, 640, 1200)) return "cuon danh sach Tier IV bi huy"
                val next = settledSkinList(stableForMs = 1500, tierIv = true) ?: return "danh sach Tier IV khong on dinh sau cuon"
                val shift = SkinListVision.overlapShift(rows, next.second)
                if (shift == null) {
                    recycle(next.first)
                    return "khong xac nhan duoc hang chong lap Tier IV"
                }
                if (kotlin.math.abs(shift) <= 2) {
                    recycle(next.first)
                    return "het danh sach Tier IV: con thieu ${TierIvMarketVision.targetSkins.filter { it.id !in found }.joinToString { it.id }}"
                }
                if (shift > 0) {
                    recycle(next.first)
                    return "danh sach Tier IV cuon nguoc: $shift"
                }
                log("skin TIER_IV_SCROLL window=$window shift=$shift found=${found.size}/${TierIvMarketVision.targetSkins.size}")
                recycle(frame.first)
                frame = next
            }
            summary.put("requiredCount", TierIvMarketVision.targetSkins.size)
            return gridFailures.takeIf { it.isNotEmpty() }?.joinToString(", ")
                ?: if (completed == TierIvMarketVision.targetSkins.size) null else "thieu ${TierIvMarketVision.targetSkins.size - completed} skin Tier IV"
        } finally {
            recycle(frame.first)
        }
    }

    /** Scan confirmed rows; review modes retain evidence locally without sending or changing the ledger. */
    fun scanSkins(reviewOnly: Boolean = false, verifyOnly: Boolean = false, verifySkips: Boolean = false): String {
        if (stopRequested) return "stopped"
        val ctx = svc.applicationContext
        if (!reviewOnly && !Telegram.configured(ctx)) return "chua cau hinh telegram"
        if (currentAccount == null) return "chua xac nhan account dang quet skin"
        holdScreen()
        val t0 = System.currentTimeMillis()
        val evidence = java.io.File(svc.getExternalFilesDir(null), "skin_scan/$t0").apply { mkdirs() }
        val seen = linkedSetOf<String>()
        val candidates = org.json.JSONArray()
        val priceObservations = org.json.JSONArray()
        val unidentifiedListings = org.json.JSONArray()
        var opened = 0
        var duplicateOpens = 0
        var skipped = 0
        var alerts = 0
        var proofsSent = 0
        var collectionTierVApplied = false
        val tierIv = org.json.JSONObject().put("requiredCount", TierIvMarketVision.targetSkins.size).put("completed", 0)
            .put("status", if (verifyOnly) "SKIPPED_VERIFY" else "NOT_STARTED")
        var outcome = "chua hoan tat"
        var listFrameBitmap: Bitmap? = null
        var listingBitmap: Bitmap? = null
        var proofBitmap: Bitmap? = null
        var filteredBitmap: Bitmap? = null
        var cellBitmaps = mutableListOf<Bitmap>()
        fun retain(name: String, screen: Bitmap) {
            if (!reviewOnly && !verifyOnly && name != "failure" && !name.startsWith("candidate_") &&
                !name.startsWith("alert_frame_") && !name.startsWith("unidentified_")) return
            java.io.File(evidence, "$name.png").outputStream().use { screen.compress(Bitmap.CompressFormat.PNG, 90, it) }
        }
        fun fail(reason: String): String {
            outcome = if (stopRequested) "STOPPED" else "DUNG: $reason"
            log(outcome)
            screenshot()?.let { screen -> try { retain("failure", screen) } finally { recycle(screen) } }
            return outcome
        }
        try {
            log("skin START id=$t0 review=$reviewOnly verifyOnly=$verifyOnly verifySkips=$verifySkips")
            if (!openCrateList()) return fail("khong mo duoc danh sach skin")
            collectionTierVApplied = true
            var frame = skinListAtTop() ?: return fail("khong xac nhan duoc dau danh sach")
            listFrameBitmap = frame.first
            // Names stay attached to observed row coordinates, including temporarily hidden bars.
            // Every drag moves those coordinates by the displacement proven by multiple title anchors.
            var tracked = mutableMapOf<Int, String>()
            for (page in 1..20) {
                if (stopRequested) return fail("bi dung")
                val window = frame.second
                log("skin window=$page rows=${window.joinToString { it.y.toString() }}")
                retain("window_$page", frame.first)
                recycle(frame.first)
                listFrameBitmap = null
                for ((index, original) in window.withIndex()) {
                    if (stopRequested) return fail("bi dung")
                    if (original.clipped) continue // bring the whole card into view on the next drag
                    val current = settledSkinList() ?: return fail("list khong on dinh")
                    val expected = tracked.entries.singleOrNull { Math.abs(it.key - original.y) <= 4 }?.value
                    val confirmed = try {
                        if (!SkinListVision.sameWindowWithAnchors(window, current.second)) {
                            log("skin LIST_WINDOW_MISMATCH page=$page expected=${window.map { it.y }} actual=${current.second.map { it.y }} shift=${SkinListVision.overlapShift(window, current.second)}")
                            return fail("list doi vi tri khi chon hang")
                        }
                        val row = current.second.getOrNull(index) ?: return fail("mat hang $index")
                        if (expected != null && (!verifySkips || expected.startsWith("unidentified_"))) {
                            skipped++
                            log("skin SKIP code=$expected page=$page y=${row.y}")
                            continue
                        }
                        if (!row.focused && !tap(SKIN_LIST_X, row.tapY)) return fail("tap hang bi tu choi")
                        // A focus border establishes which physical card will supply the listing.
                        val focusDeadline = android.os.SystemClock.elapsedRealtime() + 4500L
                        var selected: SkinListVision.Row? = null
                        while (!stopRequested && android.os.SystemClock.elapsedRealtime() < focusDeadline) {
                            val selectedFrame = settledSkinList(2500) ?: break
                            try {
                                val focused = selectedFrame.second.singleOrNull { it.focused }
                                if (focused != null && Math.abs(focused.y - row.y) <= 6 &&
                                    SkinListVision.focusSimilarity(focused, row) >= SkinListVision.OVERLAP_MIN &&
                                    SkinListVision.sameWindowWithAnchors(current.second, selectedFrame.second)) {
                                    selected = focused
                                    retain("focus_${opened + 1}", selectedFrame.first)
                                }
                            } finally {
                                recycle(selectedFrame.first)
                            }
                            if (selected != null) break
                        }
                        selected ?: return fail("focus khong khop hang y=${row.y}")
                    } finally {
                        recycle(current.first)
                    }
                    log("skin FOCUS page=$page y=${confirmed.y} expected=${expected ?: "new"}")
                    if (!tap(rx(BUY_BTN[0]), BUY_BTN[1])) return fail("PURCHASE bi tu choi")
                    opened++
                    val title = Vision.loadAnchor(svc, "purchase_title") ?: return fail("thieu purchase anchor")
                    val listingDeadline = android.os.SystemClock.elapsedRealtime() + 10000L
                    var loadedListing: Bitmap? = null
                    var unrecognizedListing: Bitmap? = null
                    var code = "?"
                    while (!stopRequested && android.os.SystemClock.elapsedRealtime() < listingDeadline) {
                        val loading = screenshot() ?: break
                        if (Vision.findIn(loading, title, 65, 10, 550, 105, 0.82, 0) != null) {
                            val strip = SkinIdentity.cropStrip(loading)
                            val hasName = try {
                                code = if (strip != null) SkinIdentity.identifyCode(ctx, strip) else "?"
                                strip != null && SkinIdentity.textSignature(strip) != null
                            } finally { recycle(strip) }
                            if (code in SKIN_ORDER) {
                                recycle(unrecognizedListing)
                                unrecognizedListing = null
                                loadedListing = loading
                                break
                            }
                            if (hasName) {
                                recycle(unrecognizedListing)
                                unrecognizedListing = loading
                            } else recycle(loading)
                        } else recycle(loading)
                        sleep(250)
                    }
                    // Tier V may include a new weapon outside the configured set.
                    // Retain it for review, but only the required codes can complete the scan.
                    val listing = loadedListing ?: unrecognizedListing
                        ?: return fail("listing chua hien")
                    listingBitmap = listing
                    if (stopRequested) return fail("bi dung")
                    if (code !in SKIN_ORDER) code = "unidentified_$opened"
                    retain("listing_${opened}_$code", listing)
                    log("skin OPEN n=$opened code=$code page=$page y=${confirmed.y}")
                    if (expected != null && expected != code) return fail("match hang sai: $expected -> $code")
                    if (code !in SKIN_ORDER) {
                        retain(code, listing)
                        unidentifiedListings.put(org.json.JSONObject().put("row", confirmed.y)
                            .put("page", page).put("image", "$code.png"))
                        log("skin UNIDENTIFIED page=$page y=${confirmed.y} evidence=$code.png — continue required skins")
                    } else if (code in seen) {
                        duplicateOpens++
                        if (expected == null) return fail("mo trung ngoai du kien: $code")
                        log("skin SHADOW_OK code=$code")
                    } else {
                        val cx0 = GRID_COLS[0]; val cx1 = GRID_COLS[1]
                        val cy0 = GRID_ROWS[0]; val cy1 = GRID_ROWS[1]
                        val cell = Bitmap.createBitmap(listing, cx0 + 4, cy0 + 4,
                            minOf(listing.width - cx0 - 4, cx1 - cx0 + 8), cy1 - cy0 - 8)
                        proofBitmap = cell
                        retain("proof_$code", cell)
                        if (verifyOnly && !reviewOnly) {
                            val stamp = java.text.SimpleDateFormat("HH:mm dd/MM", java.util.Locale.US).format(java.util.Date())
                            if (!Telegram.sendPhoto(ctx, toPng(cell), "VERIFY $code · truoc filter\nacc=$currentAccount · $stamp")) {
                                return fail("gui anh verify that bai: $code")
                            }
                            proofsSent++
                        }
                        if (!verifyOnly) {
                            // A newly opened skin resets the controls; price order cannot prove its filters.
                            if (!applyListingFilters()) return fail("filter that bai")
                            log("skin FILTER code=$code Elite/DisplayedOnly/PriceUp")
                            val filtered = screenshot() ?: return fail("khong chup duoc sau filter")
                            filteredBitmap = filtered
                            val capturedAt = System.currentTimeMillis()
                            retain("filtered_$code", filtered)
                            val limits = try { SkinLimits.forSkin(ctx, code) } catch (e: Exception) {
                                return fail("loi skin_limits.json: ${e.message}")
                            }
                            val reportLimit = limits.report
                            val observed = org.json.JSONArray()
                            val cells = readCheapCells(filtered, limits.readLimit, observed)
                            cellBitmaps = cells.map { it.image }.toMutableList()
                            if (!reviewOnly && cells.any { limits.isAlertEligible(it.price, it.grade) }) {
                                val nameStrip = SkinIdentity.cropStrip(filtered) ?: return fail("thieu ten tren anh canh bao")
                                val alertCode = try { SkinIdentity.identifyCode(ctx, nameStrip) } finally { recycle(nameStrip) }
                                if (alertCode != code) return fail("ten anh canh bao khong khop $code")
                                retain("alert_frame_$code", filtered)
                            }
                            priceObservations.put(org.json.JSONObject().put("code", code)
                                .put("alertLimits", org.json.JSONObject(limits.alert)).put("reportLimit", reportLimit).put("cells", observed))
                            log("skin LIMIT code=$code alert=${limits.alert} report=$reportLimit readLimit=${limits.readLimit}")
                            for ((cellIndex, cell) in cells.withIndex()) {
                                val (price, grade, image) = cell
                                try {
                                val imageName = "candidate_${code}_${cellIndex}_$price.png"
                                val account = currentAccount ?: "?"
                                val cellId = "${cell.left}_${cell.top}"
                                val alertKey = SkinAlertDelivery.key(account, code, grade, price, t0, cellId)
                                val alertLimit = limits.alertFor(grade)
                                val alertEligible = limits.isAlertEligible(price, grade)
                                val reportEligible = price < reportLimit
                                val decision = org.json.JSONObject().put("code", code).put("price", price)
                                    .put("grade", grade).put("account", account).put("capturedAt", capturedAt)
                                    .put("imageFile", imageName).put("runId", t0).put("cellId", cellId)
                                    .put("alertKey", alertKey).put("alertLimit", alertLimit ?: org.json.JSONObject.NULL)
                                    .put("reportLimit", reportLimit).put("reportEligible", reportEligible)
                                    .put("alertEligible", alertEligible).put("availableAt", org.json.JSONObject.NULL)
                                candidates.put(decision)
                                retain(imageName.removeSuffix(".png"), image)
                                log("skin DECISION code=$code grade=$grade price=$price alertLimit=$alertLimit report=$reportEligible alert=$alertEligible review=$reviewOnly")
                                if (reviewOnly) { decision.put("delivery", "REVIEW_ONLY"); continue }
                                // Daily recording is independent of the grade-specific alert and its network result.
                                if (reportEligible || alertEligible) SkinData.append(ctx, account, code, price, grade, limits.readLimit, alertKey)
                                if (alertLimit == null) {
                                    decision.put("delivery", "SKIP_UNKNOWN_GRADE")
                                    log("skin SKIP_UNKNOWN_GRADE code=$code price=$price report=$reportEligible")
                                    continue
                                }
                                if (!alertEligible) { decision.put("delivery", "NOT_ELIGIBLE"); continue }
                                val alreadyAttempted = SkinAlertDelivery.hasAttempt(ctx, alertKey)
                                val availability = if (!alreadyAttempted) {
                                    availableAt(cell, code) ?: return fail("khong doc duoc Available in cho $code gia $price")
                                } else null
                                decision.put("availableAt", availability ?: org.json.JSONObject.NULL).put("alertKey", alertKey)
                                val candidate = SkinAlertDelivery.Candidate(code, price, grade, account,
                                    alertLimit, capturedAt, imageName, availability, t0, cellId)
                                val sendStartedAt = System.currentTimeMillis()
                                log("skin ALERT_BEGIN code=$code grade=$grade price=$price limit=$alertLimit progress=${seen.size + 1}/${SKIN_ORDER.size}")
                                // Persist this occurrence now; the native sender continues alongside the scan.
                                val delivery = SkinAlertDelivery.send(ctx, candidate, toPng(image))
                                decision.put("delivery", delivery.name).put("sendStartedAt", sendStartedAt)
                                    .put("sendFinishedAt", System.currentTimeMillis()).put("skinProgress", seen.size + 1)
                                java.io.File(evidence, "alert_events.jsonl").appendText(decision.toString() + "\n")
                                log("skin ALERT_RESULT code=$code grade=$grade price=$price result=$delivery progress=${seen.size + 1}/${SKIN_ORDER.size}")
                                when (delivery) {
                                    SkinAlertDelivery.Result.UNCERTAIN, SkinAlertDelivery.Result.QUEUED -> {
                                        alerts++
                                        log("skin ALERT_PENDING code=$code grade=$grade price=$price — saved for retry")
                                    }
                                    SkinAlertDelivery.Result.FAILED -> log("skin ALERT_QUEUE_FAILED code=$code grade=$grade price=$price — see daily delivery status")
                                    else -> Unit
                                }
                                } finally {
                                    recycle(image)
                                    cellBitmaps.remove(image)
                                }
                            }
                            cellBitmaps.forEach { recycle(it) }
                            cellBitmaps.clear()
                            recycle(filteredBitmap)
                            filteredBitmap = null
                            log("skin PRICES code=$code cells=${cells.size} review=$reviewOnly")
                        }
                        recycle(proofBitmap)
                        proofBitmap = null
                        seen.add(code)
                        log("skin DONE code=$code count=${seen.size}/${SKIN_ORDER.size}")
                    }
                    recycle(listingBitmap)
                    listingBitmap = null
                    tracked.keys.filter { Math.abs(it - confirmed.y) <= 4 }.forEach { tracked.remove(it) }
                    tracked[confirmed.y] = code
                    back()
                    sleep(450)
                    val returnedFrame = settledSkinList(stableForMs = 900) ?: return fail("khong ve duoc list")
                    frame = returnedFrame
                    listFrameBitmap = returnedFrame.first
                    if (seen.size == SKIN_ORDER.size) break
                }
                if (seen.size == SKIN_ORDER.size) break
                val returnedShift = SkinListVision.overlapShift(window, frame.second)
                    ?: return fail("khong xac nhan duoc vi tri list truoc cuon")
                if (Math.abs(returnedShift) > 2) return fail("list tu doi vi tri truoc cuon: $returnedShift")
                if (!skinDrag(800, 640, 1200)) return fail("cuon bi huy")
                val next = settledSkinList(stableForMs = 1500) ?: return fail("list khong on dinh sau cuon")
                // If a drag skips past the current window, backtrack in bounded steps until its
                // anchors return; this preserves the tracked identities instead of guessing rows.
                var nextFrame = next
                var recovering = false
                var shift = SkinListVision.overlapShift(window, nextFrame.second)
                if (shift == null) {
                    recovering = true
                    log("skin SCROLL_UNANCHORED page=$page before=${window.map { it.y }} after=${nextFrame.second.map { it.y }}")
                    for (attempt in 1..8) {
                        if (!skinDrag(640, 800, 1000)) {
                            recycle(nextFrame.first)
                            return fail("cuon khong the phuc hoi hang chong lap")
                        }
                        val previous = settledSkinList(stableForMs = 1000) ?: run {
                            recycle(nextFrame.first)
                            return fail("list khong on dinh khi phuc hoi cuon")
                        }
                        recycle(nextFrame.first)
                        nextFrame = previous
                        shift = SkinListVision.overlapShift(window, nextFrame.second)
                        log("skin SCROLL_RECOVER page=$page attempt=$attempt shift=${shift ?: "unknown"} rows=${nextFrame.second.map { it.y }}")
                        if (shift != null) break
                    }
                    if (shift != null && shift >= -2) {
                        // A recovered frame can be at or before the old window. Advance here so
                        // recovery cannot spend the outer page budget revisiting known rows.
                        for (attempt in 1..8) {
                            if (!skinDrag(800, 720, 1400)) {
                                recycle(nextFrame.first)
                                return fail("cuon ngan bi huy sau phuc hoi")
                            }
                            val shorter = settledSkinList(stableForMs = 1200) ?: run {
                                recycle(nextFrame.first)
                                return fail("list khong on dinh sau cuon ngan")
                            }
                            recycle(nextFrame.first)
                            nextFrame = shorter
                            shift = SkinListVision.overlapShift(window, nextFrame.second)
                            log("skin SCROLL_RETRY_SHORT page=$page attempt=$attempt shift=${shift ?: "unknown"} rows=${nextFrame.second.map { it.y }}")
                            if (shift == null || shift < -2) break
                        }
                    }
                }
                if (shift == null) {
                    recycle(nextFrame.first)
                    return fail("khong xac nhan duoc hang chong lap sau cuon")
                }
                if (Math.abs(shift) <= 2 && !recovering) {
                    recycle(nextFrame.first)
                    return fail("het danh sach, con thieu ${SKIN_ORDER.filter { it !in seen }}")
                }
                if (Math.abs(shift) <= 2) {
                    recycle(nextFrame.first)
                    return fail("list khong di chuyen duoc sau phuc hoi cuon")
                }
                if (shift > 0) { recycle(nextFrame.first); return fail("list cuon nguoc: $shift") }
                val carried = mutableMapOf<Int, String>()
                for ((knownY, knownCode) in tracked) {
                    val projectedY = knownY + shift
                    val observed = nextFrame.second.filter { Math.abs(it.y - projectedY) <= 4 }
                    if (observed.size > 1) { recycle(nextFrame.first); return fail("vi tri hang khong duy nhat sau cuon") }
                    val nextY = observed.singleOrNull()?.y ?: projectedY
                    if (carried.put(nextY, knownCode)?.let { it != knownCode } == true) {
                        recycle(nextFrame.first)
                        return fail("hai ma cung vi tri sau cuon")
                    }
                }
                log("skin SCROLL page=$page shift=$shift recovered=$recovering rowsBefore=${window.map { it.y }} rowsAfter=${nextFrame.second.map { it.y }} knownBefore=$tracked knownAfter=$carried")
                tracked = carried
                frame = nextFrame
                listFrameBitmap = nextFrame.first
            }
            if (seen.size != SKIN_ORDER.size) return fail("chua du ${SKIN_ORDER.size} skin, con thieu ${SKIN_ORDER.filter { it !in seen }}")
            if (!verifyOnly) {
                tierIv.put("status", "RUNNING")
                val failure = scanTierIv(t0, reviewOnly, tierIv, ::retain) { alerts++ }
                if (failure != null) {
                    tierIv.put("status", "INCOMPLETE").put("reason", failure)
                    return fail("Tier IV: $failure")
                }
                tierIv.put("status", "COMPLETE")
            }
            backToLobby()
            outcome = "quet ${seen.size}/${SKIN_ORDER.size} skin trong %.1f phut; opened=$opened duplicate=$duplicateOpens skipped=$skipped alertsQueued=$alerts".format((System.currentTimeMillis() - t0) / 60000.0)
            if (!verifyOnly) outcome += "; Tier IV ${tierIv.optInt("completed")}/${TierIvMarketVision.targetSkins.size}"
            log(outcome)
            return outcome
        } finally {
            val summary = org.json.JSONObject().put("runId", t0).put("outcome", outcome)
                .put("reviewOnly", reviewOnly).put("verifyOnly", verifyOnly).put("verifySkips", verifySkips)
                .put("deliveryMode", if (reviewOnly) "NO_SEND_REVIEW" else if (verifyOnly) "VERIFY_PROOFS" else "ASYNC_OUTBOX")
                .put("requiredCodes", org.json.JSONArray(SKIN_ORDER)).put("requiredCount", SKIN_ORDER.size)
                .put("completed", org.json.JSONArray(seen.toList())).put("opened", opened)
                .put("duplicateOpens", duplicateOpens).put("skipped", skipped)
                .put("proofsSent", proofsSent).put("alertsQueued", alerts)
                .put("collectionTierVApplied", collectionTierVApplied)
                .put("tierIv", tierIv)
                .put("account", currentAccount).put("candidates", candidates).put("priceObservations", priceObservations).put("unidentifiedListings", unidentifiedListings)
                .put("elapsedMs", System.currentTimeMillis() - t0)
            java.io.File(evidence, "summary.json").writeText(summary.toString(2))
            log("skin evidence=${evidence.name}")
            recycle(listFrameBitmap)
            recycle(listingBitmap)
            recycle(proofBitmap)
            recycle(filteredBitmap)
            cellBitmaps.forEach { recycle(it) }
            releaseScreen()
        }
    }

    /** Debug: open the crate list and save screenshots while scrolling it. */
    fun captureList(): String {
        holdScreen()
        try {
            if (!bringUpAndLogin()) return "khong mo duoc game/lobby"
            if (!openCrateList()) return "khong mo duoc DELUXE CRATE"
            for (i in 0 until 6) {
                val b = screenshot() ?: continue
                saveShot("list_$i", b)
                swipe(380, 900, 380, 400, 900)
                sleep(1200)
            }
            backToLobby()
            return "da luu 6 anh list"
        } finally {
            releaseScreen()
        }
    }

    /** Capture the "focused skin" state (row tapped, BEFORE BUY) for MK4 + AKM. */
    fun captureFocusShots(): String {
        holdScreen()
        try {
            if (!bringUpAndLogin()) return "khong mo duoc game/lobby"
            if (!openCrateList()) return "khong mo duoc DELUXE CRATE"
            val ctx = svc.applicationContext
            val r1 = SkinCode.visibleRows(ctx, screenshot() ?: return "no screen")
            if (r1.size < 2) return "khong thay dong"
            tap(SKIN_LIST_X, minOf(r1[0].first + 90, 1040)); sleep(2200)
            saveShot("focus_mk4", screenshot() ?: return "no screen")
            // no back() — tapping a row only re-selects, the list stays put
            val r2 = SkinCode.visibleRows(ctx, screenshot() ?: return "no screen")
            if (r2.size < 2) return "khong thay dong thu 2"
            tap(SKIN_LIST_X, minOf(r2[1].first + 90, 1040)); sleep(2200)
            saveShot("focus_akm", screenshot() ?: return "no screen")
            back(); sleep(1500)
            backToLobby()
            return "da luu focus_mk4 + focus_akm"
        } finally {
            releaseScreen()
        }
    }

    private fun saveShot(name: String, bmp: Bitmap) {
        try {
            val f = java.io.File("/sdcard/Android/data/com.dfscan.fbotbridge/files/dbg")
            f.mkdirs()
            val bos = java.io.ByteArrayOutputStream()
            bmp.compress(Bitmap.CompressFormat.PNG, 90, bos)
            java.io.File(f, "$name.png").writeBytes(bos.toByteArray())
            log("saved $name")
        } catch (e: Exception) {
            log("saveShot loi: ${e.message}")
        }
    }

    /** Debug: open the first skin's listings and report price + grade of every cell. */
    fun probeGrade(): String {
        holdScreen()
        try {
            if (!bringUpAndLogin()) return "khong mo duoc game/lobby"
            if (!openCrateList()) return "khong mo duoc DELUXE CRATE"
            tap(SKIN_LIST_X, SKIN_ROW_Y0); sleep(3000)
            tap(rx(BUY_BTN[0]), BUY_BTN[1]); sleep(4500)
            val s = screenshot() ?: return "khong chup duoc"
            if (identify(s) != "purchase") return "khong mo duoc listing"
            applyListingFilters()
            val s2 = screenshot() ?: return "khong chup duoc sau filter"
            val cells = readCheapCells(s2, 50000)
            val sb = StringBuilder("cells=" + cells.size + "\n")
            for ((price, grade, _) in cells) sb.append("$price -> grade=$grade\n")
            backToLobby()
            return sb.toString().trim()
        } finally {
            releaseScreen()
        }
    }

    /** Micro-benchmark for the per-cell work (price OCR + grade read). */
    fun benchCell(n: Int = 100): String {
        val scr = screenshot() ?: return "khong chup duoc"
        if (scr.width < 1600) return "can frame ngang"
        val ctx = svc.applicationContext
        val cx0 = GRID_COLS[0]; val cx1 = GRID_COLS[1]; val cy1 = GRID_ROWS[1]
        val gb = SkinGrade.gradeBox(cx0, cx1, cy1)
        repeat(3) {
            TimerOCR.readNumber(ctx, scr, cx1 - 112, cy1 - 70, cx1 - 4, cy1 - 10)
            SkinGrade.read(ctx, Bitmap.createBitmap(scr, gb[0], gb[1], gb[2] - gb[0], gb[3] - gb[1]))
        }
        var t0 = System.nanoTime()
        repeat(n) { TimerOCR.readNumber(ctx, scr, cx1 - 112, cy1 - 70, cx1 - 4, cy1 - 10) }
        val priceMs = (System.nanoTime() - t0) / 1e6 / n
        t0 = System.nanoTime()
        repeat(n) { SkinGrade.read(ctx, Bitmap.createBitmap(scr, gb[0], gb[1], gb[2] - gb[0], gb[3] - gb[1])) }
        val gradeMs = (System.nanoTime() - t0) / 1e6 / n
        return "n=$n  gia: %.2f ms/o  hang: %.2f ms/o".format(priceMs, gradeMs)
    }

    /** Calibration: how far does one swipe move the crate list? */
    private val SKIN_ORDER = listOf(
        "K437", "MK4", "AKM", "KC17", "MP7", "M250", "ASVAL", "M7", "CI19",
        "AUG", "K416", "QBZ95", "SCARH", "VECTOR", "M4A1"
    )

    /**
     * Window harvest: sweep the crate list four rows at a time and SAVE every item
     * that is actually opened (name strip + cell), de-duplicated by strip signature.
     * This collects the configured skins for labeling.
     */
    fun harvestStrips(): String {
        holdScreen()
        try {
            if (!bringUpAndLogin()) return "khong mo duoc game/lobby"
            if (!openCrateList()) return "khong mo duoc crate"
            val ctx = svc.applicationContext
            val seen = mutableListOf<DoubleArray>()
            var saved = 0
            var page = 0
            while (page < 20 && saved < SKIN_ORDER.size && !stopRequested) {
                for (row in 0 until 5) {
                    if (stopRequested) break
                    val sc = screenshot() ?: break
                    val rows = SkinCode.visibleRows(ctx, sc)
                    val r = rows.getOrNull(row) ?: continue
                    tap(SKIN_LIST_X, r.first + 90); sleep(1800)
                    tap(rx(BUY_BTN[0]), BUY_BTN[1]); sleep(4200)
                    val s2 = screenshot()
                    if (s2 != null && identify(s2) == "purchase") {
                        val strip = SkinIdentity.cropStrip(s2)
                        val sig = if (strip != null) SkinIdentity.stripSignature(strip) else null
                        if (strip != null && sig != null &&
                            seen.none { SkinIdentity.similarity(it, sig) > 0.99 }
                        ) {
                            seen.add(sig)
                            saveShot("h_strip_$saved", strip)
                            try {
                                saveShot("h_cell_$saved", Bitmap.createBitmap(
                                    s2, GRID_COLS[0] + 4, GRID_ROWS[0] + 4,
                                    (GRID_COLS[1] - GRID_COLS[0]) - 8, (GRID_ROWS[1] - GRID_ROWS[0]) - 8
                                ))
                            } catch (e: Exception) { }
                            saved++
                            log("harvest: moi $saved")
                        }
                    }
                    back(); sleep(1500)
                }
                // make sure the window really moved before scanning it again
                var tries = 0
                var before = SkinCode.visibleRows(ctx, screenshot() ?: break).map { it.second }
                while (tries < 4 && !stopRequested) {
                    swipe(380, 800, 380, 300, 600); sleep(1100)
                    val now = SkinCode.visibleRows(ctx, screenshot() ?: break).map { it.second }
                    if (now != before) break
                    tries++
                }
                page++
            }
            return "luu $saved dai ten khac nhau"
        } finally {
            releaseScreen()
        }
    }

    /** Send the retained proof images of one reviewed verify-only run without navigating again. */
    fun sendVerifiedAlbums(runId: String = ""): String {
        val base = java.io.File(svc.getExternalFilesDir(null), "skin_scan")
        val run = if (runId.isNotBlank()) {
            if (!runId.all { it.isDigit() }) return "run_id khong hop le"
            java.io.File(base, runId)
        } else (base.listFiles() ?: emptyArray()).filter { candidate ->
            val manifest = java.io.File(candidate, "summary.json")
            if (!candidate.isDirectory || !manifest.exists()) false else try {
                val saved = org.json.JSONObject(manifest.readText())
                saved.optBoolean("reviewOnly") && saved.optBoolean("verifyOnly") &&
                    saved.optString("outcome").startsWith("quet ${SKIN_ORDER.size}/${SKIN_ORDER.size} ") && saved.optJSONArray("completed")?.length() == SKIN_ORDER.size
            } catch (e: Exception) { false }
        }.maxByOrNull { it.name }
            ?: return "chua co verify run"
        val file = java.io.File(run, "summary.json")
        if (!file.exists()) return "run chua ket thuc"
        val summary = org.json.JSONObject(file.readText())
        if (!summary.optBoolean("reviewOnly") || !summary.optBoolean("verifyOnly") || summary.optJSONArray("completed")?.length() != SKIN_ORDER.size ||
            !summary.optString("outcome").startsWith("quet ${SKIN_ORDER.size}/${SKIN_ORDER.size} ")) return "run chua verify du ${SKIN_ORDER.size}/${SKIN_ORDER.size}"
        if (java.io.File(run, "telegram_sent").exists()) return "run da gui"
        val files = SKIN_ORDER.map { code -> code to java.io.File(run, "proof_$code.png") }
        if (files.any { !it.second.exists() }) return "run thieu anh proof"
        var sent = 0
        for ((code, proof) in files) {
            if (stopRequested) return "stopped: da gui $sent/${SKIN_ORDER.size}"
            val delivered = java.io.File(run, "sent_$code")
            if (delivered.exists()) continue
            if (!Telegram.sendPhoto(svc.applicationContext, proof.readBytes(), "VERIFY $code · truoc filter · run=${run.name}")) {
                return "gui that bai: $code ($sent/${SKIN_ORDER.size})"
            }
            delivered.writeText(System.currentTimeMillis().toString())
            sent++
        }
        java.io.File(run, "telegram_sent").writeText(System.currentTimeMillis().toString())
        return "da gui $sent anh verify run=${run.name}"
    }

    /** Prepare an account session without crafting or scanning, using the production navigation. */
    fun prepareAccountSession(accountLabel: String): String {
        if (stopRequested) return "stopped"
        if (busy || running) return "already running"
        busy = true
        running = true
        forgeMode = true
        holdScreen()
        try {
            if (!bringUpAndLogin(accountLabel)) return "khong mo duoc session $accountLabel"
            return "ok, account=$currentAccount"
        } finally {
            releaseScreen()
            targetAccount = null
            running = false
            busy = false
            forgeMode = false
        }
    }

    /** Bridge/manual entry: bring the game up, scan the market once, report. */
    fun skinScanManual(reviewOnly: Boolean = false, verifyOnly: Boolean = false, verifySkips: Boolean = false): String {
        if (stopRequested) return "stopped"
        if (busy || running) return "already running"
        busy = true
        running = true
        holdScreen()
        var sessionReady = false
        val autoDisabledLabels = mutableListOf<String>()
        try {
            if (!bringUpAndLogin(AccountsStore.skinAccount(svc.applicationContext))) return "khong mo duoc game/lobby"
            sessionReady = true
            if (!reviewOnly && !verifyOnly) {
                AccountsStore.setLastSkinScanAt(svc.applicationContext, System.currentTimeMillis())
            }
            val r = scanSkins(reviewOnly, verifyOnly, verifySkips)
            return r
        } finally {
            if (sessionReady) closeGameAfterWork()
            if (!reviewOnly && !verifyOnly) {
                try { ForgeScheduler.scheduleNext(svc.applicationContext) } catch (e: Exception) {}
            }
            releaseScreen()
            targetAccount = null
            running = false
            busy = false
        }
    }

    private fun toPng(bmp: Bitmap): ByteArray {
        val bos = java.io.ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.PNG, 85, bos)
        return bos.toByteArray()
    }

    /** Return to the black site main screen. Never presses BACK while already in the
     * lobby (that raises "Exit the game?"): after a sell/collect detour the flow is
     * often sitting in the lobby, so it just taps the BLACK SITE tab.
     */
    private fun reorient() {
        var scr = screenshot() ?: return
        try {
        when (identify(scr)) {
            "blacksite" -> return
            "lobby" -> {
                if (enterBlacksite()) return
            }
            else -> {
                back()
                recycle(scr)
                scr = awaitForgeFrame("return from detail", 8000) {
                    forgeMatch(it, "bs_enter") != null ||
                        (forgeMatch(it, "lobby_prepare") != null && (!forgeMode || forgeMatch(it, "bs_tab") != null))
                } ?: return
                when (identify(scr)) {
                    "blacksite" -> return
                    "lobby" -> if (enterBlacksite()) return
                    else -> {}
                }
            }
        }
        debugShot("reorient_lost")
        log("reorient FAILED")
        } finally {
            recycle(scr)
        }
    }

    /**
     * Open the facility's craft screen.
     *
     * Most cards open on a tap at their center; an armor bench and other busy
     * layouts ignore it — fall back to the card header (opens UPGRADE <FACILITY>),
     * then to that screen's green entry button, which anchor-matching locates.
     * Wait for either the picker or the upgrade entry on the same frame. The
     * header fallback is used only while the facility cards are still visible.
     */
    private fun openCraftScreen(card: Facility): Boolean {
        for (round in 0 until 2) {
            if (stopRequested) return false
            if (onCraftScreen()) return true
            val before = screenshot() ?: return false
            val atBlacksite = try { forgeMatch(before, "bs_enter") != null } finally { recycle(before) }
            if (!atBlacksite) return false
            if (!tapAndWait(card.cx, if (round == 0) card.cy else card.by0 - 55)) return false
            val opened = awaitForgeFrame("${card.name} craft or upgrade", 8000) {
                forgeMatch(it, "craft_filters", 0.80) != null ||
                    forgeMatch(it, "btn_goto_prod") != null || forgeMatch(it, "btn_produce_upg") != null
            }
            if (opened != null) {
                val ready = try {
                    if (forgeMatch(opened, "craft_filters", 0.80) != null) true else {
                        val entry = forgeMatch(opened, "btn_goto_prod") ?: forgeMatch(opened, "btn_produce_upg")
                        if (entry == null || !tapAndWait(entry.cx, entry.cy)) false else {
                            val picker = awaitForgeFrame("${card.name} blueprint picker", 8000) { forgeMatch(it, "craft_filters", 0.80) != null }
                            val found = picker != null
                            recycle(picker)
                            found
                        }
                    }
                } finally { recycle(opened) }
                return ready
            }
            log("${card.name}: mo craft screen that bai (lan ${round + 1})")
        }
        return false
    }

    private fun onCraftScreen(): Boolean = find("craft_filters", 0.80) != null

    private data class CollectionResult(val ledgerSaved: Boolean, val closed: Boolean)

    /** Save this collection's icon and close only the confirmed OBTAINED popup. */
    private fun collectAndLedger(card: Facility, obtained: Bitmap): CollectionResult {
        log("${card.name}: collected (OBTAINED)")
        val ready = if (forgeMatch(obtained, "press_continue", 0.80) != null) obtained else
            awaitForgeFrame("${card.name} collection continue", 6000, 2) {
                forgeMatch(it, "obtained_text", 0.82) != null && forgeMatch(it, "press_continue", 0.80) != null
            } ?: run { recycle(obtained); return CollectionResult(false, false) }
        try {
        var ledgerSaved = false
        try {
            val acc = currentAccount ?: "unknown"
            val f = java.io.File(svc.getExternalFilesDir(null), "ledger/${acc}_${card.name}.png")
            f.parentFile?.mkdirs()
            val iconX = DisplayScaler.centerX(1115, ready.width).coerceAtMost((ready.width - 190).coerceAtLeast(0))
            val icon = android.graphics.Bitmap.createBitmap(ready, iconX, 485, 190, 190)
            ledgerSaved = try { f.outputStream().use { output -> icon.compress(Bitmap.CompressFormat.PNG, 90, output) } }
            finally { recycle(icon) }
            if (ledgerSaved) log("ledger icon saved: ${f.name}")
        } catch (e: Exception) {
            log("ledger icon fail: ${e.message}")
        }
        val next = forgeMatch(ready, "press_continue", 0.80) ?: return CollectionResult(ledgerSaved, false)
        if (!tapAndWait(next.cx, next.cy)) return CollectionResult(ledgerSaved, false)
        val closedFrame = awaitForgeFrame("${card.name} collected popup closed", 8000) {
            forgeMatch(it, "obtained_text", 0.82) == null &&
                (forgeMatch(it, "bs_enter") != null || forgeMatch(it, "craft_filters", 0.80) != null)
        }
        val closed = closedFrame != null
        recycle(closedFrame)
        return CollectionResult(ledgerSaved, closed)
        } finally {
            if (ready !== obtained) recycle(ready)
            recycle(obtained)
        }
    }

    /**
     * Collect a finished craft: tap the card, wait for OBTAINED, record the ledger
     * icon and press Continue. Null means no OBTAINED popup appeared; the caller
     * must identify the resulting screen before deciding whether crafting is possible.
     */
    private fun collectReady(card: Facility): CollectionResult? {
        val screen = screenshot() ?: return null
        val inBlacksite = try { forgeMatch(screen, "bs_enter") != null } finally { recycle(screen) }
        if (!inBlacksite) return null
        if (!tapAndWait(card.cx, card.cy)) return null
        val obtained = awaitForgeFrame("${card.name} obtained", 8500, 2) {
            forgeMatch(it, "obtained_text", 0.82) != null || forgeMatch(it, "craft_filters", 0.80) != null || fillAllOpen(it)
        }
        if (obtained == null || forgeMatch(obtained, "obtained_text", 0.82) == null) {
            log("${card.name}: bam card khong thay OBTAINED — dung facility nay")
            debugShot("no_obtained_${card.name}")
            recycle(obtained)
            return null
        }
        return collectAndLedger(card, obtained)
    }

    /** Green pixel count inside a region (the game's enabled-action colour). */
    private fun greenPixels(scr: Bitmap, r: IntArray): Pair<Int, IntArray?> {
        var count = 0
        var minX = Int.MAX_VALUE; var minY = Int.MAX_VALUE
        var maxX = -1; var maxY = -1
        for (y in r[1] until minOf(r[3], scr.height) step 2) {
            for (x in r[0] until minOf(r[2], scr.width) step 2) {
                val c = scr.getPixel(x, y)
                val rr = android.graphics.Color.red(c)
                val gg = android.graphics.Color.green(c)
                val bb = android.graphics.Color.blue(c)
                if (gg > 90 && gg > rr + 25 && gg > bb + 15 && rr < 90) {
                    count++
                    if (x < minX) minX = x
                    if (y < minY) minY = y
                    if (x > maxX) maxX = x
                    if (y > maxY) maxY = y
                }
            }
        }
        // step 2 samples a quarter of the pixels — scale the threshold accordingly
        return Pair(count, if (maxX < 0) null else intArrayOf(minX, minY, maxX, maxY))
    }

    /** The craft screen's enabled action button (PRODUCE / QUICK REFILL), or null. */
    private fun actionButton(scr: Bitmap): Vision.Match? {
        val region = intArrayOf(
            DisplayScaler.rightX(ACTION_BTN[0], scr.width), ACTION_BTN[1],
            DisplayScaler.rightX(ACTION_BTN[2], scr.width), ACTION_BTN[3]
        )
        val (count, box) = greenPixels(scr, region)
        if (count < 250 || box == null) return null
        return Vision.Match(count / 100.0, (box[0] + box[2]) / 2, (box[1] + box[3]) / 2)
    }

    /** Red "0/N" material digits = this craft needs a QUICK REFILL. */
    private fun hasRedMaterials(scr: Bitmap): Boolean {
        for (y in 960 until minOf(1045, scr.height)) {
            for (x in 780 until minOf(1250, scr.width)) {
                val c = scr.getPixel(x, y)
                if (android.graphics.Color.red(c) > 170 &&
                    android.graphics.Color.green(c) < 110 &&
                    android.graphics.Color.blue(c) < 110
                ) return true
            }
        }
        return false
    }

    /** The FILL ALL popup's clickable total-price button. */
    private fun fillAllConfirmButton(scr: Bitmap): Vision.Match? {
        val region = intArrayOf(
            DisplayScaler.centerX(FILL_ALL_TOTAL[0], scr.width), FILL_ALL_TOTAL[1],
            DisplayScaler.centerX(FILL_ALL_TOTAL[2], scr.width), FILL_ALL_TOTAL[3]
        )
        val (count, box) = greenPixels(scr, region)
        if (count < 250 || box == null) return null
        return Vision.Match(count / 100.0, (box[0] + box[2]) / 2, (box[1] + box[3]) / 2)
    }

    private fun fillAllOpen(scr: Bitmap): Boolean = fillAllConfirmButton(scr) != null

    /** Read a facility's card timer from one frame (null = unreadable). */
    private fun readCardTimer(card: Facility, scr: Bitmap? = null): Long? {
        val cap = svc.applicationContext
        val readings = mutableListOf<Long>()
        var frame = scr
        for (i in 0 until 3) {
            if (frame == null) frame = screenshot()
            val captured = scr == null
            val s = frame?.let {
                TimerOCR.readSeconds(cap, it, card.tx0, card.ty0, card.tx1, card.ty1)
            }
            if (s != null && s > 0) readings.add(s)
            if (captured) recycle(frame)
            // two readings that agree = trustworthy (a single stale/transition
            // frame used to be enough to store an hour-wrong finish time)
            if (readings.size >= 2) {
                val sorted = readings.sorted()
                if (sorted.last() - sorted.first() <= 15) return sorted.last()
            }
            frame = null
            if (i < 2) sleep(if (forgeMode) 350 else 1200)
        }
        // disagreement: prefer the SMALLER value — waking early is self-correcting,
        // waking late misses a finished craft
        return readings.minOrNull()
    }

    /**
     * Close a modal that carries the game's standard top-right X (season-pass
     * promos, event banners). Such a popup hides the lobby anchor, which used to
     * make a SUCCESSFUL login look like a failure.
     */
    private fun closeModalX(scr: Bitmap): Boolean {
        val tpl = Vision.loadAnchor(svc, "btn_close_x2") ?: return false
        val m = Vision.findIn(scr, tpl, DisplayScaler.rightX(1780, scr.width), 0, scr.width, 340, 0.80, 0) ?: return false
        log("dong popup (X tai ${m.cx},${m.cy})")
        tap(m.cx, m.cy)
        return true
    }

    /** Card state from one frame: "!" badge -> idle slot -> busy/in-progress. */
    private fun cardState(scr: Bitmap, card: Facility): CardState {        val badge = Vision.loadAnchor(svc, "badge_ready")
        if (badge != null &&
            Vision.findIn(scr, badge, card.bx1 - 130, card.by0, card.bx1, card.by0 + 70, 0.85, 0) != null
        ) return CardState.READY
        val idle = Vision.loadAnchor(svc, "slot_idle")
        // measured 2026-11-05: idle card = 0.93, busy cards = 0.48..0.61. 0.85 was
        // too close for a dim/animating idle card (an idle armor bench got skipped),
        // 0.80 still keeps a 0.19 margin over every busy card observed.
        if (idle != null &&
            Vision.findIn(scr, idle, card.bx0, card.by0, card.bx1, card.by1, 0.80, 0) != null
        ) return CardState.FREE
        return CardState.BUSY
    }

    /**
     * No trustworthy timer: wake again soon for a fresh look instead of keeping a
     * possibly-wrong estimate. Never overwrites a finish that is close already.
     */
    private fun markRecheck(card: Facility, why: String) {
        val ctx = svc.applicationContext
        val acc = currentAccount ?: "unknown"
        val now = System.currentTimeMillis()
        val existing = AccountsStore.finishTimes(ctx)["$acc|${card.name}"]
        // Only keep an existing value when it is still in the FUTURE and plausible.
        // A finish time in the past must be pushed forward — otherwise every wake
        // sees the furnace as "due", the run does nothing, and the alarm re-fires
        // every 5 minutes (observed 2026-11-05: armor bench idle + 5-min loop).
        if (existing != null && existing > now && existing <= now + 3 * 60 * 60_000L) return
        AccountsStore.setFinish(ctx, acc, card.name, now + 45 * 60_000L)
        log("${card.name}: $why — hen xem lai sau 45 phut")
    }

    /**
     * Craft the pinned top blueprint for an (already confirmed) card.
     *
     * Safety rules proven by the 2026-11-02 debug shots:
     *  - the action button must be the GREEN one; a grey IN USE / STOP button means
     *    the bench is busy -> back out without tapping anything;
     *  - QUICK REFILL must open FILL ALL before confirming the listed materials;
     *  - the finish time is only recorded after the craft visibly started, and it
     *    comes from the card's own timer (the card is the source of truth).
     */
    private fun craftFlow(card: Facility, collectFirst: Boolean): Boolean {
        lastCraftFailure = null
        // Armor only: compact the stash BEFORE collecting so the fresh piece lands
        // at the end of the sell grid (empty slots at the top would swallow it).
        val sortedForCollection = if (collectFirst && card.name == "armor") sortStash() else false
        if (collectFirst && card.name == "armor" && !sortedForCollection) {
            log("armor: khong xac nhan duoc SORT — dung truoc khi nhan giap")
            val failShot = debugShot("armor_sort_failed")
            recordCraftFailure(
                card.name, "armor_sort_failed",
                "Không xác nhận được sắp xếp kho (SORT) trước khi nhận giáp", failShot
            )
            reorient()
            return false
        }
        // The "!" badge is not fully reliable: a card that is really FREE opens the
        // craft screen (often with FILL ALL) when tapped, and the old code then gave
        // up with "khong thay OBTAINED", leaving the furnace idle for hours
        // (2026-11-06: acc2 pharmacy + armor stuck all day, handled=0 every run).
        var alreadyOpen = false
        val collected = if (collectFirst) collectReady(card) else null
        if (collected != null && !collected.closed) {
            val failShot = debugShot("obtained_not_closed_${card.name}")
            recordCraftFailure(
                card.name, "obtained_not_closed",
                "Đã hiện popup nhận đồ (OBTAINED) nhưng không đóng được", failShot
            )
            return false
        }
        if (collectFirst && collected == null) {
            val s = screenshot()
            val id = try { if (s != null) identify(s) else "unknown" } finally { recycle(s) }
            if (id == "craft" || id == "fillall") {
                log("${card.name}: card thuc ra TRONG (tap mo man che tac) — đuc luon")
                alreadyOpen = true
                if (id == "fillall") {
                    if (!tapAndWait(cx(2080), 122) || awaitForgeFrame("close existing refill", 6000) {
                        forgeMatch(it, "craft_filters", 0.80) != null && !fillAllOpen(it)
                    } == null) {
                        val failShot = debugShot("fillall_close_failed_${card.name}")
                        recordCraftFailure(
                            card.name, "close_existing_refill",
                            "Không đóng được popup FILL ALL đang mở sẵn", failShot
                        )
                        return false
                    }
                }
            } else {
                log("${card.name}: tap card khong ra OBTAINED cung khong ra craft — bo qua")
                markRecheck(card, "khong nhan duoc do (kho day?)")
                val existingShot = java.io.File(svc.getExternalFilesDir(null), "dbg/no_obtained_${card.name}.png")
                    .takeIf { it.isFile } ?: debugShot("no_obtained_${card.name}")
                recordCraftFailure(
                    card.name, "collect_failed",
                    "Không nhận được thành phẩm (nghi kho đồ Stash đầy)", existingShot
                )
                return false
            }
        }

        if (!alreadyOpen && !openCraftScreen(card)) {
            log("${card.name}: khong thay craft screen")
            val failShot = debugShot("no_craft_${card.name}")
            recordCraftFailure(
                card.name, "open_craft_failed",
                "Không mở được màn hình chế tác", failShot
            )
            back(); sleep(1500)
            return false
        }
        debugShot("craft_open_${card.name}")

        // select the top (pinned) blueprint — first list row
        if (!tapAndWait(414, 302)) {
            recordCraftFailure(
                card.name, "select_blueprint_tap",
                "Không chạm được vào bản vẽ chế tác đầu tiên", debugShot("blueprint_tap_fail_${card.name}")
            )
            return false
        }

        // re-verify we are still on the blueprint picker before touching the button
        val pick = awaitForgeFrame("${card.name} pinned blueprint", 6000, 2) {
            forgeMatch(it, "craft_filters", 0.80) != null && actionButton(it) != null
        }
        if (pick == null) {
            log("${card.name}: mat context craft screen — bo qua")
            val failShot = debugShot("craft_lost_${card.name}")
            recordCraftFailure(
                card.name, "craft_screen_lost",
                "Mất màn hình chế tác sau khi chọn bản vẽ", failShot
            )
            back(); sleep(1500)
            return false
        }

        val pickState = try {
            Triple(
                actionButton(pick),
                forgeMatch(pick, "btn_quick_refill", 0.85) != null,
                forgeMatch(pick, "btn_produce_craft", 0.85) != null
            )
        } finally { recycle(pick) }
        val btn = pickState.first
        if (btn == null) {
            // grey/red button = IN USE (busy), STOP (already producing) or EARNINGS
            // (unclaimed). Every one of those must NOT be tapped.
            log("${card.name}: nut hanh dong khong bat (IN USE/STOP) — KHONG bam, bo qua")
            val failShot = debugShot("craft_blocked_${card.name}")
            recordCraftFailure(
                card.name, "action_button_disabled",
                "Nút chế tác bị khóa (IN USE / STOP / chưa nhận đồ)", failShot
            )
            back(); sleep(1500)
            return false
        }

        val craftAttemptId = System.currentTimeMillis()
        fun craftEvent(event: String, vararg fields: Pair<String, Any?>) {
            CraftEventLog.record(svc.applicationContext, event, currentAccount, card.name,
                "attemptId" to craftAttemptId, "elapsedMs" to System.currentTimeMillis() - craftAttemptId, *fields)
        }
        fun craftEvidence(label: String, frame: Bitmap? = null): String? {
            val captured = frame ?: screenshot()
            return try {
                captured?.let { CraftEventLog.screenshot(svc.applicationContext, it, craftAttemptId, label) }
            } finally { if (frame == null) recycle(captured) }
        }
        fun craftTap(action: String, x: Int, y: Int, duration: Long = 60L): Boolean {
            craftEvent("tap_begin", "action" to action, "x" to x, "y" to y, "durationMs" to duration)
            val dispatched = tapAndWait(x, y, duration)
            craftEvent("tap_result", "action" to action, "dispatched" to dispatched)
            return dispatched
        }
        val insufficient = pickState.second
        if (!insufficient && !pickState.third) {
            log("${card.name}: khong xac nhan duoc PRODUCE/QUICK REFILL — dung")
            val failShot = debugShot("craft_unknown_btn_${card.name}")
            recordCraftFailure(
                card.name, "action_button_unknown",
                "Không nhận diện được nút PRODUCE hoặc QUICK REFILL", failShot
            )
            return false
        }
        log("${card.name}: insufficient=$insufficient btn=(${btn.cx},${btn.cy})")
        craftEvent("craft_action", "refillNeeded" to insufficient)
        if (!craftTap(if (insufficient) "quick_refill_open" else "produce", btn.cx, btn.cy)) {
            recordCraftFailure(
                card.name, "craft_action_tap",
                "Không bấm được nút PRODUCE / QUICK REFILL", debugShot("craft_tap_fail_${card.name}")
            )
            return false
        }

        if (insufficient) {
            val shot = awaitForgeFrame("${card.name} refill popup", 7000) { fillAllOpen(it) }
            craftEvent("refill_popup", "seen" to (shot != null))
            if (shot == null) {
                val ev = craftEvidence("no_fillall")
                craftEvent("craft_failed", "stage" to "refill_popup", "screenshot" to ev)
                log("${card.name}: khong thay popup FILL ALL — KHONG mua")
                val dbgShot = debugShot("no_fillall_${card.name}")
                recordCraftFailure(
                    card.name, "refill_popup_missing",
                    "Không mở được popup mua nguyên liệu (FILL ALL)",
                    craftEvidenceFile(ev) ?: dbgShot
                )
                back(); sleep(1500)
                return false
            }
            val confirm = fillAllConfirmButton(shot)
            if (confirm == null) {
                val ev = craftEvidence("refill_confirm_missing", shot)
                recycle(shot)
                craftEvent("craft_failed", "stage" to "refill_confirm_missing", "screenshot" to ev)
                recordCraftFailure(
                    card.name, "refill_confirm_missing",
                    "Không thấy nút xác nhận tổng giá trong popup FILL ALL",
                    craftEvidenceFile(ev)
                )
                return false
            }
            craftEvent("refill_popup_observed", "confirmX" to confirm.cx, "confirmY" to confirm.cy,
                "screenshot" to craftEvidence("refill_popup_before_confirm", shot))
            recycle(shot)
            log("FILL ALL: bam nut tong gia de mua cac nguyen lieu")
            if (!craftTap("refill_confirm", confirm.cx, confirm.cy, 180L)) {
                recordCraftFailure(
                    card.name, "refill_confirm_tap",
                    "Không bấm được nút mua nguyên liệu trong FILL ALL", debugShot("refill_tap_fail_${card.name}")
                )
                return false
            }
            // A sold-out offer can open NEW PRICING before the recipe is ready.
            // Its remaining materials need Select All and another price confirmation.
            fun readyToProduce(screen: Bitmap): Boolean = forgeMatch(screen, "craft_filters", 0.80) != null &&
                !fillAllOpen(screen) && forgeMatch(screen, "btn_produce_craft", 0.85) != null && actionButton(screen) != null
            fun newPricingOpen(screen: Bitmap): Boolean = forgeMatch(screen, "pricing_alert_title", 0.85) != null
            fun allPricingMaterialsSelected(screen: Bitmap): Boolean {
                var tickPixels = 0
                val x0 = DisplayScaler.centerX(438, screen.width)
                val x1 = DisplayScaler.centerX(465, screen.width)
                for (y in 858 until 884) for (x in x0 until x1) {
                    if (x >= screen.width || y >= screen.height) continue
                    val color = screen.getPixel(x, y)
                    if (minOf(Color.red(color), Color.green(color), Color.blue(color)) > 180 &&
                        maxOf(Color.red(color), Color.green(color), Color.blue(color)) -
                        minOf(Color.red(color), Color.green(color), Color.blue(color)) < 50
                    ) tickPixels++
                }
                return tickPixels >= 20
            }
            fun pricingOfferPixels(screen: Bitmap): IntArray {
                // Read the price column only; previews and checkbox animations must not cause a retry.
                val pixels = IntArray(320 * 550)
                val x0 = DisplayScaler.centerX(1700, screen.width).coerceAtMost((screen.width - 320).coerceAtLeast(0))
                screen.getPixels(pixels, 0, 320, x0, 255, 320, 550)
                return pixels
            }
            fun pricingOffersChanged(before: IntArray, screen: Bitmap): Boolean {
                val after = pricingOfferPixels(screen)
                var changed = 0
                for (i in before.indices step 2) {
                    if (kotlin.math.abs(Color.red(before[i]) - Color.red(after[i])) > 45 ||
                        kotlin.math.abs(Color.green(before[i]) - Color.green(after[i])) > 45 ||
                        kotlin.math.abs(Color.blue(before[i]) - Color.blue(after[i])) > 45
                    ) changed++
                    if (changed >= 20) return true
                }
                return false
            }
            fun purchaseModalClose(screen: Bitmap): Vision.Match? {
                if (newPricingOpen(screen) || fillAllOpen(screen) || forgeMatch(screen, "fillall_title", 0.82) != null) return null
                val template = Vision.loadAnchor(svc, "btn_close_x2") ?: return null
                return Vision.findIn(screen, template, DisplayScaler.rightX(1780, screen.width), 0, screen.width, 340, 0.80, 0)
            }
            fun purchaseState(screen: Bitmap?): String = when {
                screen == null -> if (stopRequested) "STOPPED" else "TIMEOUT"
                newPricingOpen(screen) -> "NEW_PRICING"
                readyToProduce(screen) -> "PRODUCE"
                fillAllOpen(screen) || forgeMatch(screen, "fillall_title", 0.82) != null -> "FILL_ALL"
                forgeMatch(screen, "craft_filters", 0.80) != null -> "CRAFT_SCREEN"
                forgeMatch(screen, "bs_enter") != null -> "FACILITY_CARDS"
                purchaseModalClose(screen) != null -> "PURCHASE_POPUP"
                else -> "UNKNOWN"
            }
            var afterBuy = awaitForgeFrame("${card.name} produce or purchase popup", 7000, 2) {
                readyToProduce(it) || newPricingOpen(it) || purchaseModalClose(it) != null
            }
            craftEvent("purchase_wait", "stage" to "initial", "result" to purchaseState(afterBuy))
            if (afterBuy == null) {
                val stillOpen = screenshot()
                val retry = try {
                    val pricingTitleDetected = stillOpen != null && newPricingOpen(stillOpen)
                    val fillAllTitleDetected = stillOpen != null && forgeMatch(stillOpen, "fillall_title", 0.82) != null
                    val state = purchaseState(stillOpen)
                    craftEvent("purchase_state", "stage" to "initial_timeout", "state" to state,
                        "pricingTitleDetected" to pricingTitleDetected, "fillAllTitleDetected" to fillAllTitleDetected,
                        "screenshot" to stillOpen?.let { craftEvidence("after_initial_confirm_timeout", it) })
                    if (stillOpen != null && !pricingTitleDetected && fillAllTitleDetected) fillAllConfirmButton(stillOpen) else null
                } finally { recycle(stillOpen) }
                if (retry != null) {
                    log("${card.name}: FILL ALL van mo voi nut xanh — thu confirm lai mot lan")
                    if (!craftTap("refill_confirm_retry", retry.cx, retry.cy, 180L)) {
                        recordCraftFailure(
                            card.name, "refill_confirm_retry_tap",
                            "Không bấm lại được nút mua nguyên liệu trong FILL ALL", debugShot("refill_retry_fail_${card.name}")
                        )
                        return false
                    }
                    afterBuy = awaitForgeFrame("${card.name} produce after refill retry", 12000, 2) {
                        readyToProduce(it) || newPricingOpen(it) || purchaseModalClose(it) != null
                    }
                    craftEvent("purchase_wait", "stage" to "refill_retry", "result" to purchaseState(afterBuy))
                }
            }
            try {
            var pricingAttempt = 0
            while (!stopRequested && afterBuy?.let { newPricingOpen(it) } == true && pricingAttempt < 3) {
                pricingAttempt++
                log("${card.name}: NEW PRICING lan $pricingAttempt — Select All roi confirm gia moi")
                craftEvent("new_pricing_detected", "pricingAttempt" to pricingAttempt,
                    "screenshot" to craftEvidence("new_pricing_${pricingAttempt}_before", afterBuy))
                val alreadySelected = allPricingMaterialsSelected(afterBuy!!)
                craftEvent("new_pricing_select_all_state", "pricingAttempt" to pricingAttempt, "selected" to alreadySelected)
                if (!alreadySelected && !craftTap("new_pricing_select_all", cx(450), 870, 160L)) {
                    recordCraftFailure(
                        card.name, "new_pricing_select_all_tap",
                        "Không chọn được Select All trong popup NEW PRICING", debugShot("new_pricing_fail_${card.name}")
                    )
                    return false
                }
                val selected = awaitForgeFrame("${card.name} new pricing selection $pricingAttempt", 3000, 2) {
                    newPricingOpen(it) && allPricingMaterialsSelected(it)
                }
                if (selected == null) {
                    val ev = craftEvidence("new_pricing_${pricingAttempt}_selection_failed")
                    craftEvent("craft_failed", "stage" to "new_pricing_selection", "pricingAttempt" to pricingAttempt,
                        "screenshot" to ev)
                    recordCraftFailure(
                        card.name, "new_pricing_selection",
                        "Không chọn được nguyên liệu trong popup cập nhật giá (NEW PRICING)",
                        craftEvidenceFile(ev)
                    )
                    return false
                }
                val updatedPrice = fillAllConfirmButton(selected)
                val offersBeforeConfirm = pricingOfferPixels(selected)
                craftEvent("new_pricing_selection", "pricingAttempt" to pricingAttempt,
                    "screenshot" to craftEvidence("new_pricing_${pricingAttempt}_selected", selected))
                recycle(selected)
                if (updatedPrice == null) {
                    val ev = craftEvidence("new_pricing_${pricingAttempt}_no_confirm")
                    craftEvent("craft_failed", "stage" to "new_pricing_confirm_missing", "pricingAttempt" to pricingAttempt,
                        "screenshot" to ev)
                    recordCraftFailure(
                        card.name, "new_pricing_confirm_missing",
                        "Không thấy nút xác nhận giá mới (NEW PRICING)",
                        craftEvidenceFile(ev)
                    )
                    return false
                }
                if (!craftTap("new_pricing_confirm", updatedPrice.cx, updatedPrice.cy, 180L)) {
                    recordCraftFailure(
                        card.name, "new_pricing_confirm_tap",
                        "Không bấm được nút xác nhận giá mới (NEW PRICING)", debugShot("new_pricing_confirm_fail_${card.name}")
                    )
                    return false
                }
                recycle(afterBuy)
                afterBuy = awaitForgeFrame("${card.name} produce after new pricing $pricingAttempt", 12000, 2) {
                    readyToProduce(it) || purchaseModalClose(it) != null ||
                        (newPricingOpen(it) && (!allPricingMaterialsSelected(it) || pricingOffersChanged(offersBeforeConfirm, it)))
                }
                craftEvent("purchase_wait", "stage" to "new_pricing", "pricingAttempt" to pricingAttempt,
                    "result" to purchaseState(afterBuy),
                    "screenshot" to if (afterBuy == null) craftEvidence("new_pricing_${pricingAttempt}_timeout") else null)
            }
            if (afterBuy?.let { newPricingOpen(it) } == true) {
                craftEvent("craft_failed", "stage" to "new_pricing_retry_limit", "attempts" to pricingAttempt,
                    "screenshot" to craftEvidence("new_pricing_retry_limit", afterBuy))
            }
            val close = afterBuy?.takeUnless { readyToProduce(it) }?.let { purchaseModalClose(it) }
            if (close != null) {
                if (!craftTap("purchase_popup_close", close.cx, close.cy)) {
                    recordCraftFailure(
                        card.name, "purchase_popup_close",
                        "Không đóng được popup sau khi mua nguyên liệu", debugShot("purchase_popup_fail_${card.name}")
                    )
                    return false
                }
                val next = awaitForgeFrame("${card.name} produce after purchase popup", 10000, 2) { readyToProduce(it) }
                recycle(afterBuy)
                afterBuy = next
            }
            val produce = afterBuy?.takeIf { readyToProduce(it) }?.let { actionButton(it) }
            if (produce == null) {
                val failedFrame = screenshot()
                val failedState = purchaseState(failedFrame)
                val failureEvidence = craftEvidence("no_produce", failedFrame)
                recycle(failedFrame)
                craftEvent("purchase_state", "stage" to "produce_missing", "state" to failedState,
                    "pricingTitleDetected" to (failedState == "NEW_PRICING"),
                    "fillAllTitleDetected" to (failedState == "FILL_ALL"), "screenshot" to failureEvidence)
                craftEvent("craft_failed", "stage" to "produce_missing", "screenState" to failedState,
                    "screenshot" to failureEvidence)
                log("${card.name}: mua nguyen lieu xong nhung khong thay PRODUCE — dung")
                val dbgShot = debugShot("no_produce_${card.name}")
                recordCraftFailure(
                    card.name, "produce_missing",
                    "Mua nguyên liệu (FILL ALL) xong nhưng không thấy nút PRODUCE (nghi kho Stash đầy, thiếu tiền hoặc lỗi chợ)",
                    craftEvidenceFile(failureEvidence) ?: dbgShot
                )
                AccountsStore.setFinish(
                    svc.applicationContext, currentAccount ?: "unknown", card.name,
                    System.currentTimeMillis() + 10 * 60_000L
                )
                back(); sleep(1500)
                return false
            }
            craftEvent("produce_ready")
            if (!craftTap("produce_after_refill", produce.cx, produce.cy)) {
                recordCraftFailure(
                    card.name, "produce_tap_failed",
                    "Không bấm được nút PRODUCE sau khi mua nguyên liệu", debugShot("produce_tap_fail_${card.name}")
                )
                return false
            }
            log("${card.name}: PRODUCE sau refill")
            } finally { recycle(afterBuy) }
        }

        // confirm the craft started: the green action button must be gone
        val startedFrame = awaitForgeFrame("${card.name} production started", 8000, 2) {
            forgeMatch(it, "craft_filters", 0.80) != null && !fillAllOpen(it) && actionButton(it) == null
        }
        val started = startedFrame != null
        val unconfirmedEvidence = if (!started) craftEvidence("craft_unconfirmed") else null
        craftEvent("production_confirmed", "started" to started, "screenshot" to unconfirmedEvidence)
        recycle(startedFrame)
        if (!started) {
            log("${card.name}: khong xac nhan duoc craft — KHONG ghi timer")
            val dbgShot = debugShot("craft_unconfirmed_${card.name}")
            recordCraftFailure(
                card.name, "craft_unconfirmed",
                "Đã bấm PRODUCE nhưng không xác nhận được bắt đầu chế tác (nghi kho Stash đầy hoặc lỗi mạng)",
                craftEvidenceFile(unconfirmedEvidence) ?: dbgShot
            )
            // retry soon: the furnace is idle, a long stale finish would hide it
            AccountsStore.setFinish(
                svc.applicationContext, currentAccount ?: "unknown", card.name,
                System.currentTimeMillis() + 10 * 60_000L
            )
            back(); sleep(1500)
            return false
        }

        // the truth is the card timer: leave the craft screen and read it
        back()
        val cardsFrame = awaitForgeFrame("${card.name} return to facility cards", 8000) { forgeMatch(it, "bs_enter") != null }
        if (cardsFrame == null) {
            reorient()
        }
        recycle(cardsFrame)
        reorient()
        var secs: Long? = null
        for (i in 0 until 3) {
            val s = screenshot() ?: continue
            val onCards = matchOn(s, "bs_enter", 0.85) != null
            if (!onCards) { recycle(s); reorient(); continue }
            secs = try { readCardTimer(card, s) } finally { recycle(s) }
            if (secs != null) break
            sleep(1500)
        }
        if (secs != null) {
            val finishAt = System.currentTimeMillis() + secs * 1000
            AccountsStore.setFinish(svc.applicationContext, currentAccount ?: "unknown", card.name, finishAt)
            craftEvent("craft_complete", "cardSeconds" to secs, "finishAt" to finishAt)
            val fmt = java.text.SimpleDateFormat("HH:mm", java.util.Locale.US)
            log("${card.name}: da đuc, card con ${secs / 3600}h${(secs % 3600) / 60}m — finish ~ ${fmt.format(java.util.Date(finishAt))}")
        } else {
            craftEvent("timer_unreadable")
            markRecheck(card, "đuc xong nhung khong doc duoc timer")
        }

        // armor: sell EXACTLY the piece just collected (icon captured at OBTAINED)
        if (collected?.ledgerSaved == true && sortedForCollection && card.name == "armor") {
            val prefs = svc.getSharedPreferences("fbot_accounts", android.content.Context.MODE_PRIVATE)
            val autoSell = prefs.getBoolean("auto_sell", false)
            val sell = sellArmorOnce(dryRun = !autoSell)
            log("sell armor: $sell")
            craftEvent("armor_sell_result", "autoSell" to autoSell, "result" to sell)
            if (if (autoSell) sell != "da list 1 armor" else !sell.startsWith("dry-run OK")) {
                val failShot = debugShot("armor_sell_fail")
                recordCraftFailure(
                    card.name, "armor_sell_failed",
                    "Lỗi tự bán giáp sau khi nhận: $sell", failShot
                )
                return false
            }
        } else if (collectFirst && card.name == "armor") {
            log("sell armor: bo qua vi chua xac nhan nhan moi/icon moi/SORT")
        }
        return true
    }

    /** Record the finish timestamp for a facility we just started crafting.
     *  Keyed PER ACCOUNT x PER FACILITY.
     *  secs = the REAL time left read from the card; null = recheck later. */
    fun recordFinish(ctx: android.content.Context, card: Facility, secs: Long? = null) {
        val acc = currentAccount ?: "unknown"
        if (secs == null || secs <= 0) {
            AccountsStore.setFinish(ctx, acc, card.name, System.currentTimeMillis() + 45 * 60_000L)
            log("${card.name}: khong co timer that — hen xem lai sau 45 phut")
            return
        }
        val finishAt = System.currentTimeMillis() + secs * 1000
        AccountsStore.setFinish(ctx, acc, card.name, finishAt)
        val fmt = java.text.SimpleDateFormat("HH:mm", java.util.Locale.US)
        log("${card.name}: finish ~ ${fmt.format(java.util.Date(finishAt))}")
    }

    // ---------------- login / logout (proven steps) ----------------

    private fun openSettingsLogout(): Boolean {
        val current = screenshot() ?: return false
        try {
            if (forgeMatch(current, "settings_title") == null) {
                if (forgeMatch(current, "lobby_prepare") == null || forgeMatch(current, "bs_tab") == null) return false
                if (!tapAndWait(rx(2250), 56)) return false
            }
        } finally {
            recycle(current)
        }
        val settings = awaitForgeFrame("logout settings", 8000) {
            forgeMatch(it, "settings_title") != null && forgeMatch(it, "btn_logout", 0.72) != null
        } ?: return false
        val logout = try { forgeMatch(settings, "btn_logout", 0.72) } finally { recycle(settings) } ?: return false
        if (!tapAndWait(logout.cx, logout.cy)) return false
        currentAccount = null
        val confirmation = awaitForgeFrame("logout confirmation", 8000) {
            providerLoginVisible(it) ||
                (forgeMatch(it, "btn_cancel", 0.80) != null && forgeMatch(it, "compliance_ok", 0.80) != null)
        } ?: return false
        try {
            if (!providerLoginVisible(confirmation)) {
                val confirm = forgeMatch(confirmation, "compliance_ok", 0.80) ?: return false
                if (!tapAndWait(confirm.cx, confirm.cy)) return false
            }
        } finally { recycle(confirmation) }
        val reachedLogin = waitLoginScreen()
        if (reachedLogin) {
            AccountsStore.setRetainedSessionAccount(svc.applicationContext, "")
        }
        return reachedLogin
    }

    /** Report observed human verification and leave its controls untouched. */
    private fun loginVerificationRequired(account: String?): Boolean {
        if (!LoginAccessibility.verificationRequired(svc.rootInActiveWindow)) return false
        log("DUNG: Garena CAPTCHA — can xu ly truc tiep tren dien thoai")
        CraftEventLog.record(svc.applicationContext, "login_verification_required", account, null,
            "reason" to "observed Garena verification controls")
        debugShot("login_verification_${account ?: "unknown"}")
        return true
    }

    private fun providerLoginVisible(screen: Bitmap): Boolean =
        LoginVision.providerButton(svc, screen) != null ||
            (screen.width < screen.height && matchOn(screen, "login_guest", 0.85) != null)

    private fun waitLoginScreen(): Boolean {
        val t0 = System.currentTimeMillis()
        while (System.currentTimeMillis() - t0 < 180_000 && !stopRequested) {
            val scr = screenshot() ?: continue
            val ready = try {
                matchOn(scr, "exit_title", 0.85) == null &&
                    (providerLoginVisible(scr) || loginFormVisible())
            } finally { recycle(scr) }
            if (ready) return true
            Thread.sleep(if (forgeMode) 350 else 2000)
        }
        return false
    }

    private fun loginFormVisible(): Boolean {
        val editables = collectEditables()
        return try {
            editables.any { it.isPassword } && editables.any { !it.isPassword }
        } finally { editables.forEach { it.recycle() } }
    }

    /** Dismiss only Garena's optional registration form via its explicit Register Later button. */
    private fun skipOptionalRegistration(): Boolean {
        val root = svc.rootInActiveWindow ?: return false
        var title = false
        var later: AccessibilityNodeInfo? = null
        fun walk(node: AccessibilityNodeInfo, depth: Int) {
            if (depth > 25) return
            if (node.packageName?.toString() == "com.garena.game.df" && node.isVisibleToUser) {
                if (node.text?.toString() == "Đăng ký thông tin người dùng") title = true
                if (node.className?.toString() == "android.widget.Button" && node.isEnabled &&
                    node.text?.toString() == "Đ.KÝ SAU") later = AccessibilityNodeInfo.obtain(node)
            }
            for (i in 0 until node.childCount) {
                val child = node.getChild(i) ?: continue
                try { walk(child, depth + 1) } finally { child.recycle() }
            }
        }
        try {
            if (root.packageName?.toString() != "com.garena.game.df") return false
            walk(root, 0)
            if (!title) return false
            val button = later ?: return false
            val bounds = android.graphics.Rect().also { button.getBoundsInScreen(it) }
            log("login: optional registration — Register Later")
            return tapAndWaitPhysical(bounds.centerX(), bounds.centerY())
        } finally { later?.recycle(); root.recycle() }
    }

    /** Active account currently being handled by this engine (for safe stop-on-disable). */
    fun activeAccount(): String? = currentAccount ?: targetAccount

    /** Human-friendly facility label for notifications. */
    private fun facilityDisplayName(name: String): String = when (name) {
        "cyber" -> "Tech Center (cyber)"
        "workbench" -> "Workbench (workbench)"
        "pharmacy" -> "Pharmacy (pharmacy)"
        "armor" -> "Armor Bench (armor)"
        else -> name
    }

    /**
     * Permanently disable an account when crafting/collecting fails (e.g. Stash full,
     * insufficient funds, market refill error) and notify Telegram with the failure
     * screenshot so the user can clean Stash and re-enable the account manually.
     */
    private fun disableAccountAfterCraftFailure(
        ctx: android.content.Context,
        account: AccountsStore.Account,
        failure: CraftFailure
    ) {
        val disabled = AccountsStore.setAccountEnabled(ctx, account.label, false)
        val facLabel = facilityDisplayName(failure.facility)
        log("forge: ${account.label} — TU DONG TAT account do loi duc do ($facLabel / ${failure.stage}: ${failure.reason}) saved=$disabled")
        CraftEventLog.record(
            ctx, "account_auto_disabled_craft_fail", account.label, failure.facility,
            "stage" to failure.stage,
            "reason" to failure.reason,
            "screenshot" to failure.screenshotFile?.name,
            "disabled" to disabled
        )
        if (!Telegram.configured(ctx)) return
        val display = if (account.name.isNotBlank() && account.name != account.label) {
            "${account.name} (${account.label})"
        } else {
            account.label
        }
        val caption = buildString {
            append("⚠️ Fbot: Đã tự động TẮT tài khoản ").append(display).append('\n')
            append("Xưởng: ").append(facLabel).append('\n')
            append("Lý do: ").append(failure.reason).append('\n')
            append("👉 Hãy vào game kiểm tra/dọn kho đồ (Stash), sau đó bật lại tài khoản trên App hoặc Website.")
        }.take(950)
        val shotFile = failure.screenshotFile
        val appCtx = ctx.applicationContext
        Thread {
            try {
                val bytes = if (shotFile != null && shotFile.isFile) {
                    try { shotFile.readBytes() } catch (_: Exception) { null }
                } else null
                if (bytes != null && bytes.isNotEmpty()) {
                    val photoRes = Telegram.sendPhotoDetailed(appCtx, bytes, caption)
                    if (photoRes.outcome == Telegram.Outcome.FAILED) {
                        Telegram.sendMessage(appCtx, caption)
                    }
                } else {
                    Telegram.sendMessage(appCtx, caption)
                }
            } catch (e: Exception) {
                android.util.Log.w("FBOT", "craft-fail telegram notify failed: ${e.message}")
            }
        }.apply { isDaemon = true; start() }
    }

    /** Pause an account for 4 hours on login conflict/kick so the bot does not retry repeatedly. */
    private fun pauseAccountForConflict(account: AccountsStore.Account?, reason: String, note: String) {
        val label = account?.label ?: currentAccount ?: targetAccount ?: return
        val ctx = svc.applicationContext
        val until = AccountsStore.pauseAccount(ctx, label, AccountsStore.CONFLICT_PAUSE_MS, reason)
        val fmt = java.text.SimpleDateFormat("HH:mm dd/MM", java.util.Locale.US)
        val untilText = fmt.format(java.util.Date(until))
        log("login: $label — $note -> tam tat 4 gio (tu bat lai luc $untilText)")
        CraftEventLog.record(ctx, "account_paused_4h", label, null,
            "reason" to reason, "pausedHours" to 4, "pausedUntil" to until)
        CloudSync.syncAsync(ctx, localOverride = false)
        if (Telegram.configured(ctx)) {
            val display = account?.displayName ?: label
            Thread {
                try {
                    Telegram.sendMessage(
                        ctx,
                        "Tạm tắt $display trong 4 giờ (tự bật lại lúc $untilText): $note."
                    )
                } catch (_: Exception) {}
            }.start()
        }
    }

    /**
     * Detect Delta Force's "You are in a match on another platform" dialog.
     * NEVER tap the green right button (which kicks the player out of their live match).
     * Instead tap CANCEL LOGIN, pause this account for 4 hours (auto-resumes after 4h), and back off.
     */
    private fun handleActiveMatchElsewhere(screen: Bitmap, account: AccountsStore.Account?): Boolean {
        if (matchOn(screen, "match_elsewhere_title", 0.85) == null) return false
        val cancelBtn = matchOn(screen, "btn_cancel_login", 0.82) ?: return false
        tapAndWait(cancelBtn.cx, cancelBtn.cy)
        val closed = awaitForgeFrame("match elsewhere canceled", 6000) {
            matchOn(it, "match_elsewhere_title", 0.85) == null
        }
        recycle(closed)
        AccountsStore.setRetainedSessionAccount(svc.applicationContext, "")
        pauseAccountForConflict(account, "active_match_elsewhere", "đang trong trận ở máy khác (đã bấm CANCEL LOGIN)")
        return true
    }

    private fun loginAccount(account: AccountsStore.Account): Boolean {
        currentAccount = null
        targetAccount = account.label
        fun isLogin(screen: Bitmap): Boolean = providerLoginVisible(screen) || loginFormVisible()
        fun popupTitle(screen: Bitmap): String? = when {
            matchOn(screen, "exit_title", 0.85) != null -> "exit_title"
            matchOn(screen, "compliance_title", 0.85) != null -> "compliance_title"
            else -> null
        }
        // Buttons look identical across these dialogs; the title owns the action.
        fun handleLoginPopup(screen: Bitmap): Boolean? {
            val title = popupTitle(screen) ?: return null
            val exit = title == "exit_title"
            val button = matchOn(screen, if (exit) "btn_cancel" else "compliance_ok", if (exit) 0.80 else 0.85)
                ?: return false
            log(if (exit) "login: exit popup — CANCEL" else "login: compliance popup — OK")
            if (!tapAndWait(button.cx, button.cy)) return false
            val closed = awaitForgeFrame("login popup closed", 8000) { matchOn(it, title, 0.85) == null }
            val result = closed != null
            recycle(closed)
            return result
        }
        val first = screenshot() ?: return false
        val firstMatchElsewhere = try { handleActiveMatchElsewhere(first, account) } finally { recycle(first) }
        if (firstMatchElsewhere) return false
        val first2 = screenshot() ?: return false
        val firstPopupFailed = try { handleLoginPopup(first2) == false } finally { recycle(first2) }
        if (firstPopupFailed) return false
        if (!waitLoginScreen()) {
            log("khong thay man hinh login")
            return false
        }
        log("login screen: ${account.label}")
        // Sample only the checkmark interior; the old landscape box included bright background.
        fun tosHits(screen: Bitmap): Int {
            val land = screen.width > screen.height
            val xa = if (land) DisplayScaler.centerX(848, screen.width) else 840
            val xb = if (land) DisplayScaler.centerX(862, screen.width) else 868
            val ya = if (land) 970 else 962
            val yb = if (land) 984 else 988
            var bright = 0
            for (y in ya..yb) for (x in xa..xb) {
                if (x >= screen.width || y >= screen.height) continue
                val c = screen.getPixel(x, y)
                if ((Color.red(c) * 3 + Color.green(c) * 6 + Color.blue(c)) / 10 > 150) bright++
            }
            return bright
        }
        val tosShot = screenshot() ?: return false
        val tosPopupFailed = try { handleLoginPopup(tosShot) == false } finally { recycle(tosShot) }
        if (tosPopupFailed) return false
        val tosFrame = awaitForgeFrame("login before TOS", 6000) { isLogin(it) && popupTitle(it) == null } ?: return false
        try {
            if (!providerLoginVisible(tosFrame)) {
                log("login: credential form already open, skip provider TOS")
            } else if (tosHits(tosFrame) < 8) {
                val land = tosFrame.width > tosFrame.height
                val tosX = if (land) DisplayScaler.centerX(855, tosFrame.width) else 851
                if (!tapAndWait(tosX, if (land) 978 else 967)) return false
                val confirmed = awaitForgeFrame("TOS checked", 8000, 2) { tosHits(it) >= 8 }
                    ?: run { log("TOS: chua xac nhan sau mot tap — dung"); return false }
                try { log("TOS da tick bright=${tosHits(confirmed)}") } finally { recycle(confirmed) }
            } else log("TOS da tick (giu nguyen)")
        } finally {
            recycle(tosFrame)
        }

        // Only game-owned visible credential fields may receive saved credentials.
        var filled = false
        for (attempt in 0 until 10) {
            if (stopRequested) return false
            val editables = collectEditables()
            val hasForm = editables.any { it.isPassword } && editables.any { !it.isPassword }
            if (hasForm) {
                fun setOn(node: AccessibilityNodeInfo?, value: String): Boolean {
                    if (node == null) return false
                    for (retry in 0 until 3) {
                        if (stopRequested) return false
                        try {
                            if (!node.refresh() || node.packageName?.toString() != "com.garena.game.df" ||
                                !node.isVisibleToUser || !node.isEnabled || !node.isEditable) return false
                            node.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
                            val wrote = node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, android.os.Bundle().apply {
                                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, value)
                            })
                            sleep(700)
                            if (wrote && node.refresh() && (if (node.isPassword) node.text?.length == value.length
                                else node.text?.toString() == value)) return true
                            log("login: field write not confirmed, retry=${retry + 1}")
                        } catch (e: Exception) {
                            log("login: field write failed (${e.javaClass.simpleName})")
                        }
                    }
                    return false
                }
                val idOk = try { setOn(editables.firstOrNull { !it.isPassword }, account.garenaId) }
                    finally { editables.forEach { it.recycle() } }
                // Focus/IME can rebuild the WebView tree; reacquire the password node.
                val fresh = collectEditables()
                val pwOk = try { setOn(fresh.firstOrNull { it.isPassword }, account.password) }
                    finally { fresh.forEach { it.recycle() } }
                log("login ${account.label}: form fields confirmed id=$idOk pw=$pwOk attempt=$attempt")
                if (idOk && pwOk) { filled = true; break }
            } else {
                editables.forEach { it.recycle() }
                val frame = screenshot() ?: continue
                try {
                    if (handleActiveMatchElsewhere(frame, account)) { currentAccount = null; return false }
                    val popup = handleLoginPopup(frame)
                    if (popup == false) { currentAccount = null; return false }
                    if (popup == true) continue
                    val provider = LoginVision.providerButton(svc, frame)
                    if (provider != null) {
                        log("login: tap Garena (${provider.cx},${provider.cy}) attempt=$attempt")
                        if (!tapAndWait(provider.cx, provider.cy)) return false
                    } else {
                        log("login: waiting for game credential form attempt=$attempt")
                    }
                } finally { recycle(frame) }
            }
            sleep(2500)
        }
        if (!filled) {
            log("login ${account.label}: cannot confirm credential fields")
            debugShot("form_fail_${account.label}")
            return false
        }
        // MIUI can omit the IME from accessibility windows even while Gboard is
        // covering Login Now. Hide it through the keyboard controller, never BACK.
        val keyboard = svc.softKeyboardController
        val previousMode = keyboard.showMode
        try {
            log("login: hide keyboard accepted=${keyboard.setShowMode(AccessibilityService.SHOW_MODE_HIDDEN)}")
            val submitFrame = awaitForgeFrame("Login Now ready", 10000, 2) {
                loginFormVisible() && LoginVision.submitButton(it) != null
            } ?: run {
                log("login: Login Now not visible on credential form")
                debugShot("no_login_now_${account.label}")
                return false
            }
            val submit = try { LoginVision.submitButton(submitFrame) } finally { recycle(submitFrame) }
                ?: return false
            if (!tapAndWait(submit.cx, submit.cy)) return false
        } finally {
            keyboard.setShowMode(previousMode)
        }
        log("submitted ${account.label}")

        val t0 = System.currentTimeMillis()
        var popupTries = 0
        var lastLoginState = "unknown"
        var backOnGameLoginSince = 0L
        while (System.currentTimeMillis() - t0 < 180_000 && !stopRequested) {
            if (loginVerificationRequired(account.label)) return false
            val s2 = screenshot() ?: continue
            try {
                if (handleActiveMatchElsewhere(s2, account)) { currentAccount = null; return false }
                val inLobby = lobbyVisible(s2)
                val state = when {
                    inLobby -> "lobby"
                    loginFormVisible() -> "web_auth_form"
                    providerLoginVisible(s2) -> "game_login"
                    else -> "other_screen"
                }
                if (state != lastLoginState) {
                    lastLoginState = state
                    log("login state after submit=${state}")
                }
                // If the game bounces back to provider login and stays >=15s after submitting
                // credentials (e.g. kicked by another device login), pause this account for 4h.
                if (state == "game_login") {
                    val now = System.currentTimeMillis()
                    if (backOnGameLoginSince == 0L) backOnGameLoginSince = now
                    else if (now - backOnGameLoginSince >= 15_000L) {
                        debugShot("login_stuck_${account.label}")
                        pauseAccountForConflict(account, "login_kicked_to_login", "bị đá về màn đăng nhập sau khi login (có thể đang đăng nhập máy khác)")
                        return false
                    }
                } else {
                    backOnGameLoginSince = 0L
                }
                if (inLobby) {
                    val stable = awaitForgeFrame("authenticated lobby stable", 10000, 2) { lobbyVisible(it) }
                    if (stable == null) continue
                    recycle(stable)
                    sleep(3000)
                    dismissPopups()
                    val identityFrame = screenshot()
                    val identityLearned = if (identityFrame == null) false else try {
                        lobbyVisible(identityFrame) &&
                            GameSessionIdentity.rememberAuthenticated(svc.applicationContext, account, identityFrame)
                    } finally { recycle(identityFrame) }
                    currentAccount = account.label
                    CraftEventLog.record(svc.applicationContext, "account_session_authenticated", account.label, null,
                        "identityLearned" to identityLearned)
                    log("lobby OK: ${account.label}; session identity learned=$identityLearned")
                    return true
                }
                if (popupTries < 6 && (skipOptionalRegistration() || continueSeasonSummary(s2))) {
                    popupTries++
                    sleep(1000)
                    continue
                }
                // a promo/event modal can cover the lobby right after login — close it
                if (popupTries < 6 && closeModalX(s2)) {
                    popupTries++
                    sleep(2500)
                    continue
                }
                Thread.sleep(if (forgeMode) 350 else 2500)
            } finally {
                recycle(s2)
            }
        }
        log("login ${account.label} khong len lobby (state=$lastLoginState; OTP/captcha?)")
        debugShot("login_stuck_${account.label}")
        return false
    }

    /** Editable nodes visible to accessibility (WebView form fields). */
    private fun collectEditables(): List<AccessibilityNodeInfo> {
        val out = mutableListOf<AccessibilityNodeInfo>()
        val root = svc.rootInActiveWindow ?: return out
        if (root.packageName?.toString() != "com.garena.game.df") {
            root.recycle()
            return out
        }
        fun walk(node: AccessibilityNodeInfo?, depth: Int) {
            if (node == null || out.size >= 4 || depth > 25) return
            if (node.packageName?.toString() == "com.garena.game.df" &&
                node.className?.toString() == "android.widget.EditText" &&
                node.isEditable && node.isVisibleToUser && node.isEnabled) out.add(node)
            for (i in 0 until node.childCount) {
                val child = node.getChild(i) ?: continue
                walk(child, depth + 1)
                if (child !in out) child.recycle()
            }
        }
        walk(root, 0)
        if (root !in out) root.recycle()
        return out
    }

    private fun dismissPopups() {
        for (i in 0 until 4) {
            val scr = screenshot() ?: return
            val m = try {
                val tpl = Vision.loadAnchor(svc, "btn_close_x2") ?: return
                Vision.find(scr, tpl, 0.80) ?: return
            } finally { recycle(scr) }
            tap(m.cx, m.cy)
            sleep(2500)
        }
    }

    // ---------------- multi-account loop ----------------

    /**
     * Multi-account pass.
     *
     * [forceAll] = true  : user pressed CHẠY NGAY — inspect all 4 furnaces.
     * [forceAll] = false : scheduled wake — only the furnaces whose timer is due
     *   (finish time reached, or never recorded). An account with nothing due is
     *   NOT logged into at all; a due GROUP of furnaces is handled in one login.
     */
    fun runAllAccounts(ctx: android.content.Context, forceAll: Boolean = true): String {
        if (stopRequested) return "stopped"
        if (busy || running) return "already running"
        busy = true
        running = true
        forgeMode = true
        holdScreen()
        var sessionReady = false
        val autoDisabledLabels = mutableListOf<String>()
        try {
            if (AccountsStore.cloudConfigured(ctx)) {
                try { CloudSync.syncNow(ctx, localOverride = false) } catch (_: Exception) {}
                if (stopRequested) return "stopped"
            }
            val accountsRaw = AccountsStore.load(ctx)
                .filter { it.enabled && it.garenaId.isNotBlank() && it.password.isNotBlank() }
            if (accountsRaw.isEmpty()) return "khong co account nao"
            val finishes = AccountsStore.finishTimes(ctx)
            val now0 = System.currentTimeMillis()
            val skinOn = AccountsStore.skinEnabled(ctx)
            val skinAcc = AccountsStore.skinAccount(ctx)
            val skinDue = skinOn &&
                now0 - AccountsStore.lastSkinScanAt(ctx) >= ForgeScheduler.SKIN_SCAN_INTERVAL_MS

            // When Skin Scan is ON, run the designated skin account LAST so its session
            // can be retained cleanly at the end of the pass without re-logging every 28 min.
            val accounts = if (skinOn) {
                accountsRaw.sortedBy { if (it.label == skinAcc) 1 else 0 }
            } else {
                accountsRaw
            }
            log("=== runAllAccounts: ${accounts.size} accounts, forceAll=$forceAll, skinOn=$skinOn, skinDue=$skinDue ===")

            val pauses = AccountsStore.accountPauses(ctx, now0)
            val anyDue = accounts.any { acc ->
                val paused = acc.label in pauses && !forceAll
                if (paused) false else {
                    val hasDueFac = forceAll || facilities.any { card ->
                        val t = finishes["${acc.label}|${card.name}"]
                        t == null || t <= now0 + DUE_EARLY_MS
                    }
                    val hasSkin = skinOn && acc.label == skinAcc && skinDue
                    hasDueFac || hasSkin
                }
            }
            if (!anyDue) {
                log("khong co tai khoan nao toi han — KHONG mo game")
                return "khong co lo nao toi han"
            }

            // Retained-session safety guard: never open the game if it still holds a logged-in
            // session for an account the user disabled or paused (opening would auto-reconnect & kick them).
            val blockedRetained = AccountsStore.blockedByRetainedDisabledAccount(ctx, now0)
            if (blockedRetained != null) {
                log("CHAN mo game: may dang giu session cua $blockedRetained nhung acc nay dang tat/tam tat — bo qua luot de tranh da khoi may khac")
                CraftEventLog.record(ctx, "wake_blocked_retained_disabled", blockedRetained, null)
                return "CHAN: dang giu session $blockedRetained (da tat)"
            }

            val passId = System.currentTimeMillis()
            var attempted = 0
            var completed = 0
            var skipped = 0
            val failures = mutableListOf<String>()
            fun failed(account: String, stage: String, detail: String) {
                failures.add("$account:$stage")
                CraftEventLog.record(ctx, "account_pass_failed", account, null,
                    "passId" to passId, "stage" to stage, "detail" to detail)
            }

            for ((index, acc) in accounts.withIndex()) {
                if (stopRequested) return "stopped"
                val pause = pauses[acc.label]
                if (pause != null) {
                    if (forceAll) {
                        AccountsStore.clearAccountPause(ctx, acc.label)
                    } else {
                        val fmt = java.text.SimpleDateFormat("HH:mm dd/MM", java.util.Locale.US)
                        log("${acc.label}: dang tam tat den ${fmt.format(java.util.Date(pause.until))} (${pause.reason}) — bo qua, KHONG login")
                        skipped++
                        continue
                    }
                }

                // Which furnaces of this account actually need a login now?
                val targets = if (forceAll) facilities else facilities.filter { card ->
                    val t = finishes["${acc.label}|${card.name}"]
                    t == null || t <= now0 + DUE_EARLY_MS
                }
                // the market scan needs its own login even when no furnace is due
                var needSkin = AccountsStore.skinEnabled(ctx) && acc.label == skinAcc &&
                    System.currentTimeMillis() - AccountsStore.lastSkinScanAt(ctx) >= ForgeScheduler.SKIN_SCAN_INTERVAL_MS
                if (targets.isEmpty() && !needSkin) {
                    log("${acc.label}: khong lo nao toi han — bo qua, KHONG login")
                    skipped++
                    continue
                }
                log("=== account ${acc.label}: ${targets.joinToString { it.name }}" +
                    (if (needSkin) " + skin scan" else "") + " ===")
                targetAccount = acc.label
                attempted++
                var accountFailed = false
                CraftEventLog.record(ctx, "account_pass_start", acc.label, null,
                    "passId" to passId, "facilities" to targets.joinToString { it.name }, "skinDue" to needSkin)
                holdScreen() // re-new the 30-min wakelock for every account

                // bring the game to the foreground (the overlay window makes
                // this background start legal; without it MIUI drops it)
                svc.ensureOverlayWindow()
                try {
                    svc.startActivity(
                        Intent().setClassName("com.garena.game.df", "com.epicgames.ue4.GameActivity")
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    )
                } catch (e: Exception) {
                    log("am start fail: ${e.message}")
                }

                // wait: login screen or lobby
                var atLogin = false
                var atLobby = false
                var matchElsewhere = false
                val t1 = System.currentTimeMillis()
                var lastSeen = System.currentTimeMillis()
                while (System.currentTimeMillis() - t1 < 240_000 && !stopRequested) {
                    if (loginVerificationRequired(null)) {
                        failed(acc.label, "login_verification", "verification already open; awaiting person")
                        return "DUNG: Garena CAPTCHA — can xu ly truc tiep tren dien thoai"
                    }
                    val scr = screenshot() ?: continue
                    try {
                        if (handleActiveMatchElsewhere(scr, acc)) {
                            matchElsewhere = true
                            break
                        }
                        if (skipOptionalRegistration() || continueSeasonSummary(scr)) {
                            lastSeen = System.currentTimeMillis()
                            sleep(1000)
                            continue
                        }
                        val id = when {
                            forgeMatch(scr, "lobby_prepare") != null && forgeMatch(scr, "bs_tab") != null -> "lobby"
                            providerLoginVisible(scr) || loginFormVisible() -> "login"
                            else -> identify(scr)
                        }
                        if (id == "lobby") { atLobby = true; break }
                        if (id == "login") { atLogin = true; break }
                        if (id == "blacksite" || id == "market" || id == "purchase" || id == "auction" ||
                            id == "settings" || id == "craft" || id == "upgrade" || id == "obtained" ||
                            id == "fillall" || id == "topup"
                        ) {
                            log("screen=$id at forge wake — ve lobby")
                            if (backToLobby()) { atLobby = true; break }
                            lastSeen = System.currentTimeMillis()
                            sleep(1500)
                            continue
                        }
                        // stuck on an unknown screen: close a modal first, then BACK
                        // (lastSeen only resets after an action — otherwise this never fires).
                        // A BACK on the login/loading screen raises "Exit the game?" —
                        // cancel it right away or the next back() quits the game.
                        if (System.currentTimeMillis() - lastSeen > 12000) {
                            if (closeModalX(scr)) {
                                lastSeen = System.currentTimeMillis()
                                sleep(2000)
                                continue
                            }
                            // The game takes 60-120s to load: BACK on a loading screen
                            // raises "Exit the game?" and three of those used to fire
                            // before the login screen appeared.
                            val inGame = svc.rootInActiveWindow?.packageName?.toString() == "com.garena.game.df"
                            val age = System.currentTimeMillis() - t1
                            if (!inGame && age < 180_000) {
                                log("game chua len foreground — mo lai game")
                                try {
                                    svc.startActivity(
                                        Intent().setClassName("com.garena.game.df", "com.epicgames.ue4.GameActivity")
                                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                    )
                                } catch (e: Exception) {}
                                lastSeen = System.currentTimeMillis()
                                sleep(3000)
                                continue
                            }
                            if (age < 90_000) {
                                log("game dang load — cho, khong bam BACK")
                                lastSeen = System.currentTimeMillis() - 10_000
                                sleep(3000)
                                continue
                            }
                            log("man hinh la — bam BACK de thoat")
                            back(); sleep(2500)
                            if (tapAnchor("btn_cancel", 0.80)) {
                                log("exit popup — da CANCEL")
                                sleep(1500)
                            }
                            lastSeen = System.currentTimeMillis()
                        }
                        // keep clear of the takeScreenshot rate limit
                        Thread.sleep(1500)
                    } finally {
                        recycle(scr)
                    }
                }
                if (matchElsewhere) {
                    failed(acc.label, "active_match_elsewhere", "paused 4h after CANCEL LOGIN")
                    continue
                }
                if (!atLogin && !atLobby) {
                    debugShot("not_ready_${acc.label}")
                    log("${acc.label}: game khong load — bo qua")
                    failed(acc.label, "startup", "login/lobby not reached")
                    continue
                }

                val reusedSession = atLobby && reuseAuthenticatedSession(acc)
                if (!reusedSession) {
                    currentAccount = null
                    if (atLobby && !openSettingsLogout()) {
                        log("logout session cu that bai — bo qua ${acc.label}")
                        failed(acc.label, "logout_previous", "cannot leave previous session")
                        continue
                    }
                    if (!waitLoginScreen()) {
                        log("${acc.label}: khong thay man hinh login sau logout")
                        failed(acc.label, "wait_login", "credential/provider screen not reached")
                        continue
                    }
                    if (!loginAccount(acc)) {
                        if (stopRequested) return "stopped"
                        log("login ${acc.label} fail — next")
                        failed(acc.label, "login", "lobby not reached after authentication")
                        continue
                    }
                }
                currentAccount = acc.label
                AccountsStore.setRetainedSessionAccount(ctx, acc.label)
                sessionReady = true

                // NOTE: call the inner flow directly — runForge() would refuse
                // because runAllAccounts already holds the running flag.
                if (targets.isNotEmpty()) {
                    val res = runForgeInner(targets)
                    log("forge ${acc.label}: $res")
                    if (res == "stopped") return res
                    if (!res.startsWith("ok,")) {
                        accountFailed = true
                        failed(acc.label, "forge", res)
                        val craftFail = lastCraftFailure
                        if (!stopRequested && craftFail != null &&
                            !res.startsWith("DUNG: dien thoai dang duoc su dung")
                        ) {
                            disableAccountAfterCraftFailure(ctx, acc, craftFail)
                            autoDisabledLabels.add(acc.label)
                            needSkin = false
                        }
                    }
                    if (!accountFailed && !needSkin && AccountsStore.skinEnabled(ctx) && acc.label == skinAcc &&
                        System.currentTimeMillis() - AccountsStore.lastSkinScanAt(ctx) >= ForgeScheduler.SKIN_SCAN_INTERVAL_MS
                    ) {
                        needSkin = true
                        log("skin timer became due during forge")
                    }
                    if (accountFailed && needSkin) {
                        log("${acc.label}: forge incomplete, continue overdue skin scan")
                    }
                }

                // market scan AFTER crafting, same login (serialized, no overlap)
                if (needSkin) {
                    if (stopRequested) return "stopped" else {
                        // stamp the START so the next wake is 28 min after the scan
                        // BEGAN (a scan takes 12-13 min; end-based made it ~43 min)
                        val skinStart = System.currentTimeMillis()
                        AccountsStore.setLastSkinScanAt(ctx, skinStart)
                        forgeMode = false
                        val r = try { scanSkins() } finally { forgeMode = true }
                        log("skin scan ${acc.label}: $r")
                        if (stopRequested) return "stopped"
                        if (!r.startsWith("quet ${SKIN_ORDER.size}/${SKIN_ORDER.size} ")) {
                            accountFailed = true
                            failed(acc.label, "skin", r)
                        }
                    }
                }

                if (backToLobby()) {
                    log("${acc.label}: back to lobby")
                } else {
                    log("${acc.label}: chua ve duoc lobby")
                }
                if (!accountFailed) {
                    completed++
                    CraftEventLog.record(ctx, "account_pass_completed", acc.label, null, "passId" to passId)
                }
            }
            val result = "accounts attempted=$attempted completed=$completed skipped=$skipped failures=${failures.joinToString()}"
            log(result)
            CraftEventLog.record(ctx, "automation_pass_finished", null, null,
                "passId" to passId, "attempted" to attempted, "completed" to completed,
                "skipped" to skipped, "failures" to failures.joinToString())
            return result
        } catch (e: Exception) {
            log("ERROR: ${e.message}")
            return "error: ${e.message}"
        } finally {
            if (autoDisabledLabels.isNotEmpty()) {
                for (lbl in autoDisabledLabels) {
                    AccountsStore.setAccountEnabled(ctx, lbl, false)
                }
            }
            if (sessionReady || foregroundPackage() == "com.garena.game.df") closeGameAfterWork()
            // Replan after completion or failure. The scheduler preserves an explicit Stop.
            try { ForgeScheduler.scheduleNext(ctx) } catch (e: Exception) {}
            releaseScreen()
            targetAccount = null
            running = false
            busy = false
            forgeMode = false
            if (autoDisabledLabels.isEmpty()) {
                CloudSync.syncAsync(ctx, localOverride = false)
            } else {
                val appCtx = ctx.applicationContext
                val disabledSnapshot = autoDisabledLabels.toList()
                Thread {
                    try {
                        for (lbl in disabledSnapshot) {
                            AccountsStore.setAccountEnabled(appCtx, lbl, false)
                        }
                        val first = CloudSync.syncNow(appCtx, localOverride = true)
                        // If a concurrent Web edit bumped desired_version mid-run, re-apply
                        // the auto-disable locally and push once more so D1 reflects OFF.
                        if (first.ok && first.appliedRemote) {
                            for (lbl in disabledSnapshot) {
                                AccountsStore.setAccountEnabled(appCtx, lbl, false)
                            }
                            ForgeScheduler.scheduleNext(appCtx)
                            CloudSync.syncNow(appCtx, localOverride = true, allowFollowupAck = false)
                        }
                    } catch (e: Exception) {
                        android.util.Log.w("FBOT", "cloud sync after auto-disable failed: ${e.message}")
                    }
                }.apply { isDaemon = true; start() }
            }
        }
    }

}
