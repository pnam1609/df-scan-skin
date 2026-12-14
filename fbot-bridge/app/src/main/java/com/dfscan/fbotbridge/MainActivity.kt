package com.dfscan.fbotbridge

import android.app.Activity
import android.app.AlarmManager
import android.app.Dialog
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.dfscan.fbotbridge.UiTheme.IconKind
import com.dfscan.fbotbridge.UiTheme.TogglePillView
import com.dfscan.fbotbridge.UiTheme.ToggleState
import com.dfscan.fbotbridge.UiTheme.VectorIconView
import com.dfscan.fbotbridge.UiTheme.dp
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : Activity() {

    private enum class Tab { HOME, SETTINGS, REPORTS }
    private enum class AccountFilter { ALL, ACTIVE, PAUSED, DISABLED }

    private var activeTab = Tab.HOME
    private var accountFilter = AccountFilter.ALL
    private var lastHomeFingerprint = ""
    private var lastSettingsFingerprint = ""
    private var lastReportsFingerprint = ""
    private var feedbackMessage: String? = null
    private var feedbackUntilMs: Long = 0L
    private var reportTextCache: String? = null
    private var sendingReport = false

    private lateinit var topBarWrap: LinearLayout
    private lateinit var topTitleView: TextView
    private lateinit var topSubtitleView: TextView
    private lateinit var topBadgeSlot: FrameLayout

    private lateinit var homeScroll: ScrollView
    private lateinit var homeContent: LinearLayout
    private lateinit var settingsScroll: ScrollView
    private lateinit var settingsContent: LinearLayout
    private lateinit var reportsScroll: ScrollView
    private lateinit var reportsContent: LinearLayout

    private lateinit var bottomNavWrap: LinearLayout
    private val navItems = mutableMapOf<Tab, Triple<LinearLayout, VectorIconView, TextView>>()

    private val ui = Handler(Looper.getMainLooper())
    private val ticks = object : Runnable {
        override fun run() {
            refreshAll()
            ui.postDelayed(this, 2000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        window.statusBarColor = UiTheme.BG_CANVAS
        window.navigationBarColor = UiTheme.BG_SURFACE

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(UiTheme.BG_CANVAS)
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }

        // Fixed Top App Bar
        topBarWrap = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(UiTheme.BG_CANVAS)
            setPadding(dp(this@MainActivity, 16), dp(this@MainActivity, 12), dp(this@MainActivity, 16), dp(this@MainActivity, 10))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        val brandLeft = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val emblem = LinearLayout(this).apply {
            gravity = Gravity.CENTER
            background = UiTheme.roundedBg(this@MainActivity, UiTheme.BRAND_PRIMARY_BG, 10f, UiTheme.BRAND_PRIMARY_BORDER, 1f)
            layoutParams = LinearLayout.LayoutParams(dp(this@MainActivity, 36), dp(this@MainActivity, 36)).apply {
                marginEnd = dp(this@MainActivity, 10)
            }
            addView(VectorIconView(this@MainActivity, IconKind.SHIELD, UiTheme.BRAND_PRIMARY, 19))
        }
        val titleStack = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        topTitleView = UiTheme.text(this, "Fbot Bridge", 18f, UiTheme.TEXT_PRIMARY, bold = true)
        topSubtitleView = UiTheme.text(this, DisplayScaler.describe(this), 11.5f, UiTheme.TEXT_SECONDARY)
        titleStack.addView(topTitleView)
        titleStack.addView(topSubtitleView)
        brandLeft.addView(emblem)
        brandLeft.addView(titleStack)
        topBarWrap.addView(brandLeft)

        topBadgeSlot = FrameLayout(this)
        topBarWrap.addView(topBadgeSlot)
        root.addView(topBarWrap)

        // Middle Tab Container
        val tabHost = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
        }

        fun makeTabScroll(): Pair<ScrollView, LinearLayout> {
            val sv = ScrollView(this).apply {
                isFillViewport = true
                overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
                layoutParams = FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT
                )
            }
            val box = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(this@MainActivity, 16), dp(this@MainActivity, 4), dp(this@MainActivity, 16), dp(this@MainActivity, 18))
                layoutParams = FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT
                )
            }
            sv.addView(box)
            tabHost.addView(sv)
            return sv to box
        }

        makeTabScroll().let { homeScroll = it.first; homeContent = it.second }
        makeTabScroll().let { settingsScroll = it.first; settingsContent = it.second }
        makeTabScroll().let { reportsScroll = it.first; reportsContent = it.second }
        root.addView(tabHost)

        // Top hairline divider above Bottom Navigation Bar
        root.addView(UiTheme.divider(this))

        // Bottom Navigation Bar
        bottomNavWrap = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(UiTheme.BG_SURFACE)
            setPadding(dp(this@MainActivity, 12), dp(this@MainActivity, 8), dp(this@MainActivity, 12), dp(this@MainActivity, 10))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        addNavTab(Tab.HOME, "Tổng quan", IconKind.HOME)
        addNavTab(Tab.SETTINGS, "Cài đặt", IconKind.SETTINGS)
        addNavTab(Tab.REPORTS, "Báo cáo", IconKind.CHART)
        root.addView(bottomNavWrap)

        // Handle Android 15/16 edge-to-edge system bar insets cleanly
        root.setOnApplyWindowInsetsListener { _, insets ->
            val topInset: Int
            val bottomInset: Int
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val bars = insets.getInsets(WindowInsets.Type.systemBars())
                topInset = bars.top
                bottomInset = bars.bottom
            } else {
                @Suppress("DEPRECATION")
                topInset = insets.systemWindowInsetTop
                @Suppress("DEPRECATION")
                bottomInset = insets.systemWindowInsetBottom
            }
            topBarWrap.setPadding(
                dp(this, 16),
                topInset + dp(this, 10),
                dp(this, 16),
                dp(this, 10)
            )
            bottomNavWrap.setPadding(
                dp(this, 12),
                dp(this, 8),
                dp(this, 12),
                bottomInset + dp(this, 10)
            )
            insets
        }

        setContentView(root)

        // Ensure the 21:00 daily report alarm honors the skin toggle on launch
        try { ReportScheduler.scheduleNext(this) } catch (_: Exception) {}

        selectTab(Tab.HOME, force = true)
    }

    private fun addNavTab(tab: Tab, label: String, iconKind: IconKind) {
        val item = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            isClickable = true
            isFocusable = true
            setPadding(dp(this@MainActivity, 4), dp(this@MainActivity, 2), dp(this@MainActivity, 4), dp(this@MainActivity, 2))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            setOnClickListener { selectTab(tab) }
        }
        val pill = LinearLayout(this).apply {
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(dp(this@MainActivity, 54), dp(this@MainActivity, 28)).apply {
                bottomMargin = dp(this@MainActivity, 3)
            }
        }
        val icon = VectorIconView(this, iconKind, UiTheme.TEXT_MUTED, 18)
        pill.addView(icon)
        val lbl = UiTheme.text(this, label, 11f, UiTheme.TEXT_MUTED, bold = false).apply {
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        item.addView(pill)
        item.addView(lbl)
        bottomNavWrap.addView(item)
        navItems[tab] = Triple(pill, icon, lbl)
    }

    private fun selectTab(tab: Tab, force: Boolean = false) {
        if (!force && activeTab == tab) return
        activeTab = tab
        homeScroll.visibility = if (tab == Tab.HOME) View.VISIBLE else View.GONE
        settingsScroll.visibility = if (tab == Tab.SETTINGS) View.VISIBLE else View.GONE
        reportsScroll.visibility = if (tab == Tab.REPORTS) View.VISIBLE else View.GONE

        for ((t, trio) in navItems) {
            val active = t == tab
            trio.first.background = if (active) UiTheme.roundedBg(this, UiTheme.BRAND_PRIMARY_BG, 999f) else null
            trio.second.iconColor = if (active) UiTheme.BRAND_PRIMARY else UiTheme.TEXT_MUTED
            trio.third.setTextColor(if (active) UiTheme.BRAND_PRIMARY else UiTheme.TEXT_MUTED)
            trio.third.typeface = if (active) android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.BOLD)
            else android.graphics.Typeface.SANS_SERIF
        }
        if (tab == Tab.REPORTS && reportTextCache == null) {
            reportTextCache = SkinData.buildReport(this)
            lastReportsFingerprint = ""
        }
        refreshAll(force = true)
    }

    private fun showFeedback(msg: String) {
        feedbackMessage = msg
        feedbackUntilMs = System.currentTimeMillis() + 6000L
        refreshAll(force = true)
    }

    private fun refreshAll(force: Boolean = false) {
        val now = System.currentTimeMillis()
        if (feedbackMessage != null && now > feedbackUntilMs) {
            feedbackMessage = null
        }
        val svcOn = BridgeService.instance != null
        updateTopBar(svcOn)
        when (activeTab) {
            Tab.HOME -> renderHome(now, svcOn, force)
            Tab.SETTINGS -> renderSettings(svcOn, force)
            Tab.REPORTS -> renderReports(svcOn, force)
        }
    }

    private fun updateTopBar(svcOn: Boolean) {
        when (activeTab) {
            Tab.HOME -> {
                topTitleView.text = "Fbot Bridge"
                topSubtitleView.text = DisplayScaler.describe(this)
            }
            Tab.SETTINGS -> {
                topTitleView.text = "Cài đặt"
                topSubtitleView.text = "Tự động hóa & quyền thiết bị"
            }
            Tab.REPORTS -> {
                topTitleView.text = "Báo cáo & Hệ thống"
                topSubtitleView.text = "Dữ liệu chợ & Telegram"
            }
        }
        topBadgeSlot.removeAllViews()
        if (activeTab == Tab.HOME) {
            val badge = if (svcOn) {
                UiTheme.statusBadge(
                    this, "Service: ON",
                    UiTheme.STATUS_ACTIVE_BG, UiTheme.STATUS_ACTIVE_BORDER,
                    UiTheme.STATUS_ACTIVE_TEXT, UiTheme.STATUS_ACTIVE
                )
            } else {
                UiTheme.statusBadge(
                    this, "Service: OFF",
                    UiTheme.STATUS_DANGER_BG, UiTheme.STATUS_DANGER_BORDER,
                    UiTheme.STATUS_DANGER_TEXT, UiTheme.STATUS_DANGER
                ).apply {
                    isClickable = true
                    setOnClickListener { openAccessibilitySettings() }
                }
            }
            topBadgeSlot.addView(badge)
        }
    }

    // =========================================================================
    // SCREEN 01: HOME / DASHBOARD (Grouped Accounts, No Passwords!)
    // =========================================================================

    private fun renderHome(now: Long, svcOn: Boolean, force: Boolean) {
        val accounts = AccountsStore.load(this)
        val pauses = AccountsStore.accountPauses(this, now)
        val finishes = AccountsStore.finishTimes(this)
        val autoOn = AccountsStore.automationEnabled(this)
        val (wakeAt, wakeReason) = AccountsStore.wakeInfo(this)
        val groupMin = AccountsStore.groupWindowMs(this) / 60_000L
        val skinOn = AccountsStore.skinEnabled(this)
        val skinAcc = AccountsStore.skinAccount(this)
        val botRunning = BridgeService.instance?.engine?.running == true
        val activeAcc = BridgeService.instance?.engine?.activeAccount()
        val (tgPending, tgFailed) = telegramCounts()

        // Minute-bucketed ready flags keep live timers accurate without rebuilding every 2s needlessly
        val readyKeys = finishes.filter { it.value <= now }.keys.sorted().joinToString(",")
        val fp = listOf(
            svcOn, autoOn, wakeAt, wakeReason, groupMin, skinOn, skinAcc,
            botRunning, activeAcc, tgPending, tgFailed, accountFilter,
            feedbackMessage, accounts.hashCode(), pauses.hashCode(), finishes.hashCode(), readyKeys
        ).joinToString("|")
        if (!force && fp == lastHomeFingerprint) return
        lastHomeFingerprint = fp

        homeContent.removeAllViews()

        // 1. Critical Alert Banner if Accessibility Service is OFF
        if (!svcOn) {
            homeContent.addView(buildServiceOffBanner().apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(this@MainActivity, 12) }
            })
        }

        // 2. Automation Hero Card
        val heroCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = UiTheme.roundedBg(this@MainActivity, UiTheme.BG_SURFACE, 16f, UiTheme.BORDER_SUBTLE, 1f)
            setPadding(dp(this@MainActivity, 16), dp(this@MainActivity, 12), dp(this@MainActivity, 16), dp(this@MainActivity, 12))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(this@MainActivity, 14) }
        }

        val heroTop = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(this@MainActivity, 10) }
        }
        val heroTextCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        heroTextCol.addView(UiTheme.text(this, "Tự động đúc đồ", 15f, UiTheme.TEXT_PRIMARY, bold = true))
        val wakeSummary = buildWakeSummary(autoOn, wakeAt, wakeReason, accounts, now)
        heroTextCol.addView(UiTheme.text(
            this,
            wakeSummary,
            11.5f,
            if (autoOn && wakeAt > 0L) UiTheme.BRAND_PRIMARY else UiTheme.TEXT_MUTED
        ).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(this@MainActivity, 2) }
        })
        heroTop.addView(heroTextCol)

        val autoToggle = TogglePillView(this, if (autoOn) ToggleState.ON else ToggleState.OFF).apply {
            setOnClickListener {
                if (AccountsStore.automationEnabled(this@MainActivity)) {
                    ForgeScheduler.cancel(this@MainActivity)
                    showFeedback("Đã tắt tự động — báo thức đã hủy")
                } else {
                    ForgeScheduler.enable(this@MainActivity)
                    showFeedback("Đã bật tự động — app sẽ tự đánh thức khi lò xong")
                }
            }
        }
        heroTop.addView(autoToggle)
        heroCard.addView(heroTop)

        // Meta strip
        val metaStrip = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = UiTheme.roundedBg(this@MainActivity, UiTheme.BG_SURFACE_ALT, 8f)
            setPadding(dp(this@MainActivity, 10), dp(this@MainActivity, 6), dp(this@MainActivity, 10), dp(this@MainActivity, 6))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(this@MainActivity, 10) }
        }
        val botLabel = if (botRunning) "Bot: Đang chạy" else "Bot: Chờ"
        val botCol = if (botRunning) UiTheme.STATUS_ACTIVE_TEXT else UiTheme.TEXT_SECONDARY
        metaStrip.addView(UiTheme.text(this, botLabel, 11f, botCol, bold = botRunning).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        metaStrip.addView(UiTheme.text(this, "Gom lò: ${groupMin}p", 11f, UiTheme.TEXT_SECONDARY).apply {
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        val (tgTxt, tgCol) = when {
            tgFailed > 0 -> "TG: $tgFailed lỗi" to UiTheme.STATUS_DANGER_TEXT
            tgPending > 0 -> "TG: $tgPending chờ" to UiTheme.STATUS_PAUSED_TEXT
            else -> "TG: Sẵn sàng" to UiTheme.STATUS_ACTIVE_TEXT
        }
        metaStrip.addView(UiTheme.text(this, tgTxt, 11f, tgCol).apply {
            gravity = Gravity.END
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        heroCard.addView(metaStrip)

        // Primary split action buttons: Chạy ngay / Dừng
        val actRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        val runBtn = UiTheme.actionButton(
            this,
            if (botRunning) "Đang chạy..." else "Chạy ngay",
            UiTheme.STATUS_ACTIVE, UiTheme.STATUS_ACTIVE, UiTheme.TEXT_ON_ACCENT,
            icon = IconKind.PLAY
        ) {
            triggerRunNow()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(this@MainActivity, 10)
            }
        }
        val stopBtn = UiTheme.actionButton(
            this, "Dừng",
            UiTheme.STATUS_DANGER_BG, UiTheme.STATUS_DANGER_BORDER, UiTheme.STATUS_DANGER_TEXT,
            icon = IconKind.STOP
        ) {
            ForgeScheduler.cancel(this)
            BridgeService.instance?.engine?.stopRequested = true
            showFeedback("Đã dừng bot và hủy báo thức tự động")
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        actRow.addView(runBtn)
        actRow.addView(stopBtn)
        heroCard.addView(actRow)

        if (!feedbackMessage.isNullOrBlank()) {
            heroCard.addView(UiTheme.text(this, feedbackMessage!!, 11.5f, UiTheme.BRAND_PRIMARY).apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(this@MainActivity, 8) }
            })
        }
        homeContent.addView(heroCard)

        // 3. Accounts Section Header + Filter Chips
        val activeList = accounts.filter { it.enabled && it.label !in pauses }
        val pausedList = accounts.filter { it.enabled && it.label in pauses }
        val disabledList = accounts.filter { !it.enabled }

        val accHead = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(this@MainActivity, 8) }
        }
        accHead.addView(UiTheme.text(this, "Tài khoản (${accounts.size})", 15f, UiTheme.TEXT_PRIMARY, bold = true).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        val addBtn = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = UiTheme.roundedBg(this@MainActivity, UiTheme.BRAND_PRIMARY_BG, 999f, UiTheme.BRAND_PRIMARY_BORDER, 1f)
            setPadding(dp(this@MainActivity, 10), dp(this@MainActivity, 5), dp(this@MainActivity, 11), dp(this@MainActivity, 5))
            isClickable = true
            addView(VectorIconView(this@MainActivity, IconKind.PLUS, UiTheme.BRAND_PRIMARY, 12).apply {
                layoutParams = LinearLayout.LayoutParams(dp(this@MainActivity, 12), dp(this@MainActivity, 12)).apply {
                    marginEnd = dp(this@MainActivity, 4)
                }
            })
            addView(UiTheme.text(this@MainActivity, "Thêm", 11.5f, UiTheme.BRAND_PRIMARY, bold = true))
            setOnClickListener { showAccountSheet(null) }
        }
        accHead.addView(addBtn)
        homeContent.addView(accHead)

        // Horizontal Filter Pills
        val filterScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(this@MainActivity, 10) }
        }
        val filterRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        fun addFilterChip(filter: AccountFilter, label: String, dotColor: Int?) {
            val selected = accountFilter == filter
            val chip = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = UiTheme.roundedBg(
                    this@MainActivity,
                    if (selected) UiTheme.BRAND_PRIMARY_BG else UiTheme.BG_SURFACE,
                    999f,
                    if (selected) UiTheme.BRAND_PRIMARY_BORDER else UiTheme.BORDER_SUBTLE,
                    1f
                )
                setPadding(dp(this@MainActivity, 10), dp(this@MainActivity, 5), dp(this@MainActivity, 10), dp(this@MainActivity, 5))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { marginEnd = dp(this@MainActivity, 6) }
                isClickable = true
                if (dotColor != null) {
                    addView(View(this@MainActivity).apply {
                        background = UiTheme.circleBg(this@MainActivity, dotColor)
                        layoutParams = LinearLayout.LayoutParams(dp(this@MainActivity, 6), dp(this@MainActivity, 6)).apply {
                            marginEnd = dp(this@MainActivity, 5)
                        }
                    })
                }
                addView(UiTheme.text(
                    this@MainActivity, label, 11.5f,
                    if (selected) UiTheme.BRAND_PRIMARY else UiTheme.TEXT_SECONDARY,
                    bold = true
                ))
                setOnClickListener {
                    accountFilter = filter
                    refreshAll(force = true)
                }
            }
            filterRow.addView(chip)
        }
        addFilterChip(AccountFilter.ALL, "Tất cả (${accounts.size})", null)
        addFilterChip(AccountFilter.ACTIVE, "Bật (${activeList.size})", UiTheme.STATUS_ACTIVE)
        addFilterChip(AccountFilter.PAUSED, "Tạm 4h (${pausedList.size})", UiTheme.STATUS_PAUSED)
        addFilterChip(AccountFilter.DISABLED, "Tắt (${disabledList.size})", UiTheme.STATUS_DISABLED)
        filterScroll.addView(filterRow)
        homeContent.addView(filterScroll)

        // 4. Grouped Account Cards: Active -> Paused 4h -> Disabled
        val grouped = when (accountFilter) {
            AccountFilter.ALL -> activeList + pausedList + disabledList
            AccountFilter.ACTIVE -> activeList
            AccountFilter.PAUSED -> pausedList
            AccountFilter.DISABLED -> disabledList
        }

        if (grouped.isEmpty()) {
            val emptyCard = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                background = UiTheme.roundedBg(this@MainActivity, UiTheme.BG_SURFACE, 16f, UiTheme.BORDER_SUBTLE, 1f)
                setPadding(dp(this@MainActivity, 20), dp(this@MainActivity, 22), dp(this@MainActivity, 20), dp(this@MainActivity, 22))
                addView(UiTheme.text(
                    this@MainActivity,
                    if (accounts.isEmpty()) "Chưa có tài khoản nào. Bấm '+ Thêm' hoặc đồng bộ accounts.json."
                    else "Không có tài khoản nào trong nhóm này.",
                    13f, UiTheme.TEXT_SECONDARY
                ).apply { gravity = Gravity.CENTER })
            }
            homeContent.addView(emptyCard)
        } else {
            for (acc in grouped) {
                val pause = pauses[acc.label]
                val card = buildAccountCard(acc, pause, finishes, now, skinAcc, skinOn, activeAcc == acc.label && botRunning)
                homeContent.addView(card)
            }
        }
    }

    private fun buildAccountCard(
        acc: AccountsStore.Account,
        pause: AccountsStore.Pause?,
        finishes: Map<String, Long>,
        now: Long,
        skinAcc: String,
        skinOn: Boolean,
        isRunningNow: Boolean
    ): LinearLayout {
        val isPaused = acc.enabled && pause != null
        val isActive = acc.enabled && pause == null
        val hasCreds = acc.garenaId.isNotBlank() && acc.password.isNotBlank()

        val cardBg = if (acc.enabled) UiTheme.BG_SURFACE else UiTheme.BG_SURFACE_MUTED
        val cardBorder = when {
            isActive -> UiTheme.STATUS_ACTIVE_BORDER
            isPaused -> UiTheme.STATUS_PAUSED_BORDER
            else -> UiTheme.BORDER_SUBTLE
        }
        val accentColor = when {
            isActive -> UiTheme.STATUS_ACTIVE
            isPaused -> UiTheme.STATUS_PAUSED
            else -> UiTheme.STATUS_DISABLED
        }
        val avatarBg = when {
            isActive -> UiTheme.STATUS_ACTIVE_BG
            isPaused -> UiTheme.STATUS_PAUSED_BG
            else -> UiTheme.STATUS_DISABLED_BG
        }
        val avatarTxtCol = when {
            isActive -> UiTheme.STATUS_ACTIVE_TEXT
            isPaused -> UiTheme.STATUS_PAUSED_TEXT
            else -> UiTheme.TEXT_MUTED
        }

        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = UiTheme.roundedBg(this@MainActivity, cardBg, 16f, cardBorder, 1f)
            setPadding(dp(this@MainActivity, 14), dp(this@MainActivity, 11), dp(this@MainActivity, 14), dp(this@MainActivity, 11))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(this@MainActivity, 10) }
        }

        // Header Row (Accent bar + Monogram + Name/Hidden Creds + Edit + Switch)
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        // State accent bar
        header.addView(View(this).apply {
            background = UiTheme.roundedBg(this@MainActivity, accentColor, 999f)
            layoutParams = LinearLayout.LayoutParams(dp(this@MainActivity, 4), dp(this@MainActivity, 36)).apply {
                marginEnd = dp(this@MainActivity, 10)
            }
        })
        // Monogram avatar
        val monogram = makeMonogram(acc.label)
        header.addView(LinearLayout(this).apply {
            gravity = Gravity.CENTER
            background = UiTheme.roundedBg(this@MainActivity, avatarBg, 10f)
            layoutParams = LinearLayout.LayoutParams(dp(this@MainActivity, 36), dp(this@MainActivity, 36)).apply {
                marginEnd = dp(this@MainActivity, 10)
            }
            addView(UiTheme.text(this@MainActivity, monogram, 12.5f, avatarTxtCol, bold = true))
        })

        // Name & hidden credential meta (NEVER show password!)
        val metaCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        metaCol.addView(UiTheme.text(
            this, acc.displayName, 14.5f,
            if (acc.enabled) UiTheme.TEXT_PRIMARY else UiTheme.TEXT_SECONDARY,
            bold = true
        ))
        val subRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(this@MainActivity, 2) }
        }
        subRow.addView(VectorIconView(this, IconKind.LOCK, if (hasCreds) UiTheme.TEXT_MUTED else UiTheme.STATUS_DANGER_TEXT, 11).apply {
            layoutParams = LinearLayout.LayoutParams(dp(this@MainActivity, 11), dp(this@MainActivity, 11)).apply {
                marginEnd = dp(this@MainActivity, 4)
            }
        })
        val credStatus = when {
            !hasCreds -> "${acc.label} · Thiếu đăng nhập"
            !acc.enabled -> "${acc.label} · Đã tắt · Đã lưu đăng nhập"
            else -> "${acc.label} · Đã lưu đăng nhập"
        }
        subRow.addView(UiTheme.text(this, credStatus, 11f, if (hasCreds) UiTheme.TEXT_MUTED else UiTheme.STATUS_DANGER_TEXT))
        metaCol.addView(subRow)
        header.addView(metaCol)

        // Edit icon button (opens Screen 02 Bottom Sheet)
        val editBtn = LinearLayout(this).apply {
            gravity = Gravity.CENTER
            background = UiTheme.roundedBg(this@MainActivity, UiTheme.BG_SURFACE_ALT, 8f)
            isClickable = true
            layoutParams = LinearLayout.LayoutParams(dp(this@MainActivity, 32), dp(this@MainActivity, 32)).apply {
                marginStart = dp(this@MainActivity, 8)
                marginEnd = dp(this@MainActivity, 8)
            }
            addView(VectorIconView(this@MainActivity, IconKind.EDIT, if (acc.enabled) UiTheme.TEXT_SECONDARY else UiTheme.TEXT_MUTED, 14))
            setOnClickListener { showAccountSheet(acc) }
        }
        header.addView(editBtn)

        // State Toggle Pill
        val switchState = when {
            isActive -> ToggleState.ON
            isPaused -> ToggleState.PAUSED
            else -> ToggleState.OFF
        }
        val toggle = TogglePillView(this, switchState).apply {
            setOnClickListener {
                toggleAccountEnabled(acc.label, !acc.enabled)
            }
        }
        header.addView(toggle)
        card.addView(header)

        // Body depends on state: Active (badges + 2x2 furnace grid), Paused4h (amber banner + summary), Disabled (compact!)
        if (isActive) {
            val badgesRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(this@MainActivity, 10) }
            }
            badgesRow.addView(UiTheme.statusBadge(
                this,
                if (isRunningNow) "Đang chạy" else "Đang bật",
                UiTheme.STATUS_ACTIVE_BG, UiTheme.STATUS_ACTIVE_BORDER,
                UiTheme.STATUS_ACTIVE_TEXT, UiTheme.STATUS_ACTIVE
            ).apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { marginEnd = dp(this@MainActivity, 6) }
            })
            if (acc.label == skinAcc) {
                if (skinOn) {
                    badgesRow.addView(UiTheme.statusBadge(
                        this, "Scan Skin",
                        UiTheme.BRAND_PRIMARY_BG, UiTheme.BRAND_PRIMARY_BORDER,
                        UiTheme.BRAND_PRIMARY, UiTheme.BRAND_PRIMARY
                    ))
                } else {
                    badgesRow.addView(UiTheme.statusBadge(
                        this, "Scan Skin (tắt)",
                        UiTheme.STATUS_DISABLED_BG, UiTheme.BORDER_SUBTLE,
                        UiTheme.TEXT_MUTED, UiTheme.STATUS_DISABLED
                    ))
                }
            }
            card.addView(badgesRow)

            // 2x2 Furnace Grid
            val grid = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(this@MainActivity, 10) }
            }
            grid.addView(buildFurnaceRow(acc.label, "cyber" to "Cyber", "workbench" to "Workbench", finishes, now))
            grid.addView(buildFurnaceRow(acc.label, "pharmacy" to "Pharmacy", "armor" to "Giáp", finishes, now).apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(this@MainActivity, 8) }
            })
            card.addView(grid)
        } else if (isPaused && pause != null) {
            // Amber 4-hour Auto-Pause Banner with 1-tap Resume button
            val banner = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = UiTheme.roundedBg(this@MainActivity, UiTheme.STATUS_PAUSED_BG, 10f, UiTheme.STATUS_PAUSED_BORDER, 1f)
                setPadding(dp(this@MainActivity, 10), dp(this@MainActivity, 8), dp(this@MainActivity, 10), dp(this@MainActivity, 8))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(this@MainActivity, 10) }
            }
            banner.addView(VectorIconView(this, IconKind.CLOCK, UiTheme.STATUS_PAUSED_TEXT, 16).apply {
                layoutParams = LinearLayout.LayoutParams(dp(this@MainActivity, 16), dp(this@MainActivity, 16)).apply {
                    marginEnd = dp(this@MainActivity, 8)
                }
            })
            val bannerTxt = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = dp(this@MainActivity, 8)
                }
            }
            val resumeTime = formatTimeShort(pause.until, now)
            bannerTxt.addView(UiTheme.text(this, "Tạm tắt 4h · Tự bật lại $resumeTime", 11.5f, UiTheme.STATUS_PAUSED_TEXT, bold = true))
            val reasonLabel = when {
                pause.reason.contains("match", ignoreCase = true) -> "Đang chơi trên thiết bị khác"
                pause.reason.contains("kicked", ignoreCase = true) -> "Bị đá về màn đăng nhập"
                pause.reason.isBlank() -> "Tạm hoãn tự động"
                else -> pause.reason
            }
            bannerTxt.addView(UiTheme.text(this, reasonLabel, 11f, UiTheme.TEXT_SECONDARY).apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(this@MainActivity, 2) }
            })
            banner.addView(bannerTxt)

            val resumeBtn = UiTheme.actionButton(
                this, "Bật lại",
                UiTheme.STATUS_PAUSED, UiTheme.STATUS_PAUSED, UiTheme.TEXT_ON_ACCENT,
                heightDp = 30, radiusDp = 8f, textSp = 11.5f
            ) {
                AccountsStore.clearAccountPause(this, acc.label)
                ForgeScheduler.scheduleNext(this)
                showFeedback("Đã bật lại ${acc.displayName}")
            }
            banner.addView(resumeBtn)
            card.addView(banner)

            // Compact summary of paused furnaces
            val soonest = listOf("cyber" to "Cyber", "workbench" to "Workbench", "pharmacy" to "Pharmacy", "armor" to "Giáp")
                .mapNotNull { (k, title) -> finishes["${acc.label}|$k"]?.let { title to it } }
                .minByOrNull { it.second }
            val pausedFooter = if (soonest != null) {
                val tm = if (soonest.second <= now) "ĐÃ XONG" else formatTimeShort(soonest.second, now)
                "4 lò đang tạm hoãn · Sớm nhất: ${soonest.first} $tm"
            } else {
                "4 lò đang tạm hoãn · Chưa có timer"
            }
            card.addView(UiTheme.text(this, pausedFooter, 11f, UiTheme.TEXT_MUTED).apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(this@MainActivity, 8) }
            })
        }

        return card
    }

    private fun buildFurnaceRow(
        accountLabel: String,
        leftFac: Pair<String, String>,
        rightFac: Pair<String, String>,
        finishes: Map<String, Long>,
        now: Long
    ): LinearLayout {
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        fun makeChip(fac: Pair<String, String>): LinearLayout {
            val finishAt = finishes["$accountLabel|${fac.first}"]
            val isReady = finishAt != null && finishAt <= now
            val timerStr = when {
                finishAt == null -> "Chờ timer"
                isReady -> "ĐÃ XONG"
                else -> formatTimeShort(finishAt, now)
            }
            return UiTheme.furnaceChip(this, fac.second, timerStr, isReady = isReady, isDimmed = finishAt == null)
        }
        val leftChip = makeChip(leftFac).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(this@MainActivity, 8)
            }
        }
        val rightChip = makeChip(rightFac).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        row.addView(leftChip)
        row.addView(rightChip)
        return row
    }

    // =========================================================================
    // SCREEN 02: EDIT / ADD ACCOUNT BOTTOM SHEET (Safe Credential Modal)
    // =========================================================================

    private fun showAccountSheet(existing: AccountsStore.Account?) {
        val dialog = Dialog(this, R.style.Theme_FbotSheetDialog)
        val isEdit = existing != null
        val accountsNow = AccountsStore.load(this)
        val pause = existing?.let { AccountsStore.accountPauses(this)[it.label] }
        var enabledVal = existing?.enabled ?: true
        var isSkinAccVal = existing?.label == AccountsStore.skinAccount(this)
        var passwordVisible = false
        var clearPauseRequested = false

        val wrapper = FrameLayout(this).apply {
            setBackgroundColor(android.graphics.Color.TRANSPARENT)
            setOnClickListener { dialog.dismiss() }
        }

        val sheetScroll = ScrollView(this).apply {
            background = UiTheme.topRoundedBg(this@MainActivity, UiTheme.BG_SURFACE, 24f, UiTheme.BORDER_STRONG)
            isClickable = true
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM
            )
        }

        val sheet = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(this@MainActivity, 20), dp(this@MainActivity, 10), dp(this@MainActivity, 20), dp(this@MainActivity, 28))
        }

        // Drag handle pill
        sheet.addView(View(this).apply {
            background = UiTheme.roundedBg(this@MainActivity, UiTheme.BORDER_STRONG, 999f)
            layoutParams = LinearLayout.LayoutParams(dp(this@MainActivity, 40), dp(this@MainActivity, 4)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                bottomMargin = dp(this@MainActivity, 14)
            }
        })

        // Sheet header
        val head = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(this@MainActivity, 12) }
        }
        val titleCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        titleCol.addView(UiTheme.text(this, if (isEdit) "Chỉnh sửa tài khoản" else "Thêm tài khoản mới", 18f, UiTheme.TEXT_PRIMARY, bold = true))
        titleCol.addView(UiTheme.text(
            this,
            if (isEdit) "${existing!!.label} · ${existing.displayName}" else "Điền thông tin đăng nhập Garena",
            11.5f, UiTheme.TEXT_SECONDARY
        ).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(this@MainActivity, 2) }
        })
        head.addView(titleCol)

        val closeBtn = LinearLayout(this).apply {
            gravity = Gravity.CENTER
            background = UiTheme.circleBg(this@MainActivity, UiTheme.BG_SURFACE_ALT)
            isClickable = true
            layoutParams = LinearLayout.LayoutParams(dp(this@MainActivity, 32), dp(this@MainActivity, 32))
            addView(VectorIconView(this@MainActivity, IconKind.CLOSE, UiTheme.TEXT_SECONDARY, 16))
            setOnClickListener { dialog.dismiss() }
        }
        head.addView(closeBtn)
        sheet.addView(head)

        // Privacy notice box
        val notice = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = UiTheme.roundedBg(this@MainActivity, UiTheme.BRAND_PRIMARY_BG, 10f, UiTheme.BRAND_PRIMARY_BORDER, 1f)
            setPadding(dp(this@MainActivity, 12), dp(this@MainActivity, 10), dp(this@MainActivity, 12), dp(this@MainActivity, 10))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(this@MainActivity, 12) }
        }
        notice.addView(VectorIconView(this, IconKind.LOCK, UiTheme.BRAND_PRIMARY, 15).apply {
            layoutParams = LinearLayout.LayoutParams(dp(this@MainActivity, 15), dp(this@MainActivity, 15)).apply {
                marginEnd = dp(this@MainActivity, 8)
            }
        })
        notice.addView(UiTheme.text(
            this,
            "Mật khẩu được ẩn hoàn toàn trên màn hình chính và chỉ chỉnh sửa tại đây.",
            11.5f, UiTheme.BRAND_PRIMARY
        ).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        sheet.addView(notice)

        fun addInputField(
            label: String,
            initial: String,
            hint: String,
            helper: String? = null,
            isPassword: Boolean = false
        ): EditText {
            sheet.addView(UiTheme.text(this, label, 11.5f, UiTheme.TEXT_SECONDARY, bold = true).apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(this@MainActivity, 5) }
            })
            val box = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = UiTheme.roundedBg(this@MainActivity, UiTheme.BG_SURFACE_ALT, 10f, UiTheme.BORDER_SUBTLE, 1f)
                setPadding(dp(this@MainActivity, 12), dp(this@MainActivity, 2), dp(this@MainActivity, 10), dp(this@MainActivity, 2))
                minimumHeight = dp(this@MainActivity, 44)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(this@MainActivity, if (helper != null) 4 else 10) }
            }
            val edit = EditText(this).apply {
                setText(initial)
                this.hint = hint
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                setTextColor(UiTheme.TEXT_PRIMARY)
                setHintTextColor(UiTheme.TEXT_MUTED)
                background = null
                isSingleLine = true
                inputType = if (isPassword) {
                    InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
                } else {
                    InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                }
                typeface = android.graphics.Typeface.SANS_SERIF
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            box.addView(edit)
            if (isPassword) {
                val eyeIcon = VectorIconView(this, IconKind.EYE_OFF, UiTheme.TEXT_SECONDARY, 18)
                val eyeBtn = LinearLayout(this).apply {
                    gravity = Gravity.CENTER
                    isClickable = true
                    layoutParams = LinearLayout.LayoutParams(dp(this@MainActivity, 34), dp(this@MainActivity, 34))
                    addView(eyeIcon)
                    setOnClickListener {
                        passwordVisible = !passwordVisible
                        val sel = edit.selectionEnd.coerceAtLeast(0)
                        edit.inputType = if (passwordVisible) {
                            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
                        } else {
                            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
                        }
                        edit.typeface = android.graphics.Typeface.SANS_SERIF
                        edit.setSelection(minOf(sel, edit.text.length))
                        eyeIcon.kind = if (passwordVisible) IconKind.EYE else IconKind.EYE_OFF
                        eyeIcon.invalidate()
                    }
                }
                box.addView(eyeBtn)
            }
            sheet.addView(box)
            if (helper != null) {
                sheet.addView(UiTheme.text(this, helper, 11f, UiTheme.TEXT_MUTED).apply {
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = dp(this@MainActivity, 10) }
                })
            }
            return edit
        }

        val defaultLabel = existing?.label ?: "acc${accountsNow.size + 1}"
        val etLabel = addInputField("Mã tài khoản (Label)", defaultLabel, "vd: acc1", "Dùng làm khóa lưu timer 4 lò chế đồ")
        val etName = addInputField("Tên hiển thị", existing?.name ?: "", "vd: T1Lucifer")
        val etId = addInputField("Garena ID / Email", existing?.garenaId ?: "", "Nhập email hoặc Garena ID")
        val etPw = addInputField(
            "Mật khẩu",
            "",
            if (isEdit && existing!!.password.isNotBlank()) "••••••••••••" else "Nhập mật khẩu Garena",
            if (isEdit) "Để trống nếu giữ nguyên mật khẩu hiện tại" else null,
            isPassword = true
        )

        val errLabel = UiTheme.text(this, "", 11.5f, UiTheme.STATUS_DANGER_TEXT).apply {
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(this@MainActivity, 8) }
        }
        sheet.addView(errLabel)

        // Account State Controls Card inside sheet
        val ctrlCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = UiTheme.roundedBg(this@MainActivity, UiTheme.BG_SURFACE_ALT, 12f, UiTheme.BORDER_SUBTLE, 1f)
            setPadding(dp(this@MainActivity, 12), dp(this@MainActivity, 10), dp(this@MainActivity, 12), dp(this@MainActivity, 10))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(this@MainActivity, 14) }
        }

        val enToggle = TogglePillView(this, if (enabledVal) ToggleState.ON else ToggleState.OFF)
        enToggle.setOnClickListener {
            enabledVal = !enabledVal
            enToggle.state = if (enabledVal) ToggleState.ON else ToggleState.OFF
        }
        ctrlCard.addView(buildSwitchRow("Cho phép bot đăng nhập", "Tự động nhận & đúc đồ cho tài khoản này", enToggle))

        ctrlCard.addView(UiTheme.divider(this, 8))
        val skinToggle = TogglePillView(this, if (isSkinAccVal) ToggleState.ON else ToggleState.OFF)
        skinToggle.setOnClickListener {
            isSkinAccVal = !isSkinAccVal
            skinToggle.state = if (isSkinAccVal) ToggleState.ON else ToggleState.OFF
        }
        ctrlCard.addView(buildSwitchRow("Dùng làm tài khoản Scan Skin", "Chỉ định tài khoản này để quét chợ skin", skinToggle))

        if (pause != null) {
            ctrlCard.addView(UiTheme.divider(this, 8))
            val pauseRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val pauseLbl = UiTheme.text(
                this,
                "Tạm tắt 4h đến ${formatTimeShort(pause.until, System.currentTimeMillis())}",
                12f, UiTheme.STATUS_PAUSED_TEXT, bold = true
            ).apply {
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            pauseRow.addView(pauseLbl)
            lateinit var clearBtn: LinearLayout
            clearBtn = UiTheme.actionButton(
                this, "Xóa tạm tắt",
                UiTheme.STATUS_PAUSED, UiTheme.STATUS_PAUSED, UiTheme.TEXT_ON_ACCENT,
                heightDp = 30, radiusDp = 8f, textSp = 11.5f
            ) {
                clearPauseRequested = true
                pauseLbl.text = "Sẽ gỡ tạm tắt khi lưu"
                pauseLbl.setTextColor(UiTheme.STATUS_ACTIVE_TEXT)
                clearBtn.visibility = View.GONE
            }
            pauseRow.addView(clearBtn)
            ctrlCard.addView(pauseRow)
        }
        sheet.addView(ctrlCard)

        // Sticky Footer Buttons
        val actions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        actions.addView(UiTheme.actionButton(
            this, "Hủy",
            UiTheme.BG_SURFACE_ALT, UiTheme.BORDER_STRONG, UiTheme.TEXT_PRIMARY
        ) {
            dialog.dismiss()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(this@MainActivity, 10)
            }
        })
        actions.addView(UiTheme.actionButton(
            this, if (isEdit) "Lưu thay đổi" else "Thêm tài khoản",
            UiTheme.STATUS_ACTIVE, UiTheme.STATUS_ACTIVE, UiTheme.TEXT_ON_ACCENT
        ) {
            val newLabel = etLabel.text.toString().trim()
            val newName = etName.text.toString().trim()
            val newId = etId.text.toString().trim()
            val typedPw = etPw.text.toString().trim()
            val finalPw = if (typedPw.isNotBlank()) typedPw else (existing?.password ?: "")

            if (newLabel.isBlank()) {
                errLabel.text = "Mã tài khoản không được để trống."
                errLabel.visibility = View.VISIBLE
                return@actionButton
            }
            val current = AccountsStore.load(this).toMutableList()
            val duplicate = current.any {
                it.label == newLabel && (!isEdit || it.label != existing!!.label)
            }
            if (duplicate) {
                errLabel.text = "Mã tài khoản '$newLabel' đã tồn tại."
                errLabel.visibility = View.VISIBLE
                return@actionButton
            }
            val updated = AccountsStore.Account(newLabel, newId, finalPw, enabledVal, newName)
            if (isEdit) {
                val idx = current.indexOfFirst { it.label == existing!!.label }
                if (idx >= 0) current[idx] = updated else current.add(updated)
            } else {
                current.add(updated)
            }
            AccountsStore.save(this, current)
            if (isSkinAccVal) {
                AccountsStore.setSkinAccount(this, newLabel)
            }
            if (clearPauseRequested || (isEdit && !existing!!.enabled && enabledVal)) {
                AccountsStore.clearAccountPause(this, newLabel)
            }
            stopRunIfActiveDisabled(current)
            ForgeScheduler.scheduleNext(this)
            dialog.dismiss()
            showFeedback("Đã lưu tài khoản ${updated.displayName}")
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        sheet.addView(actions)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            wrapper.setOnApplyWindowInsetsListener { _, insets ->
                val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.ime())
                sheet.setPadding(
                    dp(this, 20), dp(this, 10), dp(this, 20),
                    bars.bottom + dp(this, 22)
                )
                insets
            }
        }
        sheetScroll.addView(sheet)
        wrapper.addView(sheetScroll)
        dialog.setContentView(wrapper)
        dialog.window?.apply {
            setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT)
            setGravity(Gravity.BOTTOM)
        }
        dialog.show()
    }

    // =========================================================================
    // SCREEN 03: SETTINGS & OEM PERMISSIONS
    // =========================================================================

    private fun renderSettings(svcOn: Boolean, force: Boolean) {
        val prefs = getSharedPreferences("fbot_accounts", MODE_PRIVATE)
        val autoSell = prefs.getBoolean("auto_sell", false)
        val skinOn = AccountsStore.skinEnabled(this)
        val skinAcc = AccountsStore.skinAccount(this)
        val skinFav = prefs.getBoolean("skin_add_favorites", false)
        val groupMin = AccountsStore.groupWindowMs(this) / 60_000L
        val durs = AccountsStore.durations(this)
        val overlayOk = Settings.canDrawOverlays(this)
        val alarmOk = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            (getSystemService(Context.ALARM_SERVICE) as AlarmManager).canScheduleExactAlarms()
        } else true
        val batteryOk = try {
            (getSystemService(Context.POWER_SERVICE) as PowerManager).isIgnoringBatteryOptimizations(packageName)
        } catch (_: Exception) { false }

        val fp = listOf(svcOn, autoSell, skinOn, skinAcc, skinFav, groupMin, durs.hashCode(), overlayOk, alarmOk, batteryOk).joinToString("|")
        if (!force && fp == lastSettingsFingerprint) return
        lastSettingsFingerprint = fp

        settingsContent.removeAllViews()

        // Section 1: Tự động hóa
        val autoCard = addSectionCard(settingsContent, "Tự động hóa", "Tự lưu")

        val sellToggle = TogglePillView(this, if (autoSell) ToggleState.ON else ToggleState.OFF).apply {
            setOnClickListener {
                prefs.edit().putBoolean("auto_sell", !autoSell).apply()
                refreshAll(force = true)
            }
        }
        autoCard.addView(buildSwitchRow(
            "Auto bán giáp",
            if (autoSell) "Tự bấm LIST sau khi nhận giáp" else "Đang tắt (dry-run, không list)",
            sellToggle
        ))

        autoCard.addView(UiTheme.divider(this, 10))
        val skinToggle = TogglePillView(this, if (skinOn) ToggleState.ON else ToggleState.OFF).apply {
            setOnClickListener {
                val next = !skinOn
                AccountsStore.setSkinEnabled(this@MainActivity, next)
                ReportScheduler.scheduleNext(this@MainActivity)
                ForgeScheduler.scheduleNext(this@MainActivity)
                refreshAll(force = true)
            }
        }
        autoCard.addView(buildSwitchRow(
            "Scan skin & Báo cáo 21:00",
            "Tài khoản: $skinAcc · Tắt luôn báo cáo ngày",
            skinToggle
        ))

        autoCard.addView(UiTheme.divider(this, 10))
        val favToggle = TogglePillView(this, if (skinFav && skinOn) ToggleState.ON else ToggleState.OFF).apply {
            alpha = if (skinOn) 1f else 0.45f
            setOnClickListener {
                if (!skinOn) return@setOnClickListener
                prefs.edit().putBoolean("skin_add_favorites", !skinFav).apply()
                refreshAll(force = true)
            }
        }
        autoCard.addView(buildSwitchRow(
            "Tự thêm skin yêu thích",
            if (skinOn) "Tự đánh dấu yêu thích các skin khớp ngưỡng" else "Đang tắt theo công tắc Scan skin",
            favToggle,
            muted = !skinOn
        ))

        autoCard.addView(UiTheme.divider(this, 10))
        autoCard.addView(buildSwitchRow(
            "Gom lò thông minh",
            "Nhận + đúc các lò xong gần nhau trong 1 lượt",
            buildValuePill("$groupMin phút") { showGroupWindowDialog(groupMin) }
        ))

        autoCard.addView(UiTheme.divider(this, 10))
        val durSummary = "Cyber ${fmtHours(durs["cyber"] ?: 540)} · Work ${fmtHours(durs["workbench"] ?: 450)} · Pharm ${fmtHours(durs["pharmacy"] ?: 1080)} · Giáp ${fmtHours(durs["armor"] ?: 900)}"
        autoCard.addView(buildSwitchRow(
            "Thời gian đúc ước lượng",
            durSummary,
            buildValuePill("Sửa") { showDurationsDialog(durs) }
        ))

        // Section 2: Quyền & Chống tắt ngầm
        val readyCount = listOf(svcOn, overlayOk, alarmOk, batteryOk).count { it }
        val oem = Build.MANUFACTURER.replaceFirstChar { it.uppercaseChar() }
        val permCard = addSectionCard(settingsContent, "Quyền & Chống tắt ngầm", "$oem · $readyCount/4")

        permCard.addView(buildPermRow(
            "Accessibility Service",
            "Bắt buộc để đọc & thao tác game",
            ok = svcOn, critical = true
        ) { openAccessibilitySettings() })

        permCard.addView(UiTheme.divider(this, 10))
        permCard.addView(buildPermRow(
            "Hiển thị trên ứng dụng khác",
            "Hỗ trợ mở game từ nền",
            ok = overlayOk, critical = false
        ) {
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
        })

        permCard.addView(UiTheme.divider(this, 10))
        permCard.addView(buildPermRow(
            "Báo thức chính xác",
            "Đánh thức đúng giờ lò xong",
            ok = alarmOk, critical = false
        ) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                startActivity(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:$packageName")))
            }
        })

        permCard.addView(UiTheme.divider(this, 10))
        permCard.addView(buildPermRow(
            "Tự khởi chạy & Pin nền",
            "Khóa đa nhiệm, pin Không hạn chế (OEM)",
            ok = batteryOk, critical = false, warnLabel = "Kiểm tra"
        ) {
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
        })
    }

    // =========================================================================
    // SCREEN 04: REPORTS & SYSTEM HEALTH
    // =========================================================================

    private fun renderReports(svcOn: Boolean, force: Boolean) {
        val skinOn = AccountsStore.skinEnabled(this)
        val (tgPending, tgFailed) = telegramCounts()
        val tgConfigured = Telegram.configured(this)
        val tgMasked = Telegram.maskedChat(this)
        val tgThread = Telegram.threadId(this)
        val fp = listOf(svcOn, skinOn, tgPending, tgFailed, tgConfigured, tgMasked, tgThread, sendingReport, reportTextCache?.hashCode()).joinToString("|")
        if (!force && fp == lastReportsFingerprint) return
        lastReportsFingerprint = fp

        reportsContent.removeAllViews()

        if (!svcOn) {
            reportsContent.addView(buildServiceOffBanner().apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(this@MainActivity, 12) }
            })
        }

        // Skin Report Card
        val repCard = addSectionCard(reportsContent, "Báo cáo Skin hôm nay", "Ngưỡng < 8.000")

        val repStatus = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(this@MainActivity, 10) }
        }
        repStatus.addView(UiTheme.text(this, "Lịch quét & báo cáo 21:00", 13.5f, UiTheme.TEXT_PRIMARY, bold = true).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        repStatus.addView(
            if (skinOn) UiTheme.statusBadge(this, "Đang bật", UiTheme.STATUS_ACTIVE_BG, UiTheme.STATUS_ACTIVE_BORDER, UiTheme.STATUS_ACTIVE_TEXT, UiTheme.STATUS_ACTIVE)
            else UiTheme.statusBadge(this, "Đang tắt", UiTheme.STATUS_DISABLED_BG, UiTheme.BORDER_SUBTLE, UiTheme.TEXT_MUTED, UiTheme.STATUS_DISABLED)
        )
        repCard.addView(repStatus)

        val btnRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(this@MainActivity, 12) }
        }
        btnRow.addView(UiTheme.actionButton(
            this, "Xem báo cáo",
            UiTheme.BG_SURFACE_ALT, UiTheme.BORDER_STRONG, UiTheme.TEXT_PRIMARY
        ) {
            reportTextCache = SkinData.buildReport(this)
            refreshAll(force = true)
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(this@MainActivity, 10)
            }
        })
        btnRow.addView(UiTheme.actionButton(
            this, if (sendingReport) "Đang gửi..." else "Gửi Telegram",
            UiTheme.STATUS_ACTIVE, UiTheme.STATUS_ACTIVE, UiTheme.TEXT_ON_ACCENT
        ) {
            if (sendingReport) return@actionButton
            sendingReport = true
            reportTextCache = "Đang gửi báo cáo qua Telegram..."
            refreshAll(force = true)
            Thread {
                val res = SkinData.sendReport(this)
                runOnUiThread {
                    sendingReport = false
                    reportTextCache = res
                    refreshAll(force = true)
                }
            }.start()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        repCard.addView(btnRow)

        val previewBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = UiTheme.roundedBg(this@MainActivity, UiTheme.BG_SURFACE_ALT, 12f, UiTheme.BORDER_SUBTLE, 1f)
            setPadding(dp(this@MainActivity, 12), dp(this@MainActivity, 10), dp(this@MainActivity, 12), dp(this@MainActivity, 10))
        }
        val bodyText = reportTextCache?.ifBlank { null } ?: "Bấm 'Xem báo cáo' để tải tổng hợp hôm nay."
        previewBox.addView(UiTheme.text(this, bodyText, 11.5f, UiTheme.TEXT_SECONDARY, mono = true))
        repCard.addView(previewBox)

        // Telegram & Logs Storage Card
        val sysCard = addSectionCard(reportsContent, "Telegram & Nhật ký", "Gọn nhẹ")
        val tgTargetSub = when {
            !tgConfigured -> "Chưa cấu hình bot/group nhận báo cáo"
            tgThread > 0L -> "Đã cấu hình · Group $tgMasked · Topic #$tgThread"
            else -> "Đã cấu hình · Group $tgMasked"
        }
        sysCard.addView(buildSwitchRow(
            "Bot & Group Telegram",
            tgTargetSub,
            buildValuePill(if (tgConfigured) "Sửa" else "Thiết lập") { showTelegramSheet() }
        ))
        sysCard.addView(UiTheme.divider(this, 10))
        val outboxText = "$tgPending chờ · $tgFailed lỗi"
        val outboxCol = when {
            tgFailed > 0 -> UiTheme.STATUS_DANGER_TEXT
            tgPending > 0 -> UiTheme.STATUS_PAUSED_TEXT
            else -> UiTheme.STATUS_ACTIVE_TEXT
        }
        sysCard.addView(buildSwitchRow(
            "Hàng đợi Telegram",
            "Tự động thử lại khi có mạng",
            UiTheme.text(this, outboxText, 12f, outboxCol, bold = true)
        ))
        sysCard.addView(UiTheme.divider(this, 10))
        sysCard.addView(buildSwitchRow(
            "Nhật ký hệ thống (Log)",
            "Lưu file tự động (giữ 12 tuần)",
            UiTheme.text(this, "Không đổ UI", 12f, UiTheme.TEXT_SECONDARY, bold = true)
        ))
        sysCard.addView(UiTheme.divider(this, 10))
        sysCard.addView(buildSwitchRow(
            "Màn hình & Scale",
            "Tự động tương thích đa độ phân giải",
            UiTheme.text(this, DisplayScaler.describe(this), 11.5f, UiTheme.BRAND_PRIMARY, bold = true)
        ))
    }

    // =========================================================================
    // SHARED UI BUILDERS & DIALOGS
    // =========================================================================

    private fun buildServiceOffBanner(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = UiTheme.roundedBg(this@MainActivity, UiTheme.STATUS_DANGER_BG, 16f, UiTheme.STATUS_DANGER_BORDER, 1f)
        setPadding(dp(this@MainActivity, 14), dp(this@MainActivity, 12), dp(this@MainActivity, 14), dp(this@MainActivity, 12))

        val head = LinearLayout(this@MainActivity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(this@MainActivity, 6) }
        }
        head.addView(VectorIconView(this@MainActivity, IconKind.ALERT, UiTheme.STATUS_DANGER_TEXT, 16).apply {
            layoutParams = LinearLayout.LayoutParams(dp(this@MainActivity, 16), dp(this@MainActivity, 16)).apply {
                marginEnd = dp(this@MainActivity, 8)
            }
        })
        head.addView(UiTheme.text(this@MainActivity, "Accessibility Service đang tắt", 14f, UiTheme.STATUS_DANGER_TEXT, bold = true).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        head.addView(UiTheme.actionButton(
            this@MainActivity, "Bật lại",
            UiTheme.STATUS_DANGER, UiTheme.STATUS_DANGER, UiTheme.TEXT_WHITE,
            heightDp = 30, radiusDp = 8f, textSp = 11.5f
        ) { openAccessibilitySettings() })
        addView(head)

        addView(UiTheme.text(
            this@MainActivity,
            "Bot không thể tự mở game hoặc đúc đồ khi quyền này đang tắt. Chạm 'Bật lại' để cấp quyền ngay.",
            11.5f, UiTheme.STATUS_DANGER_TEXT
        ))
    }

    private fun addSectionCard(parent: LinearLayout, title: String, rightCaption: String): LinearLayout {
        val head = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(this@MainActivity, 4)
                bottomMargin = dp(this@MainActivity, 8)
            }
        }
        head.addView(UiTheme.text(this, title, 15f, UiTheme.TEXT_PRIMARY, bold = true).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        head.addView(UiTheme.text(this, rightCaption, 11.5f, UiTheme.TEXT_SECONDARY))
        parent.addView(head)

        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = UiTheme.roundedBg(this@MainActivity, UiTheme.BG_SURFACE, 16f, UiTheme.BORDER_SUBTLE, 1f)
            setPadding(dp(this@MainActivity, 14), dp(this@MainActivity, 12), dp(this@MainActivity, 14), dp(this@MainActivity, 12))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(this@MainActivity, 14) }
        }
        parent.addView(card)
        return card
    }

    private fun buildSwitchRow(title: String, subtitle: String, rightView: View, muted: Boolean = false): LinearLayout =
        LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            val left = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = dp(this@MainActivity, 10)
                }
                addView(UiTheme.text(this@MainActivity, title, 13.5f, if (muted) UiTheme.TEXT_MUTED else UiTheme.TEXT_PRIMARY, bold = true))
                addView(UiTheme.text(this@MainActivity, subtitle, 11.5f, if (muted) UiTheme.TEXT_MUTED else UiTheme.TEXT_SECONDARY).apply {
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { topMargin = dp(this@MainActivity, 2) }
                })
            }
            addView(left)
            addView(rightView)
        }

    private fun buildPermRow(
        title: String,
        subtitle: String,
        ok: Boolean,
        critical: Boolean,
        warnLabel: String = "Cần bật",
        onClick: () -> Unit
    ): LinearLayout {
        val badge = when {
            ok -> UiTheme.statusBadge(this, "Đã bật", UiTheme.STATUS_ACTIVE_BG, UiTheme.STATUS_ACTIVE_BORDER, UiTheme.STATUS_ACTIVE_TEXT, UiTheme.STATUS_ACTIVE)
            critical -> UiTheme.statusBadge(this, warnLabel, UiTheme.STATUS_DANGER_BG, UiTheme.STATUS_DANGER_BORDER, UiTheme.STATUS_DANGER_TEXT, UiTheme.STATUS_DANGER)
            else -> UiTheme.statusBadge(this, warnLabel, UiTheme.STATUS_PAUSED_BG, UiTheme.STATUS_PAUSED_BORDER, UiTheme.STATUS_PAUSED_TEXT, UiTheme.STATUS_PAUSED)
        }
        return buildSwitchRow(title, subtitle, badge).apply {
            isClickable = true
            setOnClickListener { onClick() }
        }
    }

    private fun buildValuePill(text: String, onClick: () -> Unit): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        background = UiTheme.roundedBg(this@MainActivity, UiTheme.BG_SURFACE_ALT, 8f, UiTheme.BORDER_SUBTLE, 1f)
        setPadding(dp(this@MainActivity, 10), dp(this@MainActivity, 5), dp(this@MainActivity, 8), dp(this@MainActivity, 5))
        isClickable = true
        addView(UiTheme.text(this@MainActivity, text, 11.5f, UiTheme.TEXT_PRIMARY, bold = true))
        addView(VectorIconView(this@MainActivity, IconKind.CHEVRON, UiTheme.TEXT_SECONDARY, 12).apply {
            layoutParams = LinearLayout.LayoutParams(dp(this@MainActivity, 12), dp(this@MainActivity, 12)).apply {
                marginStart = dp(this@MainActivity, 3)
            }
        })
        setOnClickListener { onClick() }
    }

    private fun showTelegramSheet() {
        val dialog = Dialog(this, R.style.Theme_FbotSheetDialog)
        val existingToken = Telegram.token(this)
        val existingChat = Telegram.chat(this)
        val existingThread = Telegram.threadId(this)
        var tokenVisible = false
        var testing = false

        val wrapper = FrameLayout(this).apply {
            setBackgroundColor(android.graphics.Color.TRANSPARENT)
            setOnClickListener { dialog.dismiss() }
        }
        val scroll = ScrollView(this).apply {
            background = UiTheme.topRoundedBg(this@MainActivity, UiTheme.BG_SURFACE, 24f, UiTheme.BORDER_STRONG)
            isClickable = true
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM
            )
        }
        val sheet = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(this@MainActivity, 20), dp(this@MainActivity, 10), dp(this@MainActivity, 20), dp(this@MainActivity, 28))
        }

        // Drag handle
        sheet.addView(View(this).apply {
            background = UiTheme.roundedBg(this@MainActivity, UiTheme.BORDER_STRONG, 999f)
            layoutParams = LinearLayout.LayoutParams(dp(this@MainActivity, 40), dp(this@MainActivity, 4)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                bottomMargin = dp(this@MainActivity, 14)
            }
        })

        // Header
        val head = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(this@MainActivity, 12)
            }
        }
        val headTxt = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            addView(UiTheme.text(this@MainActivity, "Cấu hình Telegram", 18f, UiTheme.TEXT_PRIMARY, bold = true))
            addView(UiTheme.text(this@MainActivity, "Nhận cảnh báo & báo cáo theo group riêng", 11.5f, UiTheme.TEXT_SECONDARY).apply {
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = dp(this@MainActivity, 2)
                }
            })
        }
        head.addView(headTxt)
        head.addView(LinearLayout(this).apply {
            gravity = Gravity.CENTER
            background = UiTheme.circleBg(this@MainActivity, UiTheme.BG_SURFACE_ALT)
            isClickable = true
            layoutParams = LinearLayout.LayoutParams(dp(this@MainActivity, 32), dp(this@MainActivity, 32))
            addView(VectorIconView(this@MainActivity, IconKind.CLOSE, UiTheme.TEXT_SECONDARY, 16))
            setOnClickListener { dialog.dismiss() }
        })
        sheet.addView(head)

        // Info note
        val info = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = UiTheme.roundedBg(this@MainActivity, UiTheme.BRAND_PRIMARY_BG, 10f, UiTheme.BRAND_PRIMARY_BORDER, 1f)
            setPadding(dp(this@MainActivity, 12), dp(this@MainActivity, 10), dp(this@MainActivity, 12), dp(this@MainActivity, 10))
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(this@MainActivity, 12)
            }
            addView(VectorIconView(this@MainActivity, IconKind.LOCK, UiTheme.BRAND_PRIMARY, 15).apply {
                layoutParams = LinearLayout.LayoutParams(dp(this@MainActivity, 15), dp(this@MainActivity, 15)).apply {
                    marginEnd = dp(this@MainActivity, 8)
                }
            })
            addView(UiTheme.text(this@MainActivity, "Cấu hình lưu riêng trên máy này (hoặc đồng bộ từ telegram.json qua PC). Mỗi máy có thể báo về một group khác nhau.", 11.5f, UiTheme.BRAND_PRIMARY).apply {
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            })
        }
        sheet.addView(info)

        fun addField(label: String, initial: String, hint: String, helper: String?, isSecret: Boolean = false, isNumeric: Boolean = false): EditText {
            sheet.addView(UiTheme.text(this, label, 11.5f, UiTheme.TEXT_SECONDARY, bold = true).apply {
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = dp(this@MainActivity, 5)
                }
            })
            val box = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = UiTheme.roundedBg(this@MainActivity, UiTheme.BG_SURFACE_ALT, 10f, UiTheme.BORDER_SUBTLE, 1f)
                setPadding(dp(this@MainActivity, 12), dp(this@MainActivity, 2), dp(this@MainActivity, 10), dp(this@MainActivity, 2))
                minimumHeight = dp(this@MainActivity, 44)
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = dp(this@MainActivity, if (helper != null) 4 else 10)
                }
            }
            val edit = EditText(this).apply {
                setText(initial)
                this.hint = hint
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                setTextColor(UiTheme.TEXT_PRIMARY)
                setHintTextColor(UiTheme.TEXT_MUTED)
                background = null
                isSingleLine = true
                inputType = when {
                    isSecret -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
                    isNumeric -> InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_SIGNED
                    else -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                }
                typeface = android.graphics.Typeface.SANS_SERIF
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            box.addView(edit)
            if (isSecret) {
                val eyeIc = VectorIconView(this, IconKind.EYE_OFF, UiTheme.TEXT_SECONDARY, 18)
                box.addView(LinearLayout(this).apply {
                    gravity = Gravity.CENTER
                    isClickable = true
                    layoutParams = LinearLayout.LayoutParams(dp(this@MainActivity, 34), dp(this@MainActivity, 34))
                    addView(eyeIc)
                    setOnClickListener {
                        tokenVisible = !tokenVisible
                        val sel = edit.selectionEnd.coerceAtLeast(0)
                        edit.inputType = if (tokenVisible) {
                            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
                        } else {
                            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
                        }
                        edit.typeface = android.graphics.Typeface.SANS_SERIF
                        edit.setSelection(minOf(sel, edit.text.length))
                        eyeIc.kind = if (tokenVisible) IconKind.EYE else IconKind.EYE_OFF
                        eyeIc.invalidate()
                    }
                })
            }
            sheet.addView(box)
            if (helper != null) {
                sheet.addView(UiTheme.text(this, helper, 11f, UiTheme.TEXT_MUTED).apply {
                    layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                        bottomMargin = dp(this@MainActivity, 10)
                    }
                })
            }
            return edit
        }

        val etToken = addField(
            "Bot Token (@BotFather)",
            "",
            if (existingToken.isNotBlank()) "••••••••••••" else "123456789:AA...",
            if (existingToken.isNotBlank()) "Để trống nếu giữ nguyên Bot Token hiện tại" else "Tạo bot bằng @BotFather rồi dán token vào đây",
            isSecret = true
        )
        val etChat = addField(
            "Chat ID / Group ID",
            existingChat,
            "vd: -1001234567890",
            "Group Telegram thường bắt đầu bằng dấu - (hoặc -100...)",
            isNumeric = true
        )
        val etThread = addField(
            "Topic ID (tùy chọn)",
            if (existingThread > 0L) existingThread.toString() else "",
            "Để trống nếu group không chia Topic",
            null,
            isNumeric = true
        )

        val statusTxt = UiTheme.text(this, "", 11.5f, UiTheme.BRAND_PRIMARY).apply {
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(this@MainActivity, 10)
            }
        }
        sheet.addView(statusTxt)

        fun applyInputs(): Boolean {
            val typedToken = etToken.text.toString().removePrefix("bot").trim()
            val finalToken = if (typedToken.isNotBlank()) typedToken else existingToken
            val finalChat = etChat.text.toString().trim()
            val threadRaw = etThread.text.toString().trim()
            val finalThread = if (threadRaw.isBlank()) 0L else (threadRaw.toLongOrNull() ?: -1L)

            if (finalToken.isBlank() || finalChat.isBlank()) {
                statusTxt.text = "Cần nhập đủ Bot Token và Chat ID."
                statusTxt.setTextColor(UiTheme.STATUS_DANGER_TEXT)
                statusTxt.visibility = View.VISIBLE
                return false
            }
            if (finalThread < 0L) {
                statusTxt.text = "Topic ID phải là số dương hoặc để trống."
                statusTxt.setTextColor(UiTheme.STATUS_DANGER_TEXT)
                statusTxt.visibility = View.VISIBLE
                return false
            }
            Telegram.setCredentials(this, finalToken, finalChat, finalThread)
            refreshAll(force = true)
            return true
        }

        val btnRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(this@MainActivity, 4)
            }
        }
        btnRow.addView(UiTheme.actionButton(
            this, "Lưu & Gửi thử",
            UiTheme.BG_SURFACE_ALT, UiTheme.BORDER_STRONG, UiTheme.TEXT_PRIMARY
        ) {
            if (testing || !applyInputs()) return@actionButton
            testing = true
            statusTxt.text = "Đang gửi tin nhắn thử tới Telegram..."
            statusTxt.setTextColor(UiTheme.BRAND_PRIMARY)
            statusTxt.visibility = View.VISIBLE
            Thread {
                val stamp = SimpleDateFormat("HH:mm:ss dd/MM", Locale.US).format(Date())
                val ok = Telegram.sendMessage(this, "DFScanSkin: test kết nối lúc $stamp")
                runOnUiThread {
                    testing = false
                    statusTxt.text = if (ok) "Đã lưu & gửi thử thành công!" else "Gửi thất bại — kiểm tra lại Bot Token, Chat ID và quyền bot trong group."
                    statusTxt.setTextColor(if (ok) UiTheme.STATUS_ACTIVE_TEXT else UiTheme.STATUS_DANGER_TEXT)
                    statusTxt.visibility = View.VISIBLE
                }
            }.start()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(this@MainActivity, 10)
            }
        })
        btnRow.addView(UiTheme.actionButton(
            this, "Lưu",
            UiTheme.STATUS_ACTIVE, UiTheme.STATUS_ACTIVE, UiTheme.TEXT_ON_ACCENT
        ) {
            if (applyInputs()) dialog.dismiss()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        sheet.addView(btnRow)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            wrapper.setOnApplyWindowInsetsListener { _, insets ->
                val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.ime())
                sheet.setPadding(dp(this, 20), dp(this, 10), dp(this, 20), bars.bottom + dp(this, 22))
                insets
            }
        }
        scroll.addView(sheet)
        wrapper.addView(scroll)
        dialog.setContentView(wrapper)
        dialog.window?.apply {
            setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT)
            setGravity(Gravity.BOTTOM)
        }
        dialog.show()
    }

    private fun showGroupWindowDialog(currentMin: Long) {
        val dialog = Dialog(this, R.style.Theme_FbotSheetDialog)
        val input = EditText(this).apply {
            setText(currentMin.toString())
            inputType = InputType.TYPE_CLASS_NUMBER
            setTextColor(UiTheme.TEXT_PRIMARY)
            setHintTextColor(UiTheme.TEXT_MUTED)
            background = UiTheme.roundedBg(this@MainActivity, UiTheme.BG_SURFACE_ALT, 10f, UiTheme.BORDER_SUBTLE, 1f)
            setPadding(dp(this@MainActivity, 12), dp(this@MainActivity, 10), dp(this@MainActivity, 12), dp(this@MainActivity, 10))
        }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = UiTheme.topRoundedBg(this@MainActivity, UiTheme.BG_SURFACE, 24f, UiTheme.BORDER_STRONG)
            setPadding(dp(this@MainActivity, 20), dp(this@MainActivity, 18), dp(this@MainActivity, 20), dp(this@MainActivity, 22))
            addView(UiTheme.text(this@MainActivity, "Gom lò thông minh (phút)", 17f, UiTheme.TEXT_PRIMARY, bold = true))
            addView(UiTheme.text(this@MainActivity, "Các lò xong cách nhau trong khoảng này sẽ được nhận + đúc trong MỘT lần đăng nhập (1–180 phút).", 12f, UiTheme.TEXT_SECONDARY).apply {
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = dp(this@MainActivity, 4); bottomMargin = dp(this@MainActivity, 12)
                }
            })
            addView(input.apply {
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = dp(this@MainActivity, 16)
                }
            })
            val row = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.HORIZONTAL }
            row.addView(UiTheme.actionButton(this@MainActivity, "Hủy", UiTheme.BG_SURFACE_ALT, UiTheme.BORDER_STRONG, UiTheme.TEXT_PRIMARY) {
                dialog.dismiss()
            }.apply {
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(this@MainActivity, 10) }
            })
            row.addView(UiTheme.actionButton(this@MainActivity, "Lưu", UiTheme.STATUS_ACTIVE, UiTheme.STATUS_ACTIVE, UiTheme.TEXT_ON_ACCENT) {
                val v = input.text.toString().toLongOrNull() ?: currentMin
                AccountsStore.setGroupWindowMin(this@MainActivity, v)
                ForgeScheduler.scheduleNext(this@MainActivity)
                dialog.dismiss()
                refreshAll(force = true)
            }.apply {
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            })
            addView(row)
        }
        val wrap = FrameLayout(this).apply {
            setOnClickListener { dialog.dismiss() }
            addView(box, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM))
        }
        box.isClickable = true
        dialog.setContentView(wrap)
        dialog.window?.setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT)
        dialog.show()
    }

    private fun showDurationsDialog(durs: Map<String, Long>) {
        val dialog = Dialog(this, R.style.Theme_FbotSheetDialog)
        val keys = listOf("cyber" to "Cyber (phút)", "workbench" to "Workbench (phút)", "pharmacy" to "Pharmacy (phút)", "armor" to "Giáp (phút)")
        val inputs = mutableMapOf<String, EditText>()
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = UiTheme.topRoundedBg(this@MainActivity, UiTheme.BG_SURFACE, 24f, UiTheme.BORDER_STRONG)
            setPadding(dp(this@MainActivity, 20), dp(this@MainActivity, 18), dp(this@MainActivity, 20), dp(this@MainActivity, 22))
            addView(UiTheme.text(this@MainActivity, "Thời gian đúc ước lượng", 17f, UiTheme.TEXT_PRIMARY, bold = true))
            addView(UiTheme.text(this@MainActivity, "Chỉ dùng làm ước lượng ban đầu trước khi bot đọc timer thật trong game.", 12f, UiTheme.TEXT_SECONDARY).apply {
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = dp(this@MainActivity, 4); bottomMargin = dp(this@MainActivity, 12)
                }
            })
            for ((k, title) in keys) {
                addView(UiTheme.text(this@MainActivity, title, 11.5f, UiTheme.TEXT_SECONDARY, bold = true).apply {
                    layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                        bottomMargin = dp(this@MainActivity, 4)
                    }
                })
                val et = EditText(this@MainActivity).apply {
                    setText((durs[k] ?: 480L).toString())
                    inputType = InputType.TYPE_CLASS_NUMBER
                    setTextColor(UiTheme.TEXT_PRIMARY)
                    background = UiTheme.roundedBg(this@MainActivity, UiTheme.BG_SURFACE_ALT, 10f, UiTheme.BORDER_SUBTLE, 1f)
                    setPadding(dp(this@MainActivity, 12), dp(this@MainActivity, 9), dp(this@MainActivity, 12), dp(this@MainActivity, 9))
                    layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                        bottomMargin = dp(this@MainActivity, 10)
                    }
                }
                inputs[k] = et
                addView(et)
            }
            val row = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = dp(this@MainActivity, 6)
                }
            }
            row.addView(UiTheme.actionButton(this@MainActivity, "Hủy", UiTheme.BG_SURFACE_ALT, UiTheme.BORDER_STRONG, UiTheme.TEXT_PRIMARY) {
                dialog.dismiss()
            }.apply {
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(this@MainActivity, 10) }
            })
            row.addView(UiTheme.actionButton(this@MainActivity, "Lưu", UiTheme.STATUS_ACTIVE, UiTheme.STATUS_ACTIVE, UiTheme.TEXT_ON_ACCENT) {
                val editor = getSharedPreferences("fbot_accounts", MODE_PRIVATE).edit()
                for ((k, et) in inputs) {
                    editor.putLong("dur_$k", et.text.toString().toLongOrNull() ?: (durs[k] ?: 480L))
                }
                editor.apply()
                dialog.dismiss()
                refreshAll(force = true)
            }.apply {
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            })
            addView(row)
        }
        val scroll = ScrollView(this).apply { addView(box); isClickable = true }
        val wrap = FrameLayout(this).apply {
            setOnClickListener { dialog.dismiss() }
            addView(scroll, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM))
        }
        dialog.setContentView(wrap)
        dialog.window?.setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT)
        dialog.show()
    }

    // =========================================================================
    // ACTIONS & HELPERS
    // =========================================================================

    private fun toggleAccountEnabled(label: String, enabled: Boolean) {
        val updated = AccountsStore.load(this).map {
            if (it.label == label) it.copy(enabled = enabled) else it
        }
        AccountsStore.save(this, updated)
        if (enabled) {
            AccountsStore.clearAccountPause(this, label)
        }
        stopRunIfActiveDisabled(updated)
        ForgeScheduler.scheduleNext(this)
        refreshAll(force = true)
    }

    private fun stopRunIfActiveDisabled(accounts: List<AccountsStore.Account>) {
        val enabledLabels = accounts.filter {
            it.enabled && it.garenaId.isNotBlank() && it.password.isNotBlank()
        }.map { it.label }.toSet()
        val activeEng = BridgeService.instance?.engine
        val activeAcc = activeEng?.activeAccount()
        if (activeEng?.running == true &&
            (enabledLabels.isEmpty() || (activeAcc != null && activeAcc !in enabledLabels))
        ) {
            activeEng.stopRequested = true
        }
    }

    private fun triggerRunNow() {
        val svc = BridgeService.instance
        if (svc == null) {
            showFeedback("Cần bật Accessibility Service trước!")
            return
        }
        if (svc.engine?.running == true) {
            showFeedback("Bot đang chạy rồi — bấm Dừng trước")
            return
        }
        try {
            startActivity(
                Intent().setClassName("com.garena.game.df", "com.epicgames.ue4.GameActivity")
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        } catch (_: Exception) {}
        val engine = FlowEngine(svc)
        svc.engine = engine
        Thread {
            val res = engine.runAllAccounts(this)
            runOnUiThread { showFeedback("Kết quả: $res") }
        }.start()
        showFeedback("Đang chạy 1 lượt tất cả tài khoản đang bật...")
    }

    private fun openAccessibilitySettings() {
        startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
    }

    private fun buildWakeSummary(
        autoOn: Boolean,
        wakeAt: Long,
        reason: String,
        accounts: List<AccountsStore.Account>,
        now: Long
    ): String {
        if (!autoOn) return "Tự động đang tắt · Bật công tắc để hẹn giờ"
        if (wakeAt <= 0L) return "Chưa có báo thức · Đang chờ tài khoản hợp lệ"
        val why = when (reason) {
            "cluster" -> "nhóm lò"
            "cap" -> "quét lại 4h"
            "retry" -> "thử lại"
            "reconcile" -> "kiểm tra acc mới"
            "resume_pause" -> "tự bật lại sau 4h"
            "skin" -> "scan skin"
            else -> reason.ifBlank { "tự động" }
        }
        val plan = try { ForgeScheduler.planNext(this) } catch (_: Exception) { null }
        val accName = plan?.let { p -> accounts.firstOrNull { it.label == p.account }?.displayName }
        val timeStr = formatTimeShort(wakeAt, now)
        return if (accName != null) "Hẹn giờ: $timeStr · $accName ($why)" else "Hẹn giờ: $timeStr ($why)"
    }

    private fun formatTimeShort(epochMs: Long, now: Long): String {
        val dayFmt = SimpleDateFormat("yyyyMMdd", Locale.US)
        val sameDay = dayFmt.format(Date(epochMs)) == dayFmt.format(Date(now))
        return if (sameDay) {
            SimpleDateFormat("HH:mm", Locale.US).format(Date(epochMs))
        } else {
            SimpleDateFormat("HH:mm dd/MM", Locale.US).format(Date(epochMs))
        }
    }

    private fun makeMonogram(label: String): String {
        val clean = label.trim()
        val digits = clean.filter { it.isDigit() }
        if (clean.startsWith("acc", ignoreCase = true) && digits.isNotEmpty()) {
            return "A${digits.take(2)}"
        }
        return clean.take(2).uppercase(Locale.ROOT).ifBlank { "AC" }
    }

    private fun fmtHours(minutes: Long): String {
        val h = minutes / 60.0
        return if (minutes % 60L == 0L) "${minutes / 60}h" else String.format(Locale.US, "%.1fh", h)
    }

    private fun telegramCounts(): Pair<Int, Int> {
        return try {
            val records = SkinAlertState.snapshot(this).map { it.second }
            val pending = records.count { it.optString("status") !in listOf("SENT", "FAILED") }
            val failed = records.count { it.optString("status") == "FAILED" }
            pending to failed
        } catch (_: Exception) {
            0 to 0
        }
    }

    override fun onResume() {
        super.onResume()
        TelegramOutboxWorker.kick(applicationContext)
        ui.removeCallbacks(ticks)
        ui.post(ticks)
    }

    override fun onPause() {
        ui.removeCallbacks(ticks)
        super.onPause()
    }
}
