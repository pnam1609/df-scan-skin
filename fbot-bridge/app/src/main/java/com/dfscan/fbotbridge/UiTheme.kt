package com.dfscan.fbotbridge

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.roundToInt

/**
 * Design tokens and reusable UI primitives mirrored directly from the
 * "Fbot Bridge — Android UI Redesign" Figma design system.
 */
object UiTheme {
    // Surfaces & borders
    val BG_CANVAS = Color.parseColor("#0B0F17")
    val BG_SURFACE = Color.parseColor("#131A26")
    val BG_SURFACE_ALT = Color.parseColor("#1A2332")
    val BG_SURFACE_MUTED = Color.parseColor("#0F141D")
    val BORDER_SUBTLE = Color.parseColor("#243044")
    val BORDER_STRONG = Color.parseColor("#334155")

    // Typography
    val TEXT_PRIMARY = Color.parseColor("#F1F5F9")
    val TEXT_SECONDARY = Color.parseColor("#94A3B8")
    val TEXT_MUTED = Color.parseColor("#64748B")
    val TEXT_ON_ACCENT = Color.parseColor("#0B0F17")
    val TEXT_WHITE = Color.WHITE

    // Brand (Sky-Cyan)
    val BRAND_PRIMARY = Color.parseColor("#38BDF8")
    val BRAND_PRIMARY_BG = Color.parseColor("#0C2D42")
    val BRAND_PRIMARY_BORDER = Color.parseColor("#0EA5E9")

    // Semantic statuses
    val STATUS_ACTIVE = Color.parseColor("#10B981")
    val STATUS_ACTIVE_TEXT = Color.parseColor("#34D399")
    val STATUS_ACTIVE_BG = Color.parseColor("#0A2A22")
    val STATUS_ACTIVE_BORDER = Color.parseColor("#059669")

    val STATUS_PAUSED = Color.parseColor("#F59E0B")
    val STATUS_PAUSED_TEXT = Color.parseColor("#FCD34D")
    val STATUS_PAUSED_BG = Color.parseColor("#2D200B")
    val STATUS_PAUSED_BORDER = Color.parseColor("#B45309")

    val STATUS_DISABLED = Color.parseColor("#64748B")
    val STATUS_DISABLED_BG = Color.parseColor("#1B2330")

    val STATUS_DANGER = Color.parseColor("#EF4444")
    val STATUS_DANGER_TEXT = Color.parseColor("#FCA5A5")
    val STATUS_DANGER_BG = Color.parseColor("#2E1216")
    val STATUS_DANGER_BORDER = Color.parseColor("#B91C1C")

