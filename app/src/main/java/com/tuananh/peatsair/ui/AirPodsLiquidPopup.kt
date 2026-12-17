package com.tuananh.peatsair.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Choreographer
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.tuananh.peatsair.core.EarbudState
import com.tuananh.peatsair.core.PeatsStateStore
import com.tuananh.peatsair.core.RustCore
import kotlin.math.max

/**
 * Authentic >=90% Apple AirPods iOS 26 Floating Bottom Sheet Popup.
 * Features:
 *  - System-wide WindowManager overlay (TYPE_APPLICATION_OVERLAY) or seamless in-app preview fallback
 *  - 120Hz Choreographer loop stepped by Rust AirPopupPhysics (under-damped spring rise + lid open + 3D rotation)
 *  - Interactive Apple swipe-down-to-dismiss with rubber-band up-resistance
 *  - Authentic Apple horizontal battery capsules (Left • Right • Charging Case) with charging indicators
 *  - 1-tap Liquid Glass quick controls (ANC / Transparency / Game Mode / Touch Lock) right inside the popup
 */
class AirPodsLiquidPopup(
    private val context: Context,
    private val onSetAnc: (Int) -> Unit,
    private val onToggleGameMode: () -> Unit,
    private val onToggleTouchLock: () -> Unit
) {

    private val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val mainHandler = Handler(Looper.getMainLooper())
    private val density = context.resources.displayMetrics.density

    private var rootOverlay: FrameLayout? = null
    private var sheetCard: LiquidGlassCard? = null
    private var showcaseView: AirPod3DShowcaseView? = null
    private var tvTitle: TextView? = null
    private var tvStatusBadge: TextView? = null
    private var leftBattView: AppleBatteryCapsuleView? = null
    private var rightBattView: AppleBatteryCapsuleView? = null
    private var caseBattView: AppleBatteryCapsuleView? = null
    private var pillAnc: TextView? = null
    private var pillTrans: TextView? = null
    private var pillGame: TextView? = null
    private var pillLock: TextView? = null

    private var isShowing = false
    private var attachedToWindowManager = false
    private var attachedParent: FrameLayout? = null
    private var unsubState: (() -> Unit)? = null

    private var lastFrameNs = 0L
    private var dragOffsetY = 0f
    private var isDragging = false

    private val autoDismissRunnable = Runnable { dismiss() }

    private val frameCallback = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            if (!isShowing) return
            val dtSec = if (lastFrameNs == 0L) 1f / 120f else ((frameTimeNanos - lastFrameNs) / 1_000_000_000f).coerceIn(0.002f, 0.04f)
            lastFrameNs = frameTimeNanos

            val frame = if (RustCore.isLoaded) {
                RustCore.nativePopupStepFrame(dtSec)
            } else {
                floatArrayOf(1f, 1f, 96f, 1f, 0.2f, 0f, 0f)
            }

            val sheetP = frame[0]
            val scale = frame[1]
            val lidDeg = frame[2]
            val budLift = frame[3]
            val yawRad = frame[4]
            val shimmer = frame[5]
            val dismissed = frame[6] >= 0.5f

            val card = sheetCard
            val root = rootOverlay
            if (card != null && root != null) {
                val h = if (card.height > 0) card.height.toFloat() else 420f * density
                val baseTransY = (1f - sheetP) * (h + 48f * density)
                card.translationY = baseTransY + dragOffsetY
                card.scaleX = scale
                card.scaleY = scale
                card.alpha = sheetP.coerceIn(0f, 1f)
                root.setBackgroundColor(Color.argb((sheetP.coerceIn(0f, 1f) * 86f).toInt(), 8, 12, 22))
            }

            showcaseView?.applyPhysicsFrame(lidDeg, budLift, yawRad, shimmer)

            if (dismissed) {
                detachImmediate()
            } else {
                Choreographer.getInstance().postFrameCallback(this)
            }
        }
    }

    /**
     * Shows the AirPods-style popup either system-wide (if SYSTEM_ALERT_WINDOW is granted)
     * or inside [fallbackContainer] for instant in-app preview.
     */
    fun show(statusHint: String? = null, fallbackContainer: FrameLayout? = null, demoIfDisconnected: Boolean = false) {
        mainHandler.post {
            if (isShowing) {
                resetAutoDismissTimer()
                return@post
            }

            val canOverlay = Build.VERSION.SDK_INT < 23 || Settings.canDrawOverlays(context)
            if (!canOverlay && fallbackContainer == null) {
                return@post
            }

            val overlay = buildPopupHierarchy(statusHint, demoIfDisconnected)
            rootOverlay = overlay

            if (canOverlay && fallbackContainer == null) {
                val params = WindowManager.LayoutParams(
                    WindowManager.LayoutParams.MATCH_PARENT,
                    WindowManager.LayoutParams.MATCH_PARENT,
                    WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                        WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
                    PixelFormat.TRANSLUCENT
                ).apply {
                    gravity = Gravity.BOTTOM
                }
                try {
                    wm.addView(overlay, params)
                    attachedToWindowManager = true
                } catch (_: Exception) {
                    return@post
                }
            } else if (fallbackContainer != null) {
                attachedParent = fallbackContainer
                attachedToWindowManager = false
                fallbackContainer.addView(
                    overlay,
                    FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT,
                        FrameLayout.LayoutParams.MATCH_PARENT
                    )
                )
            }

            isShowing = true
            dragOffsetY = 0f
            lastFrameNs = 0L
            if (RustCore.isLoaded) RustCore.nativePopupTriggerOpen()

            unsubState = PeatsStateStore.subscribe { st ->
                mainHandler.post { bindState(st, statusHint, demoIfDisconnected) }
            }

            Choreographer.getInstance().postFrameCallback(frameCallback)
            resetAutoDismissTimer()
        }
    }

    fun dismiss() {
        mainHandler.post {
            if (!isShowing) return@post
            mainHandler.removeCallbacks(autoDismissRunnable)
            if (RustCore.isLoaded) {
                RustCore.nativePopupTriggerDismiss()
            } else {
                detachImmediate()
            }
        }
    }

    private fun detachImmediate() {
        isShowing = false
        mainHandler.removeCallbacks(autoDismissRunnable)
        Choreographer.getInstance().removeFrameCallback(frameCallback)
        unsubState?.invoke()
        unsubState = null

        val overlay = rootOverlay ?: return
        try {
            if (attachedToWindowManager) {
                wm.removeView(overlay)
            } else {
                attachedParent?.removeView(overlay)
            }
        } catch (_: Exception) {
        }
        rootOverlay = null
        attachedParent = null
        attachedToWindowManager = false
    }

    private fun resetAutoDismissTimer() {
        mainHandler.removeCallbacks(autoDismissRunnable)
        mainHandler.postDelayed(autoDismissRunnable, 12_000L)
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun buildPopupHierarchy(statusHint: String?, demoIfDisconnected: Boolean): FrameLayout {
        val dp = { v: Float -> (v * density).toInt() }

        val root = FrameLayout(context).apply {
            setBackgroundColor(Color.TRANSPARENT)
            setOnClickListener { dismiss() }
        }

        // Authentic Apple AirPods Floating Bottom Card (34dp rounded corners, 12dp margins)
        val card = LiquidGlassCard(context).apply {
            cornerRadiusDp = 34f
            darkPopupStyle = true
            orientation = LinearLayout.VERTICAL
            elevation = 24f * density
            setPadding(dp(20f), dp(14f), dp(20f), dp(18f))
            isClickable = true
        }
        sheetCard = card

        // Swipe-down-to-dismiss gesture with iOS rubber-band resistance
        var downY = 0f
        card.setOnTouchListener { _, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downY = ev.rawY
                    isDragging = true
                    resetAutoDismissTimer()
                }
                MotionEvent.ACTION_MOVE -> {
                    val dy = ev.rawY - downY
                    dragOffsetY = if (dy >= 0f) dy else dy * 0.20f // authentic Apple upward rubber-band
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    isDragging = false
                    if (dragOffsetY > 85f * density) {
                        dismiss()
                    } else {
                        dragOffsetY = 0f
                    }
                }
            }
            false
        }

        // Subtle iOS top grabber bar
        val grabber = View(context).apply {
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(Color.argb(46, 15, 23, 42))
                cornerRadius = 3f * density
            }
        }
        card.addView(
            grabber,
            LinearLayout.LayoutParams(dp(38f), dp(4.5f)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                bottomMargin = dp(8f)
            }
        )

        // Header Row: Centered AirPods Title + Top-Right Circular Close X
        val headerFrame = FrameLayout(context)

        val titleCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
        }

        val titleTv = TextView(context).apply {
            text = "SoundPEATS C30"
            setTextColor(Color.parseColor("#0F172A"))
            textSize = 21f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            letterSpacing = -0.025f
        }
        tvTitle = titleTv

        val badgeTv = TextView(context).apply {
            text = statusHint ?: "Đã kết nối • LDAC"
            setTextColor(Color.parseColor("#5B6678"))
            textSize = 12f
            setPadding(0, dp(2f), 0, 0)
        }
        tvStatusBadge = badgeTv

        titleCol.addView(titleTv)
        titleCol.addView(badgeTv)

        headerFrame.addView(
            titleCol,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER
            )
        )

        val btnClose = TextView(context).apply {
            text = "✕"
            gravity = Gravity.CENTER
            setTextColor(Color.parseColor("#5B6678"))
            textSize = 13.5f
            typeface = Typeface.DEFAULT_BOLD
            background = android.graphics.drawable.GradientDrawable().apply {
                shape = android.graphics.drawable.GradientDrawable.OVAL
                setColor(Color.argb(24, 15, 23, 42))
            }
            setOnClickListener { dismiss() }
        }
        SpringTouch.attach(btnClose)
        headerFrame.addView(
            btnClose,
            FrameLayout.LayoutParams(dp(30f), dp(30f), Gravity.END or Gravity.TOP)
        )

        card.addView(headerFrame, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))

        // 120Hz 3D Rotating Earbuds + Opening Case Centerpiece
        val showcase = AirPod3DShowcaseView(context)
        showcaseView = showcase
        card.addView(
            showcase,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(176f)).apply {
                topMargin = dp(4f)
            }
        )

        // Authentic Apple AirPods 3-Column Battery Cluster (Left • Right • Case)
        val battRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        val leftCol = AppleBatteryCapsuleView(context, "Trái (L)")
        val rightCol = AppleBatteryCapsuleView(context, "Phải (R)")
        val caseCol = AppleBatteryCapsuleView(context, "Hộp sạc")
        leftBattView = leftCol
        rightBattView = rightCol
        caseBattView = caseCol

        battRow.addView(leftCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        battRow.addView(rightCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        battRow.addView(caseCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

        card.addView(
            battRow,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(4f)
                bottomMargin = dp(14f)
            }
        )

        // Quick Liquid Controls Row (ANC / Transparency / Game / Touch Lock)
        val ctrlRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
        }

        fun makeQuickPill(label: String, onClick: () -> Unit): TextView = TextView(context).apply {
            text = label
            gravity = Gravity.CENTER
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(8f), dp(9f), dp(8f), dp(9f))
            SpringTouch.attach(this)
            setOnClickListener {
                resetAutoDismissTimer()
                onClick()
            }
        }

        val pAnc = makeQuickPill("ANC") {
            val cur = PeatsStateStore.state.ancMode
            onSetAnc(if (cur == 1) 0 else 1)
        }
        val pTrans = makeQuickPill("Xuyên âm") {
            val cur = PeatsStateStore.state.ancMode
            onSetAnc(if (cur == 2) 0 else 2)
        }
        val pGame = makeQuickPill("Game") { onToggleGameMode() }
        val pLock = makeQuickPill("Khóa chạm") { onToggleTouchLock() }

        pillAnc = pAnc
        pillTrans = pTrans
        pillGame = pGame
        pillLock = pLock

        listOf(pAnc, pTrans, pGame, pLock).forEachIndexed { idx, tv ->
            ctrlRow.addView(
                tv,
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (idx > 0) marginStart = dp(7f)
                }
            )
        }
        card.addView(ctrlRow, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))

        // Mount card at bottom with exact iOS 12dp floating margins
        val cardLp = FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.WRAP_CONTENT,
            Gravity.BOTTOM
        ).apply {
            setMargins(dp(12f), dp(12f), dp(12f), dp(22f))
        }
        root.addView(card, cardLp)

        bindState(PeatsStateStore.state, statusHint, demoIfDisconnected)
        return root
    }

    private fun bindState(st: EarbudState, statusHint: String?, demoIfDisconnected: Boolean) {
        tvTitle?.text = st.deviceName.ifBlank { "SoundPEATS C30" }
        showcaseView?.finish = st.finishStyle

        val showDemo = demoIfDisconnected && !st.connected && st.leftBattery < 0
        val lb = if (showDemo) 96 else st.leftBattery
        val rb = if (showDemo) 94 else st.rightBattery
        val bb = if (showDemo) 85 else st.boxBattery

        showcaseView?.caseBatteryPct = if (bb >= 0) bb else 85

        val badgeText = when {
            showDemo -> "Xem trước Popup • Bluetrum BT8972H"
            statusHint != null -> "$statusHint • ${if (st.ldac) "LDAC" else "AAC"}"
            st.connected -> "${st.transport} • ${if (st.ldac) "LDAC" else "AAC"}"
            else -> "Mở hộp • Sẵn sàng kết nối"
        }
        tvStatusBadge?.text = badgeText

        leftBattView?.setBattery(lb, st.leftCharging)
        rightBattView?.setBattery(rb, st.rightCharging)
        caseBattView?.setBattery(bb, st.boxCharging || showDemo)

        styleQuickPill(pillAnc, st.ancMode == 1 || st.ancMode == 3, Color.parseColor("#007AFF"))
        styleQuickPill(pillTrans, st.ancMode == 2, Color.parseColor("#34C759"))
        styleQuickPill(pillGame, st.gameMode, Color.parseColor("#AF52DE"))
        styleQuickPill(pillLock, st.touchLocked, Color.parseColor("#FF9500"))
    }

    private fun styleQuickPill(tv: TextView?, active: Boolean, activeColor: Int) {
        if (tv == null) return
        val bg = android.graphics.drawable.GradientDrawable().apply {
            cornerRadius = 18f * density
            if (active) {
                setColor(activeColor)
            } else {
                setColor(Color.argb(18, 15, 23, 42))
                setStroke((1f * density).toInt(), Color.argb(24, 15, 23, 42))
            }
        }
        tv.background = bg
        tv.setTextColor(if (active) Color.WHITE else Color.parseColor("#1E293B"))
    }

    /**
     * Custom Apple iOS 26 horizontal battery icon + percentage column.
     */
    private class AppleBatteryCapsuleView(context: Context, label: String) : LinearLayout(context) {
        private val density = context.resources.displayMetrics.density
        private val icon = BatteryGlyphView(context)
        private val tvPct = TextView(context)
        private val tvLabel = TextView(context)

        init {
            orientation = VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            val dp = { v: Float -> (v * density).toInt() }

            addView(icon, LayoutParams(dp(44f), dp(20f)))

            tvPct.apply {
                text = "--%"
                setTextColor(Color.parseColor("#0F172A"))
                textSize = 15.5f
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                setPadding(0, dp(4f), 0, 0)
            }
            addView(tvPct)

            tvLabel.apply {
                text = label
                setTextColor(Color.parseColor("#64748B"))
                textSize = 11.5f
            }
            addView(tvLabel)
        }

        fun setBattery(percent: Int, charging: Boolean) {
            icon.percent = percent
            icon.charging = charging
            icon.invalidate()
            tvPct.text = if (percent in 0..100) {
                if (charging) "${percent}% ⚡" else "${percent}%"
            } else {
                "--%"
            }
        }
    }

    private class BatteryGlyphView(context: Context) : View(context) {
        var percent: Int = -1
        var charging: Boolean = false
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val rect = RectF()

        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return

            val tipW = w * 0.08f
            val bodyW = w - tipW - 3f
            val r = h * 0.30f

            // Outer translucent shell
            rect.set(1.5f, 1.5f, bodyW, h - 1.5f)
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 2.2f
            paint.color = Color.argb(90, 15, 23, 42)
            canvas.drawRoundRect(rect, r, r, paint)

            // Battery terminal nub on right
            paint.style = Paint.Style.FILL
            paint.color = Color.argb(90, 15, 23, 42)
            canvas.drawRoundRect(bodyW + 2f, h * 0.30f, w - 0.5f, h * 0.70f, 3f, 3f, paint)

            // Adaptive Apple battery fill
            val pct = percent.coerceIn(0, 100)
            if (percent >= 0) {
                val fillColor = when {
                    charging -> Color.parseColor("#34C759")
                    pct <= 15 -> Color.parseColor("#FF3B30")
                    pct <= 25 -> Color.parseColor("#FF9500")
                    else -> Color.parseColor("#34C759")
                }
                val pad = 4.2f
                val maxInnerW = max(0f, bodyW - 1.5f - pad * 2f)
                val innerW = max(4f, maxInnerW * (pct / 100f))
                rect.set(1.5f + pad, 1.5f + pad, 1.5f + pad + innerW, h - 1.5f - pad)
                paint.color = fillColor
                canvas.drawRoundRect(rect, r * 0.52f, r * 0.52f, paint)
            }
        }
    }
}
