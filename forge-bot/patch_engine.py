import io

P = r"F:/Workspace/DFScanSkin/fbot-bridge/app/src/main/java/com/dfscan/fbotbridge/FlowEngine.kt"
s = io.open(P, encoding="utf-8").read()

OLD = '''        log("${card.name}: produce tapped")
        back(); sleep(2000)
        return true
    }'''

NEW = '''        log("${card.name}: produce tapped")
        back(); sleep(2000)
        return true
    }

    /** Record the finish timestamp for a facility we just started crafting. */
    fun recordFinish(ctx: android.content.Context, card: Facility) {
        val durMin = AccountsStore.durations(ctx)[card.name] ?: (8 * 60)
        val finishAt = System.currentTimeMillis() + durMin * 60_000
        AccountsStore.setFinish(ctx, card.name, finishAt)
        val fmt = java.text.SimpleDateFormat("HH:mm", java.util.Locale.US)
        log("${card.name}: finish ~ ${fmt.format(java.util.Date(finishAt))}")
    }

    // ---------------- login / logout (proven steps) ----------------

    private fun openSettingsLogout(): Boolean {
        tap(2250, 56); sleep(4000)
        if (!tapAnchor("btn_logout", 0.75)) {
            log("logout btn not found"); return false
        }
        sleep(2500)
        tap(1436, 744)
        sleep(4000)
        return true
    }

    private fun waitLoginScreen(): Boolean {
        val t0 = System.currentTimeMillis()
        while (System.currentTimeMillis() - t0 < 180_000 && !stopRequested) {
            val scr = screenshot() ?: continue
            val tpl = Vision.loadAnchor(svc, "login_guest")
            if (tpl != null && Vision.find(scr, tpl, 0.70) != null) return true
            Thread.sleep(2000)
        }
        return false
    }

    private fun loginAccount(account: AccountsStore.Account): Boolean {
        if (!waitLoginScreen()) {
            log("khong thay man hinh login")
            return false
        }
        log("login screen: ${account.label}")
        tap(854, 978)
        sleep(1200)

        val scr = screenshot() ?: return false
        var gx = 0; var gy = 0; var found = false
        val px = IntArray(scr.width * 400)
        scr.getPixels(px, 0, scr.width, 0, 820, scr.width, 400)
        var minX = Int.MAX_VALUE
        for (yy in 0 until 400) {
            for (xx in 0 until scr.width) {
                val c = px[yy * scr.width + xx]
                val r = android.graphics.Color.red(c)
                val g = android.graphics.Color.green(c)
                val b = android.graphics.Color.blue(c)
                if (r > 200 && g > 200 && b > 200 && xx < minX) {
                    minX = xx; gx = xx; gy = 820 + yy; found = true; break
                }
            }
            if (found) break
        }
        if (!found) { log("khong thay nut Garena"); return false }
        tap(gx + 150, gy)
        sleep(6000)

        if (waitAnchor("compliance_ok", 8000, 0.80) != null) {
            tap(1436, 799); sleep(4000)
        }

        var idOk = false
        for (attempt in 0 until 5) {
            tap(540, 445); sleep(2000)
            val r = svc.setTextOnFocused(account.garenaId)
            if (r.first) { idOk = true; break }
        }
        if (!idOk) { log("khong dien duoc id"); return false }
        sleep(1000)
        tap(540, 599); sleep(2000)
        val pw = svc.setTextOnFocused(account.password)
        if (!pw.first) { log("khong dien duoc password"); return false }
        sleep(1000)

        val scr2 = screenshot() ?: return false
        var lx = 0; var ly = 0; var lf = false
        outer@ for (y in 700 until 1000 step 4) {
            for (x in 100 until 1000 step 4) {
                val c = scr2.getPixel(x, y)
                if (android.graphics.Color.red(c) > 180 &&
                    android.graphics.Color.green(c) < 90 &&
                    android.graphics.Color.blue(c) < 90
                ) { lx = x; ly = y; lf = true; break@outer }
            }
        }
        if (!lf) { log("khong thay Login Now"); return false }
        tap(lx + 200, ly)
        log("submitted ${account.label}")

        val t0 = System.currentTimeMillis()
        while (System.currentTimeMillis() - t0 < 180_000 && !stopRequested) {
            val s2 = screenshot() ?: continue
            val lp = Vision.loadAnchor(svc, "lobby_prepare")
            if (lp != null && Vision.find(s2, lp, 0.85) != null) {
                log("lobby OK: ${account.label}")
                sleep(3000)
                dismissPopups()
                return true
            }
            Thread.sleep(2500)
        }
        log("login ${account.label} khong len lobby (OTP/captcha?)")
        debugShot("login_stuck_${account.label}")
        return false
    }

    private fun dismissPopups() {
        for (i in 0 until 4) {
            val scr = screenshot() ?: return
            val tpl = Vision.loadAnchor(svc, "btn_close_x2") ?: return
            val m = Vision.find(scr, tpl, 0.80) ?: return
            tap(m.cx, m.cy)
            sleep(2500)
        }
    }

    // ---------------- multi-account loop ----------------

    fun runAllAccounts(ctx: android.content.Context): String {
        if (running) return "already running"
        running = true
        stopRequested = false
        try {
            val accounts = AccountsStore.load(ctx)
                .filter { it.enabled && it.garenaId.isNotBlank() && it.password.isNotBlank() }
            if (accounts.isEmpty()) return "khong co account nao"
            log("=== runAllAccounts: ${accounts.size} accounts ===")

            var atLogin = false
            var ready = false
            val t0 = System.currentTimeMillis()
            while (System.currentTimeMillis() - t0 < 240_000 && !stopRequested) {
                val scr = screenshot() ?: continue
                val lp = Vision.loadAnchor(svc, "lobby_prepare")
                val lg = Vision.loadAnchor(svc, "login_guest")
                if (lp != null && Vision.find(scr, lp, 0.85) != null) { ready = true; break }
                if (lg != null && Vision.find(scr, lg, 0.70) != null) { atLogin = true; break }
                Thread.sleep(2500)
            }
            if (!ready && !atLogin) {
                debugShot("never_ready_multi")
                return "game khong load"
            }

            var first = true
            for (acc in accounts) {
                if (stopRequested) return "stopped"
                log("=== account ${acc.label} ===")
                if (!first) {
                    if (!openSettingsLogout()) {
                        log("logout that bai — bo qua ${acc.label}")
                        continue
                    }
                }
                first = false
                if (atLogin || !first) {
                    if (!loginAccount(acc)) { log("login ${acc.label} fail — next"); continue }
                }
                atLogin = false
                val res = runForge()
                log("forge ${acc.label}: $res")
                recordAllFinishes(ctx)
            }
            return "hoan tat ${accounts.size} account"
        } catch (e: Exception) {
            log("ERROR: ${e.message}")
            return "error: ${e.message}"
        } finally {
            running = false
        }
    }

    private fun recordAllFinishes(ctx: android.content.Context) {
        for (card in facilities) {
            recordFinish(ctx, card)
        }
    }'''

assert OLD in s, "anchor not found"
s = s.replace(OLD, NEW)

# make setTextOnFocused public in BridgeService
P2 = r"F:/Workspace/DFScanSkin/fbot-bridge/app/src/main/java/com/dfscan/fbotbridge/BridgeService.kt"
s2 = io.open(P2, encoding="utf-8").read()
s2 = s2.replace("    private fun setTextOnFocused(text: String): Pair<Boolean, String> {",
                "    fun setTextOnFocused(text: String): Pair<Boolean, String> {")
io.open(P2, "w", encoding="utf-8").write(s2)

io.open(P, "w", encoding="utf-8").write(s)
print("FlowEngine extended + setTextOnFocused public")