    fun dp(ctx: Context, value: Float): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value, ctx.resources.displayMetrics).roundToInt()

    fun dp(ctx: Context, value: Int): Int = dp(ctx, value.toFloat())

    fun roundedBg(
        ctx: Context,
        fillColor: Int,
        radiusDp: Float = 16f,
        strokeColor: Int? = null,
        strokeWidthDp: Float = 1f
    ): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        setColor(fillColor)
        cornerRadius = dp(ctx, radiusDp).toFloat()
        if (strokeColor != null) {
            setStroke(dp(ctx, strokeWidthDp).coerceAtLeast(1), strokeColor)
        }
    }

    fun topRoundedBg(
        ctx: Context,
        fillColor: Int,
        radiusDp: Float = 24f,
        strokeColor: Int? = null
    ): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        setColor(fillColor)
        val r = dp(ctx, radiusDp).toFloat()
        cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
        if (strokeColor != null) {
            setStroke(dp(ctx, 1f).coerceAtLeast(1), strokeColor)
        }
    }

    fun circleBg(ctx: Context, fillColor: Int): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setColor(fillColor)
    }

    fun divider(ctx: Context, verticalMarginDp: Int = 0): View = View(ctx).apply {
        setBackgroundColor(BORDER_SUBTLE)
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            dp(ctx, 1f).coerceAtLeast(1)
        ).apply {
            topMargin = dp(ctx, verticalMarginDp)
            bottomMargin = dp(ctx, verticalMarginDp)
        }
    }

    fun text(
        ctx: Context,
        content: String,
        sp: Float,
        color: Int,
        bold: Boolean = false,
        mono: Boolean = false
    ): TextView = TextView(ctx).apply {
        text = content
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
        setTextColor(color)
        typeface = when {
            mono && bold -> Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            mono -> Typeface.MONOSPACE
            bold -> Typeface.create("sans-serif-medium", Typeface.BOLD)
            else -> Typeface.SANS_SERIF
        }
    }

    fun statusBadge(
        ctx: Context,
        label: String,
        bgColor: Int,
        borderColor: Int,
        textColor: Int,
        dotColor: Int? = null
    ): LinearLayout = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        background = roundedBg(ctx, bgColor, 999f, borderColor, 1f)
        setPadding(dp(ctx, 8), dp(ctx, 4), dp(ctx, 9), dp(ctx, 4))
        if (dotColor != null) {
            addView(View(ctx).apply {
                background = circleBg(ctx, dotColor)
                layoutParams = LinearLayout.LayoutParams(dp(ctx, 6), dp(ctx, 6)).apply {
                    marginEnd = dp(ctx, 6)
                }
            })
        }
        addView(text(ctx, label, 11f, textColor, bold = true))
    }

    fun actionButton(
        ctx: Context,
        label: String,
        bgColor: Int,
        borderColor: Int,
        textColor: Int,
        icon: IconKind? = null,
        heightDp: Int = 42,
        radiusDp: Float = 12f,
        textSp: Float = 13f,
        onClick: () -> Unit
    ): LinearLayout = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER
        background = roundedBg(ctx, bgColor, radiusDp, borderColor, 1f)
        minimumHeight = dp(ctx, heightDp)
        setPadding(dp(ctx, 14), dp(ctx, 8), dp(ctx, 14), dp(ctx, 8))
        isClickable = true
        isFocusable = true
        if (icon != null) {
            addView(VectorIconView(ctx, icon, textColor, 14).apply {
                layoutParams = LinearLayout.LayoutParams(dp(ctx, 14), dp(ctx, 14)).apply {
                    marginEnd = dp(ctx, 6)
                }
            })
        }
        addView(text(ctx, label, textSp, textColor, bold = true))
        setOnClickListener { onClick() }
    }

    fun furnaceChip(
        ctx: Context,
        facilityName: String,
        timerText: String,
        isReady: Boolean,
        isDimmed: Boolean = false
    ): LinearLayout = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        val bg = when {
            isDimmed -> BG_SURFACE_MUTED
            isReady -> STATUS_ACTIVE_BG
            else -> BG_SURFACE_ALT
        }
        val border = when {
            isDimmed -> BORDER_SUBTLE
            isReady -> STATUS_ACTIVE_BORDER
            else -> BORDER_SUBTLE
        }
        val titleCol = when {
            isDimmed -> TEXT_MUTED
            isReady -> TEXT_PRIMARY
            else -> TEXT_SECONDARY
        }
        val timerCol = when {
            isDimmed -> TEXT_MUTED
            isReady -> STATUS_ACTIVE_TEXT
            else -> TEXT_PRIMARY
        }
        val dotCol = if (isReady && !isDimmed) STATUS_ACTIVE else STATUS_DISABLED
        background = roundedBg(ctx, bg, 10f, border, 1f)
        setPadding(dp(ctx, 10), dp(ctx, 7), dp(ctx, 10), dp(ctx, 7))

        val topRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            addView(text(ctx, facilityName, 11f, titleCol).apply {
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            })
            addView(View(ctx).apply {
                background = circleBg(ctx, dotCol)
                layoutParams = LinearLayout.LayoutParams(dp(ctx, 6), dp(ctx, 6))
            })
        }
        addView(topRow)
        addView(text(ctx, timerText, 12.5f, timerCol, bold = true, mono = true).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(ctx, 3)
            }
        })
    }

    enum class ToggleState { ON, PAUSED, OFF }

    /** Custom 44x24dp pill toggle matching the Figma ToggleSwitch component set. */
    class TogglePillView(ctx: Context, initial: ToggleState = ToggleState.OFF) : View(ctx) {
        var state: ToggleState = initial
            set(value) {
                if (field != value) {
                    field = value
                    invalidate()
                }
            }

        private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val thumbPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
        private val rect = RectF()
        private val wPx = dp(ctx, 44)
        private val hPx = dp(ctx, 24)
        private val insetPx = dp(ctx, 3f).toFloat()

        init {
            isClickable = true
            isFocusable = true
            layoutParams = LinearLayout.LayoutParams(wPx, hPx)
        }

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            setMeasuredDimension(wPx, hPx)
        }

        override fun onDraw(canvas: Canvas) {
            trackPaint.color = when (state) {
                ToggleState.ON -> STATUS_ACTIVE
                ToggleState.PAUSED -> STATUS_PAUSED
                ToggleState.OFF -> BORDER_STRONG
            }
            rect.set(0f, 0f, width.toFloat(), height.toFloat())
            val r = height / 2f
            canvas.drawRoundRect(rect, r, r, trackPaint)

            val thumbRadius = (height - insetPx * 2f) / 2f
            val cx = if (state == ToggleState.OFF) insetPx + thumbRadius else width - insetPx - thumbRadius
            val cy = height / 2f
            canvas.drawCircle(cx, cy, thumbRadius, thumbPaint)
        }
    }

    enum class IconKind {
        SHIELD, LOCK, EDIT, CLOCK, PLUS, CLOSE, EYE, EYE_OFF, PLAY, STOP,
        HOME, SETTINGS, CHART, ALERT, CHEVRON, CLOUD
    }

    /** Crisp resolution-independent vector icons matching the Figma SVGs. */
    class VectorIconView(
        ctx: Context,
        var kind: IconKind,
        color: Int,
        sizeDp: Int = 18
    ) : View(ctx) {
        private val sizePx = dp(ctx, sizeDp)
        var iconColor: Int = color
            set(value) {
                field = value
                strokePaint.color = value
                fillPaint.color = value
                invalidate()
            }

        private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color
            style = Paint.Style.FILL
        }
        private val path = Path()
        private val rect = RectF()

        init {
            layoutParams = LinearLayout.LayoutParams(sizePx, sizePx)
        }

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            setMeasuredDimension(sizePx, sizePx)
        }

        override fun onDraw(canvas: Canvas) {
            val s = minOf(width, height) / 24f
            if (s <= 0f) return
            canvas.save()
            canvas.scale(s, s)
            strokePaint.strokeWidth = 2.0f
            path.reset()
            when (kind) {
                IconKind.SHIELD -> {
                    path.moveTo(12f, 2.5f)
                    path.lineTo(4.5f, 5.5f)
                    path.lineTo(4.5f, 11.2f)
                    path.cubicTo(4.5f, 16.4f, 7.7f, 20.6f, 12f, 22f)
                    path.cubicTo(16.3f, 20.6f, 19.5f, 16.4f, 19.5f, 11.2f)
                    path.lineTo(19.5f, 5.5f)
                    path.close()
                    canvas.drawPath(path, strokePaint)
                }
                IconKind.LOCK -> {
                    strokePaint.strokeWidth = 2.2f
                    rect.set(5f, 11f, 19f, 21f)
                    canvas.drawRoundRect(rect, 2f, 2f, strokePaint)
                    rect.set(8f, 4f, 16f, 12f)
                    canvas.drawArc(rect, 180f, 180f, false, strokePaint)
                    canvas.drawLine(8f, 8f, 8f, 11f, strokePaint)
                    canvas.drawLine(16f, 8f, 16f, 11f, strokePaint)
                }
                IconKind.EDIT -> {
                    canvas.drawLine(12f, 20f, 20.5f, 20f, strokePaint)
                    path.moveTo(16.5f, 3.8f)
                    path.lineTo(20.2f, 7.5f)
                    path.lineTo(8.2f, 19.5f)
                    path.lineTo(3.8f, 20.2f)
                    path.lineTo(4.5f, 15.8f)
                    path.close()
                    canvas.drawPath(path, strokePaint)
                }
                IconKind.CLOCK -> {
                    canvas.drawCircle(12f, 12f, 9f, strokePaint)
                    canvas.drawLine(12f, 7f, 12f, 12f, strokePaint)
                    canvas.drawLine(12f, 12f, 15.5f, 14f, strokePaint)
                }
                IconKind.PLUS -> {
                    strokePaint.strokeWidth = 2.4f
                    canvas.drawLine(12f, 5f, 12f, 19f, strokePaint)
                    canvas.drawLine(5f, 12f, 19f, 12f, strokePaint)
                }
                IconKind.CLOSE -> {
                    strokePaint.strokeWidth = 2.2f
                    canvas.drawLine(6f, 6f, 18f, 18f, strokePaint)
                    canvas.drawLine(18f, 6f, 6f, 18f, strokePaint)
                }
                IconKind.EYE -> {
                    path.moveTo(2f, 12f)
                    path.quadTo(12f, 4f, 22f, 12f)
                    path.quadTo(12f, 20f, 2f, 12f)
                    canvas.drawPath(path, strokePaint)
                    canvas.drawCircle(12f, 12f, 3f, strokePaint)
                }
                IconKind.EYE_OFF -> {
                    path.moveTo(2f, 12f)
                    path.quadTo(12f, 4.5f, 22f, 12f)
                    path.quadTo(12f, 19.5f, 2f, 12f)
                    canvas.drawPath(path, strokePaint)
                    canvas.drawCircle(12f, 12f, 2.8f, strokePaint)
                    canvas.drawLine(3f, 3f, 21f, 21f, strokePaint)
                }
                IconKind.PLAY -> {
                    path.moveTo(6.5f, 4.5f)
                    path.lineTo(19.5f, 12f)
                    path.lineTo(6.5f, 19.5f)
                    path.close()
                    canvas.drawPath(path, fillPaint)
                }
                IconKind.STOP -> {
                    rect.set(6f, 6f, 18f, 18f)
                    canvas.drawRoundRect(rect, 2f, 2f, fillPaint)
                }
                IconKind.HOME -> {
                    path.moveTo(3.5f, 10.5f)
                    path.lineTo(12f, 3.5f)
                    path.lineTo(20.5f, 10.5f)
                    path.lineTo(20.5f, 20f)
                    path.lineTo(14.5f, 20f)
                    path.lineTo(14.5f, 14f)
                    path.lineTo(9.5f, 14f)
                    path.lineTo(9.5f, 20f)
                    path.lineTo(3.5f, 20f)
                    path.close()
                    canvas.drawPath(path, strokePaint)
                }
                IconKind.SETTINGS -> {
                    canvas.drawCircle(12f, 12f, 3.2f, strokePaint)
                    canvas.drawCircle(12f, 12f, 7.6f, strokePaint)
                    for (deg in 0 until 360 step 45) {
                        val rad = Math.toRadians(deg.toDouble())
                        val x1 = (12 + 7.6 * Math.cos(rad)).toFloat()
                        val y1 = (12 + 7.6 * Math.sin(rad)).toFloat()
                        val x2 = (12 + 10.2 * Math.cos(rad)).toFloat()
                        val y2 = (12 + 10.2 * Math.sin(rad)).toFloat()
                        canvas.drawLine(x1, y1, x2, y2, strokePaint)
                    }
                }
                IconKind.CHART -> {
                    strokePaint.strokeWidth = 2.4f
                    canvas.drawLine(6f, 20f, 6f, 14f, strokePaint)
                    canvas.drawLine(12f, 20f, 12f, 5f, strokePaint)
                    canvas.drawLine(18f, 20f, 18f, 10f, strokePaint)
                }
                IconKind.ALERT -> {
                    path.moveTo(12f, 3.5f)
                    path.lineTo(21f, 19.5f)
                    path.lineTo(3f, 19.5f)
                    path.close()
                    canvas.drawPath(path, strokePaint)
                    canvas.drawLine(12f, 9.5f, 12f, 13.8f, strokePaint)
                    canvas.drawCircle(12f, 16.8f, 1.1f, fillPaint)
                }
                IconKind.CHEVRON -> {
                    strokePaint.strokeWidth = 2.2f
                    path.moveTo(9f, 6f)
                    path.lineTo(15f, 12f)
                    path.lineTo(9f, 18f)
                    canvas.drawPath(path, strokePaint)
                }
                IconKind.CLOUD -> {
                    strokePaint.strokeWidth = 2.0f
                    path.moveTo(7f, 18f)
                    path.lineTo(17.5f, 18f)
                    path.cubicTo(20.2f, 18f, 21.5f, 16.2f, 21.5f, 14f)
                    path.cubicTo(21.5f, 12f, 20f, 10.4f, 18f, 10.1f)
                    path.cubicTo(17.4f, 6.8f, 14.5f, 4.5f, 11.2f, 4.5f)
                    path.cubicTo(7.8f, 4.5f, 5.1f, 7f, 4.8f, 10.3f)
                    path.cubicTo(3.2f, 10.9f, 2.2f, 12.3f, 2.2f, 14.1f)
                    path.cubicTo(2.2f, 16.3f, 4.1f, 18f, 7f, 18f)
                    path.close()
                    canvas.drawPath(path, strokePaint)
                }
            }
            canvas.restore()
        }
    }
}
